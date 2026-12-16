package app.bobbee.music.download

import app.bobbee.music.AppGraph
import app.bobbee.music.data.Library
import app.bobbee.music.data.PlaylistEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Which Bobbee playlist a set's songs go in, if any. */
sealed interface ListChoice {
    data object None : ListChoice
    /** A new playlist called [name], made when the set is queued. */
    data class New(val name: String) : ListChoice
    /** One of the user's playlists (the Playlists tab's own). */
    data class Existing(val id: Long, val name: String) : ListChoice
}

/**
 * "Add to a playlist": each song goes into the Bobbee playlist as it finishes, in the set's order (see [ListPlace]),
 * never twice. It writes Bobbee's own playlist table as Bobbee's own code does, one song at a time, each in one
 * transaction.
 */
internal class PlaylistAdd(private val graph: AppGraph, private val dao: DownloadDao) {
    private val lock = Mutex()

    /** Makes the playlist for [ListChoice.New] and returns its id (or the chosen one's). */
    suspend fun target(choice: ListChoice): Long? = when (choice) {
        ListChoice.None -> null
        is ListChoice.Existing -> choice.id
        is ListChoice.New -> graph.db.playlists().insertPlaylist(PlaylistEntity(name = choice.name.trim(), created = System.currentTimeMillis()))
    }

    /**
     * Adds [job]'s song, the file at [path], to its group's playlist, unless it's in it already. Returns the playlist
     * item that stands for it (the one added, or the one already there), which places the set's later songs.
     */
    suspend fun add(job: JobEntity, group: GroupEntity, path: String): Long? = lock.withLock {
        val listId = group.playlistId ?: return null
        // The set's songs already in that Bobbee+ put there (now or downloading the same playlist before), with their
        // places in the set. Songs the user added themselves don't count: the set doesn't weave in among them.
        val claimed = dao.jobsOf(group.id).filter { it.listItem != null && it.id != job.id }
        val putThere = if (claimed.isEmpty()) emptySet() else dao.addedAmong(claimed.map { it.listItem!! }).toHashSet()
        val ours = claimed.filter { it.listItem in putThere }.associate { it.listItem!! to it.place }
        val lib = graph.library.library.value
        // The same song by any of its files: Bobbee+'s, the one being added, and copies the library counts as one.
        val same = (dao.savedOf(job.videoId).map { it.path } + path).mapTo(HashSet()) { shown(lib, it) }
        val item = withContext(Dispatchers.IO) {
            val db = graph.db
            @Suppress("DEPRECATION")
            db.runInTransaction(java.util.concurrent.Callable<Pair<Long, Boolean>?> {
                val sql = db.openHelper.writableDatabase
                val there = sql.query("SELECT 1 FROM playlists WHERE id = ?", arrayOf<Any?>(listId)).use { it.moveToFirst() }
                if (!there) return@Callable null
                if (job.listItem != null && sql.query("SELECT 1 FROM playlist_items WHERE id = ?", arrayOf<Any?>(job.listItem)).use { it.moveToFirst() }) {
                    return@Callable job.listItem to false
                }
                val items = ArrayList<Triple<Long, String, Int>>()
                sql.query("SELECT id, path, position FROM playlist_items WHERE playlistId = ? ORDER BY position, id", arrayOf<Any?>(listId)).use { c ->
                    while (c.moveToNext()) items += Triple(c.getLong(0), c.getString(1), c.getInt(2))
                }
                // Already in it: not added twice, but its place counts as this song's, so the set's others go round it.
                items.firstOrNull { shown(lib, it.second) in same }?.let { return@Callable it.first to false }
                val at = ListPlace.index(items.map { ours[it.first] }, job.place)
                val position = if (at < items.size) items[at].third else (items.lastOrNull()?.third ?: -1) + 1
                if (at < items.size) {
                    sql.execSQL("UPDATE playlist_items SET position = position + 1 WHERE playlistId = ? AND position >= ?", arrayOf<Any?>(listId, position))
                }
                sql.compileStatement("INSERT INTO playlist_items (playlistId, path, position) VALUES (?, ?, ?)").use { st ->
                    st.bindLong(1, listId)
                    st.bindString(2, path)
                    st.bindLong(3, position.toLong())
                    st.executeInsert() to true
                }
            })
        }
        if (item != null) {
            dao.setListItem(job.id, item.first)
            if (item.second) dao.added(AddedItem(item.first))
        }
        item?.first
    }

    /** The path the library shows for [path] (a copy of a song is shown as one of its copies). */
    private fun shown(lib: Library, path: String): String = lib.byPath[path]?.path ?: path
}
