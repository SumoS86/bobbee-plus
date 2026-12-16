package app.bobbee.music.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Everything Bobbee keeps that isn't in the music files themselves. */
data class KeptData(
    val listens: List<ListenEntity>,
    val meta: List<TrackMetaEntity>,
    val playlists: List<Pair<PlaylistEntity, List<String>>>,
    val vibes: List<VibeEntity>,
    val savedQueues: List<SavedQueueEntity>,
    val ownLyrics: List<LyricsCacheEntity>,
    val settings: JSONObject?,
    val smartPlaylists: List<SmartPlaylistEntity> = emptyList(),
    val hidden: List<HiddenEntity> = emptyList(),
    /** The YouTube page's kept songs (Saved, and the ones its playlists, its history and the listens refer to). */
    val onlineTracks: List<OnlineTrackEntity> = emptyList(),
    /** The YouTube page's own history. */
    val onlinePlays: List<OnlinePlayEntity> = emptyList(),
    /** The YouTube page's playlists, each with its songs' paths in order. */
    val onlinePlaylists: List<Pair<OnlinePlaylistEntity, List<String>>> = emptyList(),
)

/** The backup file's format: one JSON object, readable by any later version. */
object BackupJson {
    const val FORMAT = 1
    /** The app name new backups carry. */
    const val APP = "Bobbee"
    /** Names a backup may carry: Bobbee's, which Bobbee+ writes too, and that of the app they grew out of, whose backups still restore. */
    val APPS = setOf(APP, "Lantern") // rename:keep

    fun write(d: KeptData, exportedAt: Long): JSONObject = JSONObject()
        .put("app", APP)
        .put("format", FORMAT)
        .put("exportedAt", exportedAt)
        .put("listens", JSONArray().also { a -> d.listens.forEach { a.put(JSONArray().put(it.path).put(it.timestamp)) } })
        .put("meta", JSONArray().also { a ->
            d.meta.forEach { a.put(JSONObject().put("path", it.path).put("liked", it.liked).put("rating", it.rating).put("lyricsOffsetMs", it.lyricsOffsetMs)) }
        })
        .put("playlists", JSONArray().also { a ->
            d.playlists.forEach { (p, paths) -> a.put(JSONObject().put("name", p.name).put("created", p.created).put("paths", JSONArray(paths))) }
        })
        .put("vibes", JSONArray().also { a -> d.vibes.forEach { a.put(JSONArray().put(it.path).put(it.vibe).put(it.added)) } })
        .put("savedQueues", JSONArray().also { a ->
            d.savedQueues.forEach {
                a.put(JSONObject().put("name", it.name).put("created", it.created).put("paths", JSONArray(it.paths.split('\n'))).put("index", it.index))
            }
        })
        .put("lyrics", JSONArray().also { a ->
            d.ownLyrics.forEach {
                a.put(JSONObject().put("path", it.path).put("kind", it.kind).put("text", it.text).put("source", it.source).put("fetchedAt", it.fetchedAt))
            }
        })
        .put("smartPlaylists", JSONArray().also { a ->
            d.smartPlaylists.forEach { a.put(JSONObject().put("name", it.name).put("created", it.created).put("rules", JSONObject(it.rules))) }
        })
        .put("hidden", JSONArray().also { a -> d.hidden.forEach { a.put(JSONArray().put(it.kind).put(it.key).put(it.at)) } })
        .put("youtubeSongs", JSONArray().also { a ->
            d.onlineTracks.forEach {
                a.put(
                    JSONObject().put("path", it.path).put("title", it.title).put("artist", it.artist).put("album", it.album)
                        .put("durationMs", it.durationMs).put("thumbUrl", it.thumbUrl ?: JSONObject.NULL).put("savedAt", it.savedAt ?: JSONObject.NULL),
                )
            }
        })
        .put("youtubePlays", JSONArray().also { a -> d.onlinePlays.forEach { a.put(JSONArray().put(it.path).put(it.timestamp)) } })
        .put("youtubePlaylists", JSONArray().also { a ->
            d.onlinePlaylists.forEach { (p, paths) ->
                a.put(JSONObject().put("name", p.name).put("created", p.created).put("source", p.source ?: JSONObject.NULL).put("paths", JSONArray(paths)))
            }
        })
        .apply { d.settings?.let { put("settings", it) } }

