package app.bobbee.music.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

data class TrackStats(val count: Int = 0, val first: Long = 0, val last: Long = 0)

enum class StatsRange(val label: String, val days: Long?) {
    Week("Week", 7), Month("Month", 30), Year("Year", 365), All("All time", null)
}

data class Listen(val id: Long, val track: Track, val timestamp: Long)
data class DayGroup(val day: LocalDate, val listens: List<Listen>)
data class Mix(val key: String, val name: String, val subtitle: String, val tracks: List<Track>)
data class LostMemories(val yearsAgo: Int, val tracks: List<Track>)
data class RankedTrack(val track: Track, val count: Int)

/**
 * Most played first. Duplicate copies of a song are merged into one track, so listens recorded under each copy's
 * path are added together here; listing that track once per copy crashed the Most played list (a repeated key).
 */
internal fun rank(counts: List<Pair<Track, Int>>): List<RankedTrack> =
    counts.groupBy { it.first.path }
        .map { (_, same) -> RankedTrack(same.first().first, same.sumOf { it.second }) }
        .sortedByDescending { it.count }

/**
 * Which listens History shows, chosen with its two tags: your own music's, the YouTube page's (counted when Settings ›
 * YouTube › Count plays in History is on), or both. One is always on: turning off the last one turns the other on.
 */
enum class HistorySources(val yourMusic: Boolean, val youtube: Boolean) {
    Both(true, true), YourMusic(true, false), YouTube(false, true);

    /** The "Your music" tag tapped. */
    fun toggleYourMusic(): HistorySources = if (yourMusic) YouTube else Both

    /** The "YouTube" tag tapped. */
    fun toggleYoutube(): HistorySources = if (youtube) YourMusic else Both

    fun shows(path: String): Boolean = if (app.bobbee.music.online.Online.isOnline(path)) youtube else yourMusic
}

/**
 * [playlists] with each count taken from the songs its page lists: the ones in the library now. A song whose file was
 * deleted, moved or left out keeps its row, so it comes back if the file does or is relinked, but it isn't counted.
 */
internal fun withLiveCounts(playlists: List<PlaylistWithCount>, items: List<PlaylistItemEntity>, library: Library): List<PlaylistWithCount> {
    val live = HashMap<Long, Int>()
    for (i in items) if (library.byPath[i.path] != null) live.merge(i.playlistId, 1, Int::plus)
    return playlists.map { p -> (live[p.id] ?: 0).let { n -> if (n == p.count) p else p.copy(count = n) } }
}

/**
 * A playlist's page: each of its [items] (in their order) whose song is in the library now, with that song. Bobbee+:
 * pulled out of [HistoryRepository.playlistTracks] so a test can hold [withLiveCounts] to exactly what the page lists.
 */
internal fun playlistPage(items: List<PlaylistItemEntity>, library: Library): List<Pair<PlaylistItemEntity, Track>> =
    items.mapNotNull { i -> library.byPath[i.path]?.let { i to it } }

/**
 * Each vibe's songs as its page lists them: the ones in the library now, in the order they were tagged, each once (two
 * copies of a song show as one track). A tag on a deleted or left-out file is kept, so it returns with the file.
 */
internal fun vibeTracks(rows: List<VibeEntity>, library: Library): Map<String, List<Track>> =
    rows.groupBy({ it.vibe }, { it.path }).mapValues { (_, paths) -> paths.mapNotNull { library.byPath[it] }.distinctBy { it.path } }

/** Every vibe with how many songs its page lists, most used first; a vibe with none in the library isn't shown. */
internal fun countVibes(byVibe: Map<String, List<Track>>): List<VibeCount> =
    byVibe.mapNotNull { (vibe, tracks) -> if (tracks.isEmpty()) null else VibeCount(vibe, tracks.size) }
        .sortedWith(compareByDescending<VibeCount> { it.count }.thenBy { it.vibe })

