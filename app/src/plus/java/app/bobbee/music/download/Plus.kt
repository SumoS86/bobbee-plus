package app.bobbee.music.download

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.AppGraph
import app.bobbee.music.data.Library
import app.bobbee.music.data.SettingEntry
import app.bobbee.music.data.SettingsPage
import app.bobbee.music.data.Track
import app.bobbee.music.online.Online
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Bobbee+'s way in: everything Bobbee's own files call for downloads goes through here, so each of those is one line
 * (marked "Bobbee+"), and merging Bobbee's updates rarely meets them.
 */
object Plus {
    const val ROUTE = "downloads"
    const val EXTRA_OPEN_DOWNLOADS = "app.bobbee.music.download.OPEN_DOWNLOADS"

    lateinit var downloads: Downloads
        private set
    private lateinit var graph: AppGraph

    /** Downloads come through the YouTube page: while it's off, nothing is looked up. */
    val pageOn: Boolean get() = ::graph.isInitialized && graph.settings.settings.value.pageYoutube

    /** The library as it is now (to find songs already there). */
    internal fun library(): Library = graph.library.library.value

    /**
     * The files Bobbee found on the phone that are within [Match.SLACK_MS] of [lengthMs] long, as a download matches
     * against them: short ones too, which the library leaves out under Settings › Library's minimum length (a 19-second
     * song was downloaded a second time beside its first copy), but not those in folders left out of the library. Read
     * straight from Bobbee's scan. Blocking.
     */
    internal fun filesNear(lengthMs: Long): List<Saver.LibraryFile> {
        val excluded = graph.settings.settings.value.excludedFolders
        val out = ArrayList<Saver.LibraryFile>()
        graph.db.openHelper.readableDatabase.query(
            "SELECT path, mediaId, title, artist, durationMs FROM library_tracks WHERE durationMs BETWEEN ? AND ?",
            arrayOf<Any>(lengthMs - Match.SLACK_MS, lengthMs + Match.SLACK_MS),
        ).use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0)
                if (path.startsWith("content://") || path.startsWith("file://") || path.startsWith("yt:")) continue
                val folder = path.substringBeforeLast('/')
                if (excluded.any { folder == it || folder.startsWith("$it/") }) continue
                out += Saver.LibraryFile(
                    Match.File(path, c.getString(2), c.getString(3), c.getLong(4)),
                    android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(1)),
                )
            }
        }
        return out
    }

    /**
     * Waits until Bobbee's settings have been read, so [filesNear] leaves out the folders kept out of the library: a
     * download job started with the app closed would otherwise see the defaults (no folders left out) for a moment.
     */
    internal suspend fun bobbeeSettingsLoaded() {
        graph.settings.loaded()
    }

    /** Called once the app's graph is made. */
    fun start(context: Context, graph: AppGraph) {
        this.graph = graph
        downloads = Downloads(context.applicationContext, graph.scope, graph)
        downloads.resume()
    }

    fun userAgent(context: Context): String {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
        return "Bobbee+/$version (Android; personal music downloader)"
    }

    /** Set by the notification, to open the Downloads screen. */
    val openDownloads = MutableStateFlow(false)

    /** A link shared to Bobbee+ (from the YouTube or YouTube Music apps), or the notification being tapped. */
    fun accepts(intent: Intent?): Boolean =
        intent != null && (intent.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false) || (intent.action == Intent.ACTION_SEND && intent.type == "text/plain"))

    fun handle(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false)) {
            intent.removeExtra(EXTRA_OPEN_DOWNLOADS)
            openDownloads.value = true
            return
        }
        LinkLookup.open(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(), lookNow = pageOn)
    }

    /**
     * The saved file of a song from the YouTube page, when Bobbee+ has downloaded it and it's in the library. That very
     * file: if the library shows another copy in its place (it merges copies of a song, and two uploads of one song can
     * look like copies), this one still plays, with the shown copy's details.
     */
    fun localCopy(track: Track, library: Library): Track? {
        val id = Online.videoId(track.path) ?: return null
        if (!::downloads.isInitialized) return null
        val saved = downloads.saved.value[id] ?: return null
        val shown = library.byPath[saved.path] ?: return null
        if (shown.path == saved.path) return shown
        val mediaId = runCatching { android.content.ContentUris.parseId(android.net.Uri.parse(saved.uri)) }.getOrNull() ?: return null
        return shown.copy(id = mediaId, path = saved.path, fileName = saved.path.substringAfterLast('/'))
    }

    /** Swaps YouTube songs that have been downloaded for their files, so they play offline and count as your music. */
    fun preferLocal(tracks: List<Track>, library: Library): List<Track> =
        if (tracks.none { Online.isOnline(it.path) }) tracks else tracks.map { localCopy(it, library) ?: it }

    /** A small mark on a YouTube song's row once it's downloaded. */
    @Composable
    fun DownloadedMark(path: String, tint: Color) {
        val id = Online.videoId(path) ?: return
        val saved by downloads.saved.collectAsStateWithLifecycle()
        if (id in saved) Icon(Icons.Rounded.DownloadDone, contentDescription = "Downloaded", tint = tint, modifier = Modifier.size(20.dp))
    }

    /** What Bobbee+ adds at the app's root: the download dialog, and opening Downloads from the notification. */
    @Composable
    fun Host() {
        val actions = app.bobbee.music.ui.LocalActions.current
        // Bobbee+ in front: songs left waiting (Android wouldn't start them from the background) carry on.
        androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
            downloads.kick()
            onStopOrDispose { }
        }
        val open by openDownloads.collectAsStateWithLifecycle()
        LaunchedEffect(open) {
            if (open) {
                openDownloads.value = false
                actions.go(ROUTE)
            }
        }
        // "Download the songs too" is off again each time the import closes.
        LaunchedEffect(Unit) {
            app.bobbee.music.online.OnlineImport.state.collect { if (it == app.bobbee.music.online.OnlineImport.State.Closed) importToo.value = false }
        }
        LinkDialogHost()
        DownloadDialogHost()
    }

    /** Settings › Downloads' icon. */
    val icon get() = Icons.Rounded.Download

    /** Settings › Downloads on the overview: the format, and what's going on. */
    fun status(): String {
        if (!::downloads.isInitialized) return ""
        val p = downloads.settings.prefs.value
        val active = downloads.jobs.value.count { it.jobState.active }
        return listOfNotNull(p.default.label, if (active > 0) "$active to go" else null, "Wi-Fi only".takeIf { p.wifiOnly }).joinToString(" · ")
    }

    /** What search finds on Settings › Downloads. They're kept in the fork's own store, not Bobbee's settings. */
    val settingEntries: List<SettingEntry> by lazy {
        val page = SettingsPage.Downloads
        listOf(
            SettingEntry("download-format", page, "Download as", "Format", listOf("format", "m4a", "opus", "mp3", "flac", "aac", "save", "youtube")),
            SettingEntry("download-mp3-quality", page, "MP3 quality", "Format", listOf("bitrate", "kbps", "320", "256", "192", "128", "mp3")),
            SettingEntry("download-lyrics", page, "Add lyrics from LRCLIB", "While downloading", listOf("lyrics", "lrclib", "synced", "words")),
            SettingEntry("download-wifi-only", page, "Only on Wi-Fi", "While downloading", listOf("wifi", "wi-fi", "mobile data", "metered", "cellular")),
            SettingEntry("downloads", page, "Downloads", "Downloads", listOf("queue", "progress", "failed", "retry", "cancel", "youtube")),
        )
    }

    /** Songs waiting for the download dialog (format, folder, playlist): from a song's sheet, "Download all", an import. */
    internal val ask = MutableStateFlow<Ask?>(null)

    /** Asks how to download [songs] (format, folder, playlist), then queues them; [title] heads the question. */
    fun downloadAs(title: String, songs: List<Song>, kind: SetKind = if (songs.size == 1) SetKind.Song else SetKind.Playlist) {
        if (songs.isNotEmpty()) ask.value = Ask(title, songs, kind)
    }

    /** "Download all" for a list of songs from the YouTube page (Saved, or one of its playlists). */
    fun downloadAll(title: String, items: List<app.bobbee.music.online.OnlineItem>) = downloadAs(title, items.map { it.toSong() }, SetKind.Playlist)

    /** "Download the songs too", in the YouTube page's "Import from a link". Off each time it opens. */
    internal val importToo = MutableStateFlow(false)

    /** The import dialog's "Download the songs too" switch (Bobbee+ only). */
    @Composable
    fun ImportSwitch() = ImportSwitchRow()

    /**
     * A playlist was imported (YouTube page playlist [id], called [name]): with "Download the songs too" on, the
     * download dialog opens for its songs, as for any playlist.
     */
    fun imported(id: Long, name: String) {
        if (!importToo.value) return
        importToo.value = false
        graph.scope.launch {
            val items = graph.online.playlistEntries(id).first().map { it.item }
            downloadAs(name, items.map { it.toSong() }, SetKind.Playlist)
        }
    }

    internal fun app.bobbee.music.online.OnlineItem.toSong() = Song(videoId, title, artist, durationMs, thumbUrl)
}
