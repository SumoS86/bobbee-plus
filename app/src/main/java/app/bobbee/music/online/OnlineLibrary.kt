package app.bobbee.music.online

import app.bobbee.music.data.DayGroup
import app.bobbee.music.data.Listen
import app.bobbee.music.data.OnlineTrackDao
import app.bobbee.music.data.OnlineTrackEntity
import app.bobbee.music.data.RankedTrack
import app.bobbee.music.data.StatsRange
import app.bobbee.music.data.byDay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** A playlist on the YouTube page: [covers] are its first songs. */
data class OnlinePlaylist(val id: Long, val name: String, val count: Int, val durationMs: Long, val covers: List<OnlineItem>)

/** One song in a YouTube page playlist ([itemId] tells two copies apart). */
data class OnlinePlaylistEntry(val itemId: Long, val playlistId: Long, val position: Int, val item: OnlineItem)

/** At most this many songs are copied from one YouTube playlist. */
const val IMPORT_LIMIT = 500

/**
 * The YouTube page's songs that Bobbee keeps (see OnlineTrackEntity): the ones saved to the page's Saved list, the ones
 * in its playlists and its history, the ones History's listens refer to, and the ones in the queue, so it can be
 * restored after a restart. Reading the tables only touches the phone's database; nothing here goes online.
 */