/** [list] (newest first) by the day each was heard, in the phone's own time zone. */
internal fun byDay(list: List<Listen>, zone: ZoneId = ZoneId.systemDefault()): List<DayGroup> =
    list.groupBy { java.time.Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
        .map { (d, l) -> DayGroup(d, l) }

/** Listen history (counted locally, never uploaded), ratings, likes, playlists and saved queues. */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryRepository(
    private val db: BobbeeDatabase,
    private val scope: CoroutineScope,
    private val library: StateFlow<Library>,
    /** Hidden songs and artists, left out of mixes, smart playlists and lost memories (see [HiddenSet]). */
    private val hidden: StateFlow<HiddenSet> = kotlinx.coroutines.flow.MutableStateFlow(HiddenSet()),
    /** Kept songs from the YouTube page that listens refer to, by path (see OnlineLibrary.listened). */
    private val onlineTracks: Flow<Map<String, Track>> = kotlinx.coroutines.flow.flowOf(emptyMap()),
    /** Called before a vibe is taken off songs, with their paths (see [VibeNotes]). */
    private val takingOff: suspend (paths: List<String>, vibe: String) -> Unit = { _, _ -> },
) {
    // These maps are built off the main thread (stats is rebuilt at every listen), and a StateFlow only passes on a map
    // that differs from the last one, so lists reading them don't recompose for a result that came out the same.
    val stats: StateFlow<Map<String, TrackStats>> = db.listens().counts()
        .map { list -> list.associate { it.path to TrackStats(it.count, it.firstAt, it.lastAt) } }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val meta: StateFlow<Map<String, TrackMetaEntity>> = db.meta().all()
        .map { list -> list.associateBy { it.path } }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val recentListens: Flow<List<Listen>> = combine(db.listens().recent(2000), library) { rows, lib ->
        rows.mapNotNull { r -> lib.byPath[r.path]?.let { Listen(r.id, it, r.timestamp) } }
    }

    /** Your music's listens and the YouTube page's counted ones (those whose songs are kept), newest first. */
    private val allListens: Flow<List<Listen>> = combine(db.listens().recent(2000), library, onlineTracks) { rows, lib, online ->
        rows.mapNotNull { r -> (lib.byPath[r.path] ?: online[r.path])?.let { Listen(r.id, it, r.timestamp) } }
    }

    /** History's days, with the listens of [sources] only, so each day's count and time are theirs. */
    fun days(sources: HistorySources): Flow<List<DayGroup>> =
        allListens.map { all -> byDay(all.filter { sources.shows(it.track.path) }) }.flowOn(Dispatchers.Default)

    /** Whether History holds any YouTube listens it can show; its tags appear only then. */
    val hasYoutubeListens: Flow<Boolean> = db.listens().anyOnline()

    /** Distinct tracks in the order they were last heard. */
    val recentTracks: Flow<List<Track>> = recentListens.map { list -> list.map { it.track }.distinctBy { it.path }.take(20) }

    /** The most played of [range], from the listens of [sources] (your own music unless said). */
    fun top(range: StatsRange, limit: Int = 100, sources: HistorySources = HistorySources.YourMusic): Flow<List<RankedTrack>> {
        val from = range.days?.let { System.currentTimeMillis() - TimeUnit.DAYS.toMillis(it) } ?: 0L
        val rows = db.listens().topOf(from, sources.yourMusic, sources.youtube, limit)
        val online = if (sources.youtube) onlineTracks else kotlinx.coroutines.flow.flowOf(emptyMap())
        return combine(rows, library, online) { r, lib, o ->
            rank(r.mapNotNull { c -> (lib.byPath[c.path] ?: o[c.path])?.let { it to c.count } })
        }
    }

    /** What you were listening to this week one (or more) years ago. */
    val lostMemories: Flow<LostMemories?> = run {
        val now = System.currentTimeMillis()
        val day = TimeUnit.DAYS.toMillis(1)
        val windows = (1..3).map { y ->
            val center = now - y * 365 * day
            db.listens().between(center - 3 * day, center + 4 * day).map { y to it }
        }
        combine(windows[0], windows[1], windows[2], library, hidden) { a, b, c, lib, h ->
            listOf(a, b, c).firstNotNullOfOrNull { (years, rows) ->
                val tracks = rows.mapNotNull { lib.byPath[it.path] }.distinctBy { it.path }.filterNot(h::hides)
                if (tracks.size >= 3) LostMemories(years, tracks) else null
            }
        }
    }

    // ---- vibes ----
    private val vibeRows: StateFlow<List<VibeEntity>> = db.vibes().all().stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Each vibe's songs in the library (see [vibeTracks]). */
    private val vibeTracksAll: Flow<Map<String, List<Track>>> = combine(vibeRows, library) { rows, lib -> vibeTracks(rows, lib) }.flowOn(Dispatchers.Default)

    /** Every vibe with how many of its songs are in the library, most used first (see [countVibes]). */
    val vibeCounts: Flow<List<VibeCount>> = vibeTracksAll.map { countVibes(it) }

    /** Track path → its vibes, in the order they were added. */
    val vibesByPath: StateFlow<Map<String, List<String>>> = vibeRows
        .map { rows -> rows.groupBy({ it.path }, { it.vibe }) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    fun tracksForVibe(vibe: String): Flow<List<Track>> = combine(vibeRows, library) { rows, lib ->
        vibeTracks(rows.filter { it.vibe == vibe }, lib)[vibe].orEmpty()
    }

    fun addVibe(paths: Collection<String>, raw: String): String? {
        val vibe = Vibes.normalize(raw) ?: return null
        val now = System.currentTimeMillis()
        changeVibes { insert(paths.map { VibeEntity(it, vibe, now) }) }
        return vibe
    }

    fun removeVibe(path: String, vibe: String) = changeVibes { takingOff(listOf(path), vibe); delete(path, vibe) }
    fun deleteVibe(vibe: String) = changeVibes { takingOff(paths(vibe), vibe); deleteVibe(vibe) }
    fun renameVibe(from: String, raw: String) {
        val to = Vibes.normalize(raw) ?: return
        if (to != from) changeVibes { takingOff(paths(from), from); rename(from, to); deleteVibe(from) }
    }

    private val changingVibes = Mutex()

    /** One after the other, so that an Undo comes after what it undoes. */
    private fun changeVibes(change: suspend VibeDao.() -> Unit) { scope.launch { changingVibes.withLock { db.vibes().change() } } }

    /** Tracks you've liked, newest library order. */
    val likedTracks: Flow<List<Track>> = combine(meta, library) { m, lib ->
        lib.tracks.filter { m[it.path]?.liked == true }
    }

    /** Mixes generated from listening history, vibes and the library. */
    val mixes: Flow<List<Mix>> = combine(library, stats, vibeRows, hidden) { all, st, vibes, h ->
        if (all.isEmpty) return@combine emptyList()
        // Mixes pick from what isn't hidden.
        val lib = if (h.isEmpty) all else all.copy(tracks = all.tracks.filterNot(h::hides))
        val now = System.currentTimeMillis()
        val day = TimeUnit.DAYS.toMillis(1)
        val out = ArrayList<Mix>()
        val onRepeat = lib.tracks.filter { (st[it.path]?.last ?: 0) > now - 30 * day }
            .sortedByDescending { st[it.path]?.count ?: 0 }.take(40)
        if (onRepeat.size >= 4) out += Mix("repeat", "On repeat", "Your last 30 days", onRepeat)
        val rediscover = lib.tracks.filter { val s = st[it.path]; s != null && s.count >= 3 && s.last < now - 90 * day }
            .sortedByDescending { st[it.path]?.count ?: 0 }.take(40)
        if (rediscover.size >= 4) out += Mix("rediscover", "Rediscover", "Loved, then forgotten", rediscover)
        val fresh = lib.tracks.sortedByDescending { it.dateAdded }.take(40)
        if (fresh.size >= 4) out += Mix("fresh", "Fresh adds", "Newest files", fresh)
        val unplayed = lib.tracks.filter { st[it.path] == null }.shuffled(java.util.Random(now / day)).take(40)
        if (unplayed.size >= 4) out += Mix("unplayed", "Never played", "Give these a go", unplayed)
        val genre = lib.tracks.filter { it.genre.isNotBlank() }.groupBy { it.genre }
            .maxByOrNull { (_, v) -> v.sumOf { st[it.path]?.count ?: 0 } }
        if (genre != null && genre.value.size >= 4) out += Mix("genre", genre.key, "Your top genre", genre.value.shuffled().take(40))
        // Your two biggest vibes become mixes too.
        vibes.groupBy({ it.vibe }, { it.path }).entries
            .sortedByDescending { it.value.size }
            .filter { it.value.size >= 3 }
            .take(2)
            .forEachIndexed { i, (vibe, paths) ->
                val tracks = paths.mapNotNull { lib.byPath[it] }
                if (tracks.size >= 3) out.add(minOf(i + 1, out.size), Mix("vibe:$vibe", "#$vibe", "Your vibe", tracks.shuffled()))
            }
        out
    }

    fun recordListen(path: String) {
        scope.launch { db.listens().insert(ListenEntity(path = path, timestamp = System.currentTimeMillis())) }
    }

    fun setLiked(path: String, liked: Boolean) = editMeta(path) { it.copy(liked = liked) }
    fun setRating(path: String, rating: Int) = editMeta(path) { it.copy(rating = rating) }
    fun setLyricsOffset(path: String, offsetMs: Long) = editMeta(path) { it.copy(lyricsOffsetMs = offsetMs) }

    private fun editMeta(path: String, block: (TrackMetaEntity) -> TrackMetaEntity) {
        scope.launch {
            val cur = db.meta().get(path) ?: TrackMetaEntity(path)
            db.meta().upsert(block(cur))
        }
    }

    // ---- playlists ----
    /** Your playlists, each counting the songs its page lists (see [withLiveCounts]). */
    val playlists: Flow<List<PlaylistWithCount>> = combine(db.playlists().playlists(), db.playlists().allItems(), library) { ps, items, lib ->
        withLiveCounts(ps, items, lib)
    }.flowOn(Dispatchers.Default)

    fun playlistTracks(id: Long): Flow<List<Pair<PlaylistItemEntity, Track>>> =
        combine(db.playlists().items(id), library) { items, lib -> playlistPage(items, lib) }

    /** Every playlist's tracks, in order. */
    val playlistTracksAll: Flow<Map<Long, List<Track>>> = combine(db.playlists().allItems(), library) { items, lib ->
        items.groupBy { it.playlistId }.mapValues { (_, v) -> v.mapNotNull { lib.byPath[it.path] } }
    }

    /** First tracks of each playlist, for the mosaic covers. */
    val playlistCovers: Flow<Map<Long, List<Track>>> = combine(db.playlists().allItems(), library) { items, lib ->
        items.groupBy { it.playlistId }.mapValues { (_, v) -> v.mapNotNull { lib.byPath[it.path] }.take(4) }
    }

    fun createPlaylist(name: String, paths: List<String> = emptyList()) {
        scope.launch {
            val id = db.playlists().insertPlaylist(PlaylistEntity(name = name, created = System.currentTimeMillis()))
            if (paths.isNotEmpty()) db.playlists().append(id, paths)
        }
    }

    fun addToPlaylist(id: Long, paths: List<String>) { scope.launch { db.playlists().append(id, paths) } }
    fun removeFromPlaylist(itemId: Long) { scope.launch { db.playlists().deleteItem(itemId) } }

    /** Puts back a song just removed from a playlist, in the same place (for Undo). */
    fun restorePlaylistItem(item: PlaylistItemEntity) { scope.launch { db.playlists().insertItems(listOf(item)) } }
    fun deletePlaylist(id: Long) { scope.launch { db.playlists().deletePlaylist(id) } }

    // ---- smart playlists ----
    val smartPlaylists: StateFlow<List<SmartPlaylist>> = db.smartPlaylists().all()
        .map { rows -> rows.mapNotNull { r -> runCatching { SmartPlaylist.fromJson(r.id, r.name, r.rules) }.getOrNull() } }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The songs [p] picks right now. */
    fun smartTracks(p: SmartPlaylist): List<Track> =
        SmartEval.tracks(p, library.value.tracks, stats.value, meta.value, vibesByPath.value).filterNot(hidden.value::hides)

    /** Each smart playlist's songs, kept up to date as you listen, like and tag. */
    val smartTracksAll: Flow<Map<Long, List<Track>>> = combine(smartPlaylists, library, stats, meta, vibesByPath) { ps, lib, st, m, v ->
        ps.associate { it.id to SmartEval.tracks(it, lib.tracks, st, m, v) }
    }.combine(hidden) { all, h -> if (h.isEmpty) all else all.mapValues { (_, tracks) -> tracks.filterNot(h::hides) } }
        .flowOn(Dispatchers.Default)

    /** Saves [p] (a new one when its id is 0) and returns its id. */
    suspend fun saveSmart(p: SmartPlaylist): Long =
        if (p.id == 0L) db.smartPlaylists().insert(SmartPlaylistEntity(name = p.name, created = System.currentTimeMillis(), rules = p.toJson()))
        else p.id.also { db.smartPlaylists().update(it, p.name, p.toJson()) }

    fun deleteSmart(id: Long) { scope.launch { db.smartPlaylists().delete(id) } }

    // ---- saved queues ----
    val savedQueues: Flow<List<SavedQueueEntity>> = db.savedQueues().all()

    fun saveQueue(name: String, paths: List<String>, index: Int) {
        scope.launch {
            db.savedQueues().insert(SavedQueueEntity(name = name, created = System.currentTimeMillis(), paths = paths.joinToString("\n"), index = index))
        }
    }

    fun deleteSavedQueue(id: Long) { scope.launch { db.savedQueues().delete(id) } }
}

object Vibes {
    /** Vibes are lower-case words joined with dashes, without the leading #. */
    fun normalize(raw: String): String? {
        val cleaned = raw.trim().trimStart('#').trim().lowercase()
            .replace(Regex("\\s+"), "-")
            .filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            // Trimmed again once cut: read back from a song's tags it has to come out the same.
            .trim('-', '_').take(32).trim('-', '_')
        return cleaned.ifEmpty { null }
    }

    val suggestions = listOf("happy", "chill", "focus", "late-night", "workout", "rainy-day", "sad", "roadtrip", "party", "sleep")
}
