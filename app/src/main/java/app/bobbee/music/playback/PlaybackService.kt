@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package app.bobbee.music.playback

import android.Manifest
import android.app.PendingIntent
import android.content.pm.PackageManager
import android.os.Build
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.bobbee.music.AppGraph
import app.bobbee.music.BobbeeApp
import app.bobbee.music.MainActivity
import app.bobbee.music.data.ArtKey
import app.bobbee.music.data.Library
import app.bobbee.music.data.Track
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Exposes the shared player to the system: the media notification, lock screen, Bluetooth and headset buttons, and the
 * library for cars, watches and other media browsers (see [LibraryBrowser]), with voice "play X" and resume.
 */
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        val graph = (application as BobbeeApp).graph
        // A car or Bluetooth device can start the service before the app has been opened (after a restart, say).
        val audio = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(audio) == PackageManager.PERMISSION_GRANTED) graph.library.ensureStarted()
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // The session gets a player whose play and pause go through the hub, so the notification, lock screen and
        // headset buttons fade like the app's own buttons.
        val session = MediaLibrarySession.Builder(this, FadingPlayer(graph.player), LibraryCallback(this, graph))
            .setSessionActivity(open)
            .setBitmapLoader(CacheBitmapLoader(ArtBitmapLoader(this)))
            .build()
        this.session = session
        graph.player.sessionStarted()
        // The extra buttons follow the song's like, the shuffle and the repeat mode, and the setting for which show.
        buttons = graph.scope.launch {
            combine(graph.player.state, graph.history.meta, graph.settings.settings) { st, meta, s ->
                NotificationControls.buttons(
                    s.notificationButtons,
                    liked = st.current?.let { meta[it.path]?.liked } == true,
                    canLike = st.current?.let { !it.isExternal && !app.bobbee.music.online.Online.isOnline(it.path) } == true,
                    shuffled = st.shuffled,
                    repeat = st.repeatMode,
                )
            }.distinctUntilChanged().collect { session.setMediaButtonPreferences(it) }
        }
    }

    private var buttons: kotlinx.coroutines.Job? = null

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        buttons?.cancel()
        (application as BobbeeApp).graph.player.sessionEnded()
        // The player belongs to the app, not the service, so it is not released here.
        session?.release()
        session = null
        super.onDestroy()
    }
}

/** Answers media browsers from [LibraryBrowser], and turns what they pick into the hub's queue items. */
private class LibraryCallback(private val context: Context, private val graph: AppGraph) : MediaLibrarySession.Callback {
    // Its top level is called by the app's own name (its launcher label).
    private val browser = LibraryBrowser(AppBrowseSource(graph), context.getString(app.bobbee.music.R.string.app_name))
    private val hub = graph.player