    fun read(o: JSONObject): KeptData {
        require(o.optString("app") in APPS) { "Not a Bobbee backup" }
        fun arr(name: String) = o.optJSONArray(name) ?: JSONArray()
        fun <T> JSONArray.list(f: (Int) -> T) = (0 until length()).map(f)
        fun JSONArray.strings() = list { getString(it) }
        fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name)
        fun JSONObject.time(name: String): Long? = if (isNull(name)) null else optLong(name)
        return KeptData(
            listens = arr("listens").list { i -> arr("listens").getJSONArray(i).let { ListenEntity(path = it.getString(0), timestamp = it.getLong(1)) } },
            meta = arr("meta").list { i ->
                arr("meta").getJSONObject(i).let { TrackMetaEntity(it.getString("path"), it.optBoolean("liked"), it.optInt("rating"), it.optLong("lyricsOffsetMs")) }
            },
            playlists = arr("playlists").list { i ->
                arr("playlists").getJSONObject(i).let { PlaylistEntity(name = it.getString("name"), created = it.optLong("created")) to (it.optJSONArray("paths") ?: JSONArray()).strings() }
            },
            vibes = arr("vibes").list { i -> arr("vibes").getJSONArray(i).let { VibeEntity(it.getString(0), it.getString(1), it.optLong(2)) } },
            savedQueues = arr("savedQueues").list { i ->
                arr("savedQueues").getJSONObject(i).let {
                    SavedQueueEntity(name = it.getString("name"), created = it.optLong("created"), paths = (it.optJSONArray("paths") ?: JSONArray()).strings().joinToString("\n"), index = it.optInt("index"))
                }
            },
            ownLyrics = arr("lyrics").list { i ->
                arr("lyrics").getJSONObject(i).let { LyricsCacheEntity(it.getString("path"), it.getString("kind"), it.optString("text"), it.optString("source"), it.optLong("fetchedAt"), pinned = true) }
            },
            settings = o.optJSONObject("settings"),
            hidden = arr("hidden").list { i -> arr("hidden").getJSONArray(i).let { HiddenEntity(it.getString(0), it.getString(1), it.optLong(2)) } }
                .filter { it.kind == HiddenEntity.SONG || it.kind == HiddenEntity.ARTIST },
            smartPlaylists = arr("smartPlaylists").list { i ->
                arr("smartPlaylists").getJSONObject(i).let {
                    SmartPlaylistEntity(name = it.getString("name"), created = it.optLong("created"), rules = (it.optJSONObject("rules") ?: JSONObject()).toString())
                }
            },
            // Backups before 0.12.1 have none of these.
            onlineTracks = arr("youtubeSongs").list { i ->
                arr("youtubeSongs").getJSONObject(i).let {
                    OnlineTrackEntity(
                        path = it.getString("path"), title = it.optString("title"), artist = it.optString("artist"), album = it.optString("album"),
                        durationMs = it.optLong("durationMs"), thumbUrl = it.text("thumbUrl"), savedAt = it.time("savedAt"),
                    )
                }
            }.filter { app.bobbee.music.online.Online.isOnline(it.path) },
            onlinePlays = arr("youtubePlays").list { i -> arr("youtubePlays").getJSONArray(i).let { OnlinePlayEntity(path = it.getString(0), timestamp = it.getLong(1)) } },
            onlinePlaylists = arr("youtubePlaylists").list { i ->
                arr("youtubePlaylists").getJSONObject(i).let {
                    OnlinePlaylistEntity(name = it.getString("name"), created = it.optLong("created"), source = it.text("source")) to
                        (it.optJSONArray("paths") ?: JSONArray()).strings()
                }
            },
        )
    }
}

/** How a restore decides what's already here. */
object BackupMerge {
    /**
     * Whether a playlist from a backup, made at [created] and called [name], is already among [here] (name and made-at
     * time of each playlist here). The time it was made identifies it, so renaming it here doesn't make it come back as a
     * second one; only when two here were made at the same moment does the name tell them apart.
     */
    fun alreadyHere(here: List<Pair<String, Long>>, name: String, created: Long): Boolean {
        val same = here.filter { it.second == created }
        return when (same.size) {
            0 -> false
            1 -> true
            else -> same.any { it.first == name }
        }
    }

