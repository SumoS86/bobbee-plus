package app.bobbee.music.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** A stretch of time to sum listening over. */
sealed interface StatsWindow {
    /**
     * The last 7, 30 or 365 days, counting today, in whole days so the daily chart and the totals agree; or all time.
     */
    data class Last(val range: StatsRange) : StatsWindow
    data class CalendarMonth(val ym: YearMonth) : StatsWindow
    data class CalendarYear(val year: Int) : StatsWindow
}

/**
 * An item with how much it was listened to. [minutes] is the length of each counted listen added together; see
 * [Stats] for what that means.
 */
data class Ranked<T>(val item: T, val plays: Int, val minutes: Long)

/** An artist, with [art] their most played song in the window (for a picture). */
data class ArtistStat(val name: String, val art: Track)

/** An album (albums split across folders count as one), with [art] its most played song in the window. */
data class AlbumStat(val albumId: Long, val title: String, val artist: String, val art: Track)

data class StatsSummary(
    val window: StatsWindow,
    val minutes: Long,
    val plays: Int,
    /** Different songs heard. */
    val songs: Int,
    /** Different artists heard, with artists split the way the library splits them. */
    val artists: Int,
    /** Songs heard for the very first time inside the window. */
    val newSongs: Int,
    /** The most days in a row, inside the window, with at least one listen. */
    val longestStreakDays: Int,
    /** The day with the most minutes. */
    val busiestDay: LocalDate?,
    val topSong: Ranked<Track>?,
    val topArtist: Ranked<ArtistStat>?,
    val topAlbum: Ranked<AlbumStat>?,
)

/**
 * Listening stats, all worked out on the phone from listening history and the library.
 *
 * **Minutes** are the lengths of the songs listened to, added up: a listen is recorded once a song has played past
 * the "Count a listen after" point (Settings › Playback), and there's no record of how much more of it was heard. So
 * say "minutes of music", not "minutes listened". Songs from the YouTube page count only while their listens are
 * kept (Settings › YouTube › Count plays in History) and only if they're still known (saved or queued); others drop
 * out, as they do from History.
 *
 * Every flow updates when a listen is added or the library changes, and does its work off the main thread.
 */
interface Stats {
    fun summary(w: StatsWindow): Flow<StatsSummary>
    fun topSongs(w: StatsWindow, limit: Int): Flow<List<Ranked<Track>>>
    fun topArtists(w: StatsWindow, limit: Int): Flow<List<Ranked<ArtistStat>>>
    fun topAlbums(w: StatsWindow, limit: Int): Flow<List<Ranked<AlbumStat>>>
    fun topGenres(w: StatsWindow, limit: Int): Flow<List<Ranked<String>>>
    /** Every day in the window up to today, oldest first, days without listening included as 0. */
    fun minutesByDay(w: StatsWindow): Flow<List<Pair<LocalDate, Long>>>
    /** 24 entries, by local hour. */
    fun minutesByHour(w: StatsWindow): Flow<LongArray>
    /** 7 entries, Monday first. */
    fun minutesByWeekday(w: StatsWindow): Flow<LongArray>
    /** Songs first ever heard inside the window, the newest discovery first. */
    fun newDiscoveries(w: StatsWindow, limit: Int): Flow<List<Track>>
    /** Each month of [year] that has listening, with its most played song, in order. */
    fun songOfEachMonth(year: Int): Flow<List<Pair<YearMonth, Ranked<Track>>>>
    /** The window's first listen ("Your year started with…"). */
    fun firstListen(w: StatsWindow): Flow<Listen?>
    /** Years with any listening, newest first: which Recaps exist. */
    fun yearsWithListens(): Flow<List<Int>>
}

/** [from] up to (not including) [until], in epoch milliseconds, and the days a daily chart covers. */
data class WindowSpan(val from: Long, val until: Long, val firstDay: LocalDate?, val lastDay: LocalDate)

/** The pure arithmetic behind [Stats], kept apart for tests. */
object StatsMath {
    /** One listen, resolved to the library's track (a duplicate copy resolves to the copy that's shown). */
    data class Heard(val id: Long, val track: Track, val at: Long)