    /** Runs [block] on the app's scope (the main thread), with the browsing itself off it. */
    private fun <T : Any> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        graph.scope.launch {
            try {
                result.set(block())
            } catch (e: Throwable) {
                result.setException(e)
            }
        }
        return result
    }

    private suspend fun <T> browsing(block: suspend LibraryBrowser.() -> T): T = withContext(Dispatchers.Default) { browser.block() }

    override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> {
        val extras = Bundle().apply {
            putBoolean(SEARCH_SUPPORTED, true)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        }
        val root = media(BrowseNode(LibraryBrowser.ROOT, context.getString(app.bobbee.music.R.string.app_name), browsable = true), browser)
        return Futures.immediateFuture(LibraryResult.ofItem(root, MediaLibraryService.LibraryParams.Builder().setExtras(extras).build()))
    }

    override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> = future {
        browsing { item(mediaId) }?.let { LibraryResult.ofItem(media(it, browser), null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
    }

    override fun onGetChildren(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        val children = browsing { children(parentId) } ?: return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        LibraryResult.ofItemList(page(children, page, pageSize).map { media(it, browser) }, params)
    }

    override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<Void>> = future {
        val count = browsing { search(query).size }
        session.notifySearchResultChanged(browser, query, count, params)
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        LibraryResult.ofItemList(page(browsing { search(query) }, page, pageSize).map { media(it, browser) }, params)
    }

    /** Adding to the queue: a song adds just that song, a folder all of its songs, and a voice request its matches. */
    override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> = future {
        val tracks = mediaItems.flatMap { item ->
            val play = resolve(item) ?: return@flatMap emptyList()
            if (LibraryBrowser.split(item.mediaId).first == "song") listOf(play.tracks[play.index]) else play.tracks
        }
        hub.itemsFor(tracks).toMutableList()
    }

    /** Playing: a song plays with the rest of the list it was picked from, as in the app. */
    override fun onSetMediaItems(
        mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        if (mediaItems.size == 1) {
            val play = resolve(mediaItems.single()) ?: throw IllegalArgumentException("Nothing to play")
            MediaSession.MediaItemsWithStartPosition(hub.itemsFor(play.tracks), play.index, C.TIME_UNSET)
        } else {
            val tracks = mediaItems.mapNotNull { item -> resolve(item)?.let { it.tracks[it.index] } }
            MediaSession.MediaItemsWithStartPosition(hub.itemsFor(tracks), startIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0)), startPositionMs)
        }
    }

    /** Bluetooth play and the system's resume card: the queue as it was. */
    override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        val (items, index, position) = hub.resumable() ?: throw IllegalStateException("Nothing to resume")
        MediaSession.MediaItemsWithStartPosition(items, index, position)
    }

    /** A voice request ("play X") or a browsed ID. Items the hub made itself (a resumed queue) aren't asked for here. */
    private suspend fun resolve(item: MediaItem): BrowsePlay? {
        item.requestMetadata.searchQuery?.let { query -> return browsing { voice(query) } }
        if (item.mediaId.isEmpty()) return null
        return browsing { play(item.mediaId) }
    }

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
        MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().addSessionCommands(NotificationControls.commands).build(),
            )
            .build()

    /** The notification's and lock screen's extra buttons (see [NotificationControls]). */
    override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
        when (customCommand.customAction) {
            NotificationControls.LIKE -> hub.state.value.current?.let { t ->
                graph.history.setLiked(t.path, graph.history.meta.value[t.path]?.liked != true)
            }
            NotificationControls.SHUFFLE -> hub.toggleShuffle()
            NotificationControls.REPEAT -> hub.cycleRepeat()
            else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private fun <T> page(all: List<T>, page: Int, pageSize: Int): List<T> =
        if (pageSize <= 0 || page < 0) all else all.drop(page.toLong().times(pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()).take(pageSize)

    private fun media(node: BrowseNode, controller: MediaSession.ControllerInfo): MediaItem {
        val art = node.art?.let { ArtProvider.uri(context, it) }?.also { uri ->
            // The browser (Android Auto, say) loads the art itself, so it's given read access to just these URIs.
            runCatching { context.grantUriPermission(controller.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        val kind = LibraryBrowser.split(node.id).first
        val type = when (kind) {
            "song" -> MediaMetadata.MEDIA_TYPE_MUSIC
            "album" -> MediaMetadata.MEDIA_TYPE_ALBUM
            "artist" -> MediaMetadata.MEDIA_TYPE_ARTIST
            "playlist", "smart", "vibe", "mix", LibraryBrowser.LIKED, LibraryBrowser.RECENT, LibraryBrowser.SHUFFLE, LibraryBrowser.SHUFFLE_ALBUMS -> MediaMetadata.MEDIA_TYPE_PLAYLIST
            LibraryBrowser.ALBUMS -> MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS
            LibraryBrowser.ARTISTS -> MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS
            LibraryBrowser.PLAYLISTS -> MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS
            else -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
        }
        val extras = if (node.gridChildren) Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        } else null
        val meta = MediaMetadata.Builder()
            .setTitle(node.title)
            .setSubtitle(node.subtitle)
            .setIsBrowsable(node.browsable)
            .setIsPlayable(node.playable)
            .setMediaType(type)
            .setArtworkUri(art)
            .setExtras(extras)
        node.track?.let { meta.setArtist(it.artist).setAlbumTitle(it.album).setDurationMs(it.durationMs.takeIf { d -> d > 0 }) }
        return MediaItem.Builder().setMediaId(node.id).setMediaMetadata(meta.build()).build()
    }

    companion object {
        /** Root hint Android Auto reads to show its search button. */
        const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
    }
}

/** The browse tree's view of the app's library, history and playlists. */
private class AppBrowseSource(private val graph: AppGraph) : BrowseSource {
    private var playlistTracksAt = 0L
    private var playlistTracksCache: Map<Long, List<Track>> = emptyMap()

    private val libraryWait = LibraryWait(graph.library.library)

    override suspend fun library(): Library = libraryWait.get()
    override suspend fun recent() = graph.history.recentTracks.first()
    override suspend fun liked() = graph.history.likedTracks.first()
    override suspend fun mixes() = graph.history.mixes.first()
    // Playlists and vibes count and list only songs in the library, so a car connecting as the app starts waits for
    // the library first (as library() does, once), rather than seeing every playlist empty and no vibes.
    override suspend fun playlists() = library().let { graph.history.playlists.first() }
    override suspend fun playlistTracks(id: Long): List<Track> {
        library()
        // A listing asks for every playlist's songs in turn; work them all out once.
        val now = System.currentTimeMillis()
        if (now - playlistTracksAt > 2_000) {
            playlistTracksCache = graph.history.playlistTracksAll.first()
            playlistTracksAt = now
        }
        return playlistTracksCache[id].orEmpty()
    }
    override suspend fun smartPlaylists() = graph.history.smartPlaylists.value
    override suspend fun smartTracks(id: Long) =
        graph.history.smartPlaylists.value.firstOrNull { it.id == id }?.let { graph.history.smartTracks(it) }.orEmpty()
    override suspend fun vibes() = library().let { graph.history.vibeCounts.first() }
    override suspend fun vibeTracks(name: String) = library().let { graph.history.tracksForVibe(name).first() }
    override fun plays(track: Track) = graph.history.stats.value[track.path]?.count ?: 0
    override fun hides(track: Track) = graph.hidden.hidden.value.hides(track)
}

/** Loads notification artwork for the app's own "bobbee://art" URIs; anything else goes to the default loader. */
private class ArtBitmapLoader(private val context: Context) : BitmapLoader {
    private val executor: ListeningExecutorService = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
    private val fallback = DataSourceBitmapLoader.Builder(context).build()

    override fun supportsMimeType(mimeType: String): Boolean = fallback.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = fallback.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (uri.scheme != PlayerHub.ART_SCHEME) return fallback.loadBitmap(uri)
        return executor.submit<Bitmap> {
            val key = ArtKey(
                trackUri = Uri.parse(uri.getQueryParameter("track") ?: ""),
                albumId = uri.getQueryParameter("album")?.toLongOrNull() ?: -1,
                path = uri.getQueryParameter("path") ?: "",
            )
            // From the app's own cache of artwork.
            kotlinx.coroutines.runBlocking { app.bobbee.music.data.ArtCache.pixels(context, key, app.bobbee.music.data.ArtSizes.MEDIUM) }
                ?: throw IllegalStateException("No artwork")
        }
    }
}

/**
 * The player as the media session sees it: play and pause ease the volume, like the app's own buttons, and a new queue
 * from a controller goes through the hub, which keeps its own bookkeeping for it. A long queue is shown only in part
 * (see [SessionWindow]), and a paused YouTube song that loses its network shows paused, not failed (see [QuietPlayer]).
 */
private class FadingPlayer(private val hub: PlayerHub) : QuietPlayer(hub.player, hub::isQuietError) {
    override fun play() = hub.play()
    override fun pause() = hub.pause()
    override fun setPlayWhenReady(playWhenReady: Boolean) = if (playWhenReady) hub.play() else hub.pause()
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) = hub.replaceQueue(mediaItems, startIndex, startPositionMs)
    override fun setMediaItems(mediaItems: MutableList<MediaItem>, resetPosition: Boolean) =
        if (resetPosition) hub.replaceQueue(mediaItems, 0, 0L) else hub.replaceQueue(mediaItems, C.INDEX_UNSET, C.TIME_UNSET)
    override fun setMediaItems(mediaItems: MutableList<MediaItem>) = hub.replaceQueue(mediaItems, 0, 0L)
    override fun setMediaItem(mediaItem: MediaItem) = hub.replaceQueue(listOf(mediaItem), 0, 0L)
    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) = hub.replaceQueue(listOf(mediaItem), 0, startPositionMs)
    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) = setMediaItems(mutableListOf(mediaItem), resetPosition)
}