    /** "Restored 1,234 listens, 5 playlists and 3 YouTube playlists": only what came across, or that nothing did. */
    fun message(r: Keeping.Restored): String {
        val f = java.text.NumberFormat.getIntegerInstance()
        fun n(count: Int, one: String, many: String) = if (count == 0) null else "${f.format(count)} ${if (count == 1) one else many}"
        val parts = listOfNotNull(
            n(r.listens, "listen", "listens"),
            n(r.playlists, "playlist", "playlists"),
            n(r.youtubePlaylists, "YouTube playlist", "YouTube playlists"),
            n(r.youtubeSaved, "saved YouTube song", "saved YouTube songs"),
            n(r.youtubePlays, "YouTube play", "YouTube plays"),
        )
        val said = when (parts.size) {
            0 -> "Nothing new in that backup: it's all here already"
            1 -> "Restored ${parts[0]}"
            else -> "Restored " + parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        }
        return when (val n = r.settingsUnread) {
            0 -> said
            Keeping.ALL_SETTINGS -> "$said (its settings couldn't be read)"
            1 -> "$said (1 setting couldn't be read)"
            else -> "$said (${f.format(n)} settings couldn't be read)"
        }
    }
}

/**
 * Finds where files moved to. Listens, likes, playlists and vibes are kept by file path, so moving a folder or
 * restoring on a new phone leaves them behind. A missing path is matched to a library file with the same name;
 * with several, the one sharing the most folder names (nearest the file first) wins, and ties are left alone.
 */
object Relink {
    fun find(keptPaths: Collection<String>, library: Library): Map<String, String> {
        val all = library.folders.values.flatten().ifEmpty { library.tracks }
        val byName = all.groupBy { it.fileName.lowercase() }
        val out = HashMap<String, String>()
        for (old in keptPaths.toSet()) {
            if (library.byPath[old] != null) continue
            val candidates = byName[old.substringAfterLast('/').lowercase()] ?: continue
            pick(old, candidates.map { it.path })?.let { out[old] = it }
        }
        return out
    }

    /** The candidate path sharing the most trailing folder names with [old], or null if that's a tie. */
    fun pick(old: String, candidates: List<String>): String? {
        if (candidates.size == 1) return candidates[0]
        val oldDirs = old.split('/').dropLast(1).reversed()
        fun shared(p: String): Int {
            val dirs = p.split('/').dropLast(1).reversed()
            var n = 0
            while (n < oldDirs.size && n < dirs.size && oldDirs[n].equals(dirs[n], ignoreCase = true)) n++
            return n
        }
        val scored = candidates.map { it to shared(it) }.sortedByDescending { it.second }
        return if (scored[0].second > scored[1].second) scored[0].first else null
    }
}

/** M3U / M3U8 playlists, for moving playlists to and from other apps. */
object M3u {
    fun write(tracks: List<Track>): String = buildString {
        append("#EXTM3U\n")
        for (t in tracks) {
            append("#EXTINF:").append(t.durationMs / 1000).append(',').append(t.artist).append(" - ").append(t.title).append('\n')
            append(t.path).append('\n')
        }
    }

    /** The file entries of a playlist, in order (comments and blank lines skipped). */
    fun entries(text: String): List<String> = text.removePrefix("\uFEFF").lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { if (it.startsWith("file://")) percentDecode(it.removePrefix("file://")) else it }
        .map { it.replace('\\', '/') }
        .toList()

    /** "%20" and friends back to characters (only file:// entries are encoded like this). */
    private fun percentDecode(s: String): String {
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 <= s.lastIndex && s.substring(i + 1, i + 3).toIntOrNull(16) != null) {
                bytes.write(s.substring(i + 1, i + 3).toInt(16))
                i += 3
            } else {
                bytes.write(c.toString().toByteArray())
                i++
            }
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    /** The library tracks a playlist's entries point to: by full path, or else by file name and folders. */
    fun resolve(entries: List<String>, library: Library): List<Track> {
        val all = library.folders.values.flatten().ifEmpty { library.tracks }
        val byName = all.groupBy { it.fileName.lowercase() }
        return entries.mapNotNull { e ->
            library.byPath[e] ?: byName[e.substringAfterLast('/').lowercase()]?.let { c ->
                Relink.pick(e, c.map { it.path })?.let { p -> library.byPath[p] }
            }
        }
    }
}

/** Saving and restoring backups, relinking moved files, and M3U playlists, on files picked by the person. */
class Keeping(private val context: Context, private val db: BobbeeDatabase, private val settings: SettingsRepository) {
    private val dao get() = db.keeping()

    enum class Work { BackingUp, Restoring }

    companion object {
        /** [Restored.settingsUnread] when the backup's settings couldn't be read at all. */
        const val ALL_SETTINGS = -1
    }