    fun span(w: StatsWindow, now: Long, zone: ZoneId, firstEver: Long?): WindowSpan {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun start(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val tomorrow = start(today.plusDays(1))
        return when (w) {
            is StatsWindow.Last -> when (val days = w.range.days) {
                null -> {
                    val first = firstEver?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                    WindowSpan(0L, tomorrow, first, today)
                }
                else -> today.minusDays(days - 1).let { WindowSpan(start(it), tomorrow, it, today) }
            }
            is StatsWindow.CalendarMonth -> {
                val first = w.ym.atDay(1)
                WindowSpan(start(first), start(w.ym.plusMonths(1).atDay(1)), first, minOf(w.ym.atEndOfMonth(), today))
            }
            is StatsWindow.CalendarYear -> {
                val first = LocalDate.of(w.year, 1, 1)
                WindowSpan(start(first), start(first.plusYears(1)), first, minOf(LocalDate.of(w.year, 12, 31), today))
            }
        }
    }

    fun resolve(rows: List<ListenEntity>, lib: Library, exclude: (Track) -> Boolean = { false }): List<Heard> =
        rows.mapNotNull { r -> lib.byPath[r.path]?.takeUnless(exclude)?.let { Heard(r.id, it, r.timestamp) } }

    /** When each track was first ever heard, by the path of the track it resolves to. */
    fun firstHeard(stats: Map<String, TrackStats>, lib: Library): Map<String, Long> {
        val out = HashMap<String, Long>()
        for ((path, s) in stats) {
            val track = lib.byPath[path] ?: continue
            val was = out[track.path]
            if (was == null || s.first < was) out[track.path] = s.first
        }
        return out
    }

    private fun minutes(ms: Long) = ms / 60_000

    /** Groups [heard] by [keys] (a listen can count for several, such as each of a song's artists), most played first. */
    private fun <K> groups(heard: List<Heard>, keys: (Heard) -> Collection<K>): List<Pair<K, List<Heard>>> {
        val map = LinkedHashMap<K, MutableList<Heard>>()
        for (h in heard) for (k in keys(h)) map.getOrPut(k) { ArrayList() }.add(h)
        return map.entries
            .map { (k, list) -> Triple(k, list, list.sumOf { it.track.durationMs }) }
            .sortedWith(
                compareByDescending<Triple<K, List<Heard>, Long>> { it.second.size }
                    .thenByDescending { it.third }
                    .thenByDescending { t -> t.second.maxOf { it.at } },
            )
            .map { it.first to it.second }
    }

    private fun <T> ranked(item: T, list: List<Heard>) = Ranked(item, list.size, minutes(list.sumOf { it.track.durationMs }))

    private fun topTrack(list: List<Heard>): Track = groups(list) { listOf(it.track.path) }.first().second.first().track

    fun topSongs(heard: List<Heard>, limit: Int): List<Ranked<Track>> =
        groups(heard) { listOf(it.track.path) }.take(limit).map { (_, list) -> ranked(list.first().track, list) }

    fun topArtists(heard: List<Heard>, lib: Library, limit: Int): List<Ranked<ArtistStat>> =
        groups(heard) { h -> h.track.artists.map { it.lowercase() }.distinct() }.take(limit).map { (key, list) ->
            val name = list.first().track.artists.first { it.lowercase() == key }
            ranked(ArtistStat(lib.findArtist(name)?.name ?: name, topTrack(list)), list)
        }

    fun topAlbums(heard: List<Heard>, lib: Library, limit: Int): List<Ranked<AlbumStat>> =
        groups(heard) { h -> listOfNotNull(h.track.albumId.takeIf { it >= 0 }?.let { lib.albumById[it]?.id }) }.take(limit).map { (id, list) ->
            val album = lib.albumById.getValue(id)
            ranked(AlbumStat(album.id, album.title, album.artist, topTrack(list)), list)
        }

    fun topGenres(heard: List<Heard>, limit: Int): List<Ranked<String>> =
        groups(heard) { h -> h.track.genres.map { it.lowercase() }.distinct() }.take(limit).map { (key, list) ->
            ranked(list.first().track.genres.first { it.lowercase() == key }, list)
        }

    private fun day(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    fun minutesByDay(heard: List<Heard>, span: WindowSpan, zone: ZoneId): List<Pair<LocalDate, Long>> {
        val first = span.firstDay ?: return emptyList()
        val ms = HashMap<LocalDate, Long>()
        for (h in heard) day(h.at, zone).let { ms[it] = (ms[it] ?: 0L) + h.track.durationMs }
        return generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(span.lastDay) }
            .map { it to minutes(ms[it] ?: 0L) }.toList()
    }

    fun minutesByHour(heard: List<Heard>, zone: ZoneId): LongArray {
        val ms = LongArray(24)
        for (h in heard) ms[Instant.ofEpochMilli(h.at).atZone(zone).hour] += h.track.durationMs
        return LongArray(24) { minutes(ms[it]) }
    }

    fun minutesByWeekday(heard: List<Heard>, zone: ZoneId): LongArray {
        val ms = LongArray(7)
        for (h in heard) ms[day(h.at, zone).dayOfWeek.value - DayOfWeek.MONDAY.value] += h.track.durationMs
        return LongArray(7) { minutes(ms[it]) }
    }

    fun newDiscoveries(heard: List<Heard>, first: Map<String, Long>, span: WindowSpan, limit: Int): List<Track> =
        heard.map { it.track }.distinctBy { it.path }
            .mapNotNull { t -> first[t.path]?.takeIf { it >= span.from && it < span.until }?.let { t to it } }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }

    fun longestStreak(heard: List<Heard>, zone: ZoneId): Int {
        val days = heard.map { day(it.at, zone) }.distinct().sorted()
        var best = 0
        var run = 0
        var prev: LocalDate? = null
        for (d in days) {
            run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
            best = maxOf(best, run)
            prev = d
        }
        return best
    }