class OnlineLibrary(
    private val dao: OnlineTrackDao,
    private val playlistDao: app.bobbee.music.data.OnlinePlaylistDao,
    private val scope: CoroutineScope,
) {
    /** The Saved list, newest first. */
    val saved: StateFlow<List<OnlineItem>> = dao.saved()
        .map { rows -> rows.map { it.toItem() }.also(OnlineCatalog::addAll) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun save(item: OnlineItem) = dao.save(item.toRow(savedAt = null), System.currentTimeMillis())

    suspend fun unsave(path: String) = dao.setSaved(path, null)

    /** What's been heard from the page, newest first, by day. */
    val days: Flow<List<DayGroup>> = dao.recentPlays(2000).map { rows ->
        OnlineCatalog.addAll(rows.map { it.track.toItem() })
        byDay(rows.map { Listen(it.id, Online.track(it.track.toItem()), it.timestamp) })
    }

    /** What's been heard most from the page in the last [range]. */
    fun top(range: StatsRange, limit: Int = 100): Flow<List<RankedTrack>> {
        val from = range.days?.let { System.currentTimeMillis() - TimeUnit.DAYS.toMillis(it) } ?: 0L
        return dao.topPlays(from, limit).map { rows ->
            OnlineCatalog.addAll(rows.map { it.track.toItem() })
            rows.map { RankedTrack(Online.track(it.track.toItem()), it.count) }
        }
    }

    /**
     * The songs History's listens refer to, by path, as tracks (and added to the catalogue, so they play and can be
     * saved from there).
     */
    val listened: Flow<Map<String, app.bobbee.music.data.Track>> = dao.listened().map { rows ->
        rows.map { it.toItem() }.also(OnlineCatalog::addAll).associate { Online.pathFor(it.videoId) to Online.track(it) }
    }

    /** Keeps the details of the song at [path], for a listen of it counted in History. */
    fun keep(path: String) {
        val item = OnlineCatalog[path] ?: return
        scope.launch { dao.remember(listOf(item.toRow(savedAt = null))) }
    }

    /** Adds a play of the song at [path] to the page's history. */
    fun recordPlay(path: String) {
        val item = OnlineCatalog[path] ?: return
        scope.launch { dao.played(item.toRow(savedAt = null), System.currentTimeMillis()) }
    }

    fun clearHistory() {
        scope.launch { dao.clearPlays() }
    }

    /** Keeps what's needed to restore the queue: these songs, and none of the unsaved ones no longer in it or in the history. */
    suspend fun rememberQueued(items: List<OnlineItem>) {
        dao.remember(items.map { it.toRow(savedAt = null) })
        dao.forgetUnsaved(items.map { Online.pathFor(it.videoId) })
    }

    /** The kept songs among [paths], also added to the catalogue so the player can find them. */
    suspend fun load(paths: List<String>): List<OnlineItem> {
        val wanted = paths.filter(Online::isOnline).distinct()
        if (wanted.isEmpty()) return emptyList()
        return wanted.chunked(500).flatMap { dao.byPaths(it) }.map { it.toItem() }.also(OnlineCatalog::addAll)
    }

    // ---- playlists: made and kept on this phone; nothing is read from or written to anyone's YouTube account ----

    /**
     * The page's playlists, newest first, each with its first songs for its cover. Read only while something shows
     * them, so nothing of it runs while the page is off.
     */
    val playlists: StateFlow<List<OnlinePlaylist>> = kotlinx.coroutines.flow.combine(playlistDao.playlists(), playlistDao.covers()) { ps, covers ->
        val byList = covers.groupBy({ it.playlistId }, { it.track.toItem() })
        // In the catalogue too, which is where artwork finds their thumbnails (before a playlist was ever opened).
        byList.values.forEach(OnlineCatalog::addAll)
        ps.map { p -> OnlinePlaylist(p.id, p.name, p.count, p.durationMs, byList[p.id].orEmpty()) }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Playlist [id]'s songs, in order. */
    fun playlistEntries(id: Long): Flow<List<OnlinePlaylistEntry>> = playlistDao.items(id).map { rows ->
        rows.map { OnlinePlaylistEntry(it.itemId, it.playlistId, it.position, it.track.toItem()) }
            .also { list -> OnlineCatalog.addAll(list.map { it.item }) }
    }

    /** Makes a playlist called [name] holding [items], and returns its id. */
    suspend fun createPlaylist(name: String, items: List<OnlineItem> = emptyList(), source: String? = null): Long =
        playlistDao.create(
            app.bobbee.music.data.OnlinePlaylistEntity(name = name, created = System.currentTimeMillis(), source = source),
            items.map { it.toRow(savedAt = null) },
        )

    /** Adds [items] to the end of playlist [id], keeping their details; songs already in it aren't added twice. */
    suspend fun addToPlaylist(id: Long, items: List<OnlineItem>): Int = playlistDao.addSongs(id, items.map { it.toRow(savedAt = null) })

    suspend fun renamePlaylist(id: Long, name: String) = playlistDao.rename(id, name)

    suspend fun deletePlaylist(id: Long) = playlistDao.deletePlaylist(id)

    suspend fun removeFromPlaylist(entry: OnlinePlaylistEntry) = playlistDao.deleteItem(entry.itemId)

    /**
     * Puts back a song just taken out (for Undo): after [after], the song that was before it (null when it was first),
     * or at [oldIndex] if that song has gone too, even if the playlist was rearranged in the meantime.
     */
    suspend fun restoreToPlaylist(entry: OnlinePlaylistEntry, after: Long?, oldIndex: Int) = playlistDao.restoreItem(
        app.bobbee.music.data.OnlinePlaylistItemEntity(entry.itemId, entry.playlistId, Online.pathFor(entry.item.videoId), entry.position),
        entry.item.toRow(savedAt = null), after, oldIndex,
    )

    /** Saves the order of a playlist after a drag: [itemIds] from first to last. */
    suspend fun reorderPlaylist(itemIds: List<Long>) = playlistDao.reorder(itemIds)

    /**
     * Copies the public or unlisted YouTube playlist at [link] into a new playlist here, named after it, with up to
     * [limit] songs; [progress] hears how many have been read. It's a copy taken now: nothing keeps it in step later.
     */
    suspend fun importPlaylist(link: String, limit: Int = IMPORT_LIMIT, progress: (Int) -> Unit): ImportResult {
        val listId = PlaylistLink.id(link) ?: return ImportResult.Failed(OnlineProblem.NotAPlaylist)
        if (PlaylistLink.isMix(listId)) return ImportResult.Failed(OnlineProblem.Mix)
        if (PlaylistLink.isPersonal(listId)) return ImportResult.Failed(OnlineProblem.PrivatePlaylist)
        val found = try {
            YouTube.playlist(listId, limit, progress)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return ImportResult.Failed(OnlineProblem.ofImport(e))
        }
        OnlineCatalog.addAll(found.items)
        // Once it's all read, it's saved whole, even if Cancel comes in the meantime.
        val id = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            createPlaylist(found.name, found.items, source = PlaylistLink.url(listId))
        }
        return ImportResult.Done(id, found.name, found.items.size, cut = found.cut)
    }

    sealed interface ImportResult {
        /** Playlist [id] made, called [name], with [count] songs; [cut] when the YouTube one had more. */
        data class Done(val id: Long, val name: String, val count: Int, val cut: Boolean) : ImportResult
        data class Failed(val problem: OnlineProblem) : ImportResult
    }

    private fun OnlineTrackEntity.toItem() = OnlineItem(Online.videoId(path).orEmpty(), title, artist, durationMs, thumbUrl)

    private fun OnlineItem.toRow(savedAt: Long?) =
        OnlineTrackEntity(Online.pathFor(videoId), title, artist, album = "", durationMs = durationMs, thumbUrl = thumbUrl, savedAt = savedAt)
}