    private val _working = kotlinx.coroutines.flow.MutableStateFlow<Work?>(null)

    /** What's being done right now, if anything: one backup or restore at a time. */
    val working: kotlinx.coroutines.flow.StateFlow<Work?> = _working

    /** Test hook: called at each step of a restore, inside its transaction, so a test can fail it partway. */
    internal var restoreStep: ((String) -> Unit)? = null

    /** Runs [block] as [work] unless something else is already running; then it fails straight away. */
    private suspend fun <T> alone(work: Work, block: suspend () -> T): Result<T> {
        if (!_working.compareAndSet(null, work)) return Result.failure(IllegalStateException("Busy: ${_working.value}"))
        return try {
            Result.success(withContext(Dispatchers.IO) { block() })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _working.value = null
        }
    }

    suspend fun backup(uri: Uri): Result<Int> = alone(Work.BackingUp) {
        run {
            val items = dao.playlistItems().groupBy { it.playlistId }
            val onlineItems = dao.onlinePlaylistItems().groupBy { it.playlistId }
            val data = KeptData(
                listens = dao.listens(),
                meta = dao.meta(),
                playlists = dao.playlists().map { p -> p to items[p.id].orEmpty().map { it.path } },
                vibes = dao.vibes(),
                savedQueues = dao.savedQueues(),
                ownLyrics = dao.ownLyrics(),
                settings = settings.exportJson(),
                smartPlaylists = dao.smartPlaylists(),
                hidden = dao.hidden(),
                onlineTracks = onlineTracksToKeep(),
                onlinePlays = dao.onlinePlays(),
                onlinePlaylists = dao.onlinePlaylists().map { p -> p to onlineItems[p.id].orEmpty().map { it.path } },
            )
            val text = BackupJson.write(data, System.currentTimeMillis()).toString()
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            data.listens.size
        }
    }

    /**
     * The YouTube page's songs a backup keeps: saved ones, those its playlists, its history and the listens refer to,
     * and those in saved queues (so a saved queue plays them again after a restore).
     */
    private suspend fun onlineTracksToKeep(): List<OnlineTrackEntity> {
        val kept = dao.onlineTracks()
        val have = kept.mapTo(HashSet()) { it.path }
        val queued = dao.savedQueues().flatMap { q -> q.paths.split('\n') }
            .filter { app.bobbee.music.online.Online.isOnline(it) && it !in have }.distinct()
        return kept + queued.chunked(500).flatMap { dao.onlineTracksAt(it) }
    }

    data class Restored(
        val listens: Int,
        val playlists: Int,
        val vibes: Int,
        val youtubePlaylists: Int = 0,
        val youtubeSaved: Int = 0,
        val youtubePlays: Int = 0,
        /** How many of the backup's settings couldn't be read (left as they were here); [ALL_SETTINGS] for all of them. */
        val settingsUnread: Int = 0,
    )

    /**
     * Adds what's in a backup to what's here: nothing is deleted, and nothing already here is doubled. It's all or
     * nothing: every change is one transaction, so a restore that fails or is stopped partway leaves things as they were,
     * and the queue's tidying can't come in between (it would forget YouTube songs not yet in their playlists). The
     * settings come in last, once the rest is in. One restore (or backup) at a time.
     */
    suspend fun restore(uri: Uri): Result<Restored> = alone(Work.Restoring) {
        val text = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val d = BackupJson.read(JSONObject(text))
        val restored = db.withTransaction { merge(d) }
        // Settings on their own: the rest is in by now, so a bad entry among them mustn't make the restore look failed.
        val unread = try {
            d.settings?.let { settings.importJson(it) } ?: 0
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ALL_SETTINGS
        }
        restored.copy(settingsUnread = unread)
    }