    fun summary(w: StatsWindow, heard: List<Heard>, first: Map<String, Long>, span: WindowSpan, zone: ZoneId, lib: Library): StatsSummary {
        val byDay = HashMap<LocalDate, Long>()
        for (h in heard) day(h.at, zone).let { byDay[it] = (byDay[it] ?: 0L) + h.track.durationMs }
        return StatsSummary(
            window = w,
            minutes = minutes(heard.sumOf { it.track.durationMs }),
            plays = heard.size,
            songs = heard.distinctBy { it.track.path }.size,
            artists = heard.flatMap { h -> h.track.artists.map { it.lowercase() } }.distinct().size,
            newSongs = heard.map { it.track.path }.distinct().count { p -> first[p]?.let { it >= span.from && it < span.until } == true },
            longestStreakDays = longestStreak(heard, zone),
            busiestDay = byDay.entries.maxWithOrNull(compareBy<Map.Entry<LocalDate, Long>> { it.value }.thenBy { it.key })?.key,
            topSong = topSongs(heard, 1).firstOrNull(),
            topArtist = topArtists(heard, lib, 1).firstOrNull(),
            topAlbum = topAlbums(heard, lib, 1).firstOrNull(),
        )
    }

    fun songOfEachMonth(heard: List<Heard>, zone: ZoneId): List<Pair<YearMonth, Ranked<Track>>> =
        heard.groupBy { YearMonth.from(day(it.at, zone)) }.toSortedMap()
            .mapNotNull { (ym, list) -> topSongs(list, 1).firstOrNull()?.let { ym to it } }

    fun firstListen(heard: List<Heard>): Listen? = heard.minByOrNull { it.at }?.let { Listen(it.id, it.track, it.at) }
}

/** [Stats] over the database and the library. */
class StatsRepository(
    private val db: BobbeeDatabase,
    private val library: StateFlow<Library>,
    private val trackStats: StateFlow<Map<String, TrackStats>>,
    /** Hidden songs and artists, left out of every figure. */
    private val hidden: StateFlow<HiddenSet> = kotlinx.coroutines.flow.MutableStateFlow(HiddenSet()),
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val now: () -> Long = System::currentTimeMillis,
) : Stats {

    private class Window(val heard: List<StatsMath.Heard>, val first: Map<String, Long>, val span: WindowSpan, val lib: Library)

    /** The window's listens with what's needed to read them; [w]'s span is fixed when the flow is made. */
    private fun window(w: StatsWindow): Flow<Window> {
        val z = zone()
        val t = now()
        // All time starts at the first listen, which the listen counts know; the others are fixed.
        val draft = StatsMath.span(w, t, z, firstEver = null)
        return combine(db.listens().between(draft.from, draft.until - 1), library, trackStats, hidden) { rows, lib, st, h ->
            val span = if (w is StatsWindow.Last && w.range.days == null) StatsMath.span(w, t, z, st.values.minOfOrNull { it.first }) else draft
            Window(StatsMath.resolve(rows, lib, h::hides), StatsMath.firstHeard(st, lib), span, lib)
        }.flowOn(Dispatchers.Default)
    }

    override fun summary(w: StatsWindow) = window(w).map { StatsMath.summary(w, it.heard, it.first, it.span, zone(), it.lib) }.distinctUntilChanged()
    override fun topSongs(w: StatsWindow, limit: Int) = window(w).map { StatsMath.topSongs(it.heard, limit) }.distinctUntilChanged()
    override fun topArtists(w: StatsWindow, limit: Int) = window(w).map { StatsMath.topArtists(it.heard, it.lib, limit) }.distinctUntilChanged()
    override fun topAlbums(w: StatsWindow, limit: Int) = window(w).map { StatsMath.topAlbums(it.heard, it.lib, limit) }.distinctUntilChanged()
    override fun topGenres(w: StatsWindow, limit: Int) = window(w).map { StatsMath.topGenres(it.heard, limit) }.distinctUntilChanged()
    override fun minutesByDay(w: StatsWindow) = window(w).map { StatsMath.minutesByDay(it.heard, it.span, zone()) }.distinctUntilChanged()
    override fun minutesByHour(w: StatsWindow) = window(w).map { StatsMath.minutesByHour(it.heard, zone()) }.distinctUntilChanged { a, b -> a.contentEquals(b) }
    override fun minutesByWeekday(w: StatsWindow) = window(w).map { StatsMath.minutesByWeekday(it.heard, zone()) }.distinctUntilChanged { a, b -> a.contentEquals(b) }
    override fun newDiscoveries(w: StatsWindow, limit: Int) = window(w).map { StatsMath.newDiscoveries(it.heard, it.first, it.span, limit) }.distinctUntilChanged()
    override fun songOfEachMonth(year: Int) = window(StatsWindow.CalendarYear(year)).map { StatsMath.songOfEachMonth(it.heard, zone()) }.distinctUntilChanged()
    override fun firstListen(w: StatsWindow) = window(w).map { StatsMath.firstListen(it.heard) }.distinctUntilChanged()
    override fun yearsWithListens(): Flow<List<Int>> = db.listens().years()
}