    /** Puts [d] in, inside the restore's transaction; what's already here is read in it too. */
    private suspend fun merge(d: KeptData): Restored {
        val have = dao.listens().mapTo(HashSet()) { it.path to it.timestamp }
        val listens = d.listens.filter { (it.path to it.timestamp) !in have }.map { it.copy(id = 0) }
        listens.chunked(500).forEach { dao.insertListens(it) }
        restoreStep?.invoke("listens")
        if (d.meta.isNotEmpty()) dao.upsertMeta(d.meta)
        val playlistsHere = dao.playlists().map { it.name to it.created }
        var playlists = 0
        for ((p, paths) in d.playlists) {
            if (BackupMerge.alreadyHere(playlistsHere, p.name, p.created)) continue
            val id = dao.insertPlaylist(p.copy(id = 0))
            dao.insertPlaylistItems(paths.mapIndexed { i, path -> PlaylistItemEntity(playlistId = id, path = path, position = i) })
            playlists++
        }
        restoreStep?.invoke("playlists")
        dao.insertVibes(d.vibes)
        val queuesHere = dao.savedQueues().map { it.name to it.created }
        d.savedQueues.filterNot { BackupMerge.alreadyHere(queuesHere, it.name, it.created) }.forEach { dao.insertSavedQueue(it.copy(id = 0)) }
        if (d.ownLyrics.isNotEmpty()) dao.upsertLyrics(d.ownLyrics)
        val smartHere = dao.smartPlaylists().map { it.name to it.created }
        d.smartPlaylists.filterNot { BackupMerge.alreadyHere(smartHere, it.name, it.created) }.forEach { dao.insertSmartPlaylist(it.copy(id = 0)) }
        if (d.hidden.isNotEmpty()) dao.insertHidden(d.hidden)
        val online = mergeOnline(d)
        restoreStep?.invoke("youtube")
        return Restored(listens.size, playlists, d.vibes.size, online.first, online.second, online.third)
    }

    /**
     * The YouTube page's songs, history and playlists, added to what's here: a song saved in the backup is saved here
     * too, and a play or playlist already here isn't added twice. Returns how many playlists, newly saved songs and
     * plays came in.
     */
    private suspend fun mergeOnline(d: KeptData): Triple<Int, Int, Int> {
        // Saved in the backup and not saved here yet: new rows come in saved already, and others are marked saved.
        val savedHere = dao.onlineSavedPaths().toHashSet()
        val saved = d.onlineTracks.count { it.savedAt != null && it.path !in savedHere }
        if (d.onlineTracks.isNotEmpty()) dao.insertOnlineTracks(d.onlineTracks)
        d.onlineTracks.forEach { t -> t.savedAt?.let { dao.markOnlineSaved(t.path, it) } }
        val playsHere = dao.onlinePlays().mapTo(HashSet()) { it.path to it.timestamp }
        val plays = d.onlinePlays.filter { (it.path to it.timestamp) !in playsHere }.map { it.copy(id = 0) }
        plays.chunked(500).forEach { dao.insertOnlinePlays(it) }
        val listsHere = dao.onlinePlaylists().map { it.name to it.created }
        var lists = 0
        for ((p, paths) in d.onlinePlaylists) {
            if (BackupMerge.alreadyHere(listsHere, p.name, p.created)) continue
            val id = dao.insertOnlinePlaylist(p.copy(id = 0))
            dao.insertOnlinePlaylistItems(paths.mapIndexed { i, path -> OnlinePlaylistItemEntity(playlistId = id, path = path, position = i) })
            lists++
        }
        return Triple(lists, saved, plays.size)
    }

    /** Every path something is kept for. */
    suspend fun keptPaths(): Set<String> = withContext(Dispatchers.IO) {
        HashSet<String>().apply {
            dao.listens().mapTo(this) { it.path }
            dao.meta().mapTo(this) { it.path }
            dao.playlistItems().mapTo(this) { it.path }
            dao.vibes().mapTo(this) { it.path }
            dao.ownLyrics().mapTo(this) { it.path }
            dao.hidden().filter { it.kind == HiddenEntity.SONG }.mapTo(this) { it.key }
            dao.savedQueues().forEach { q -> addAll(q.paths.split('\n').filter { it.isNotEmpty() }) }
        }
    }

    suspend fun relink(moves: Map<String, String>) = withContext(Dispatchers.IO) { dao.relink(moves) }

    suspend fun exportM3u(uri: Uri, tracks: List<Track>): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(M3u.write(tracks).toByteArray()) } }
    }

    /** Reads an M3U file: its name (for the new playlist) and the library tracks it lists. */
    suspend fun importM3u(uri: Uri, library: Library): Result<Pair<String, List<Track>>> = withContext(Dispatchers.IO) {
        runCatching {
            val text = context.contentResolver.openInputStream(uri)!!.use { app.bobbee.music.lyrics.LyricsText.decode(it.readBytes()) }
            val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }?.substringBeforeLast('.')
                // A file:// address has no display name to ask for: use the file's own name.
                ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                ?: "Imported playlist"
            name to M3u.resolve(M3u.entries(text), library)
        }
    }
}
