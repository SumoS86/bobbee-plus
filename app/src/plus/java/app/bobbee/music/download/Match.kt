package app.bobbee.music.download

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Whether a song from YouTube is already among the user's files (from another app, say, or copied in by hand): the same
 * title once cleaned up as Bobbee+ cleans titles, the same first artist, and a length within two seconds. Case and
 * accents don't count. Pure, so it's unit-tested.
 */
object Match {
    /** A file as far as matching goes. */
    data class File(val path: String, val title: String, val artist: String, val durationMs: Long)

    private val MARKS = Regex("\\p{Mn}+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

    /** Lower case, no accents, punctuation as spaces. */
    fun key(s: String): String =
        NOT_WORD.replace(MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT), " ").trim()

    fun titleKey(title: String): String = key(Meta.cleanTitle(title).ifEmpty { title })

    private val ARTIST_SPLIT = Regex("""\s*(?:,|;|&|\+|\s(?:feat\.?|ft\.?|featuring|with|x|and)\s)\s*""", RegexOption.IGNORE_CASE)

    /** The first artist of a tag that may name several ("A, B", "A feat. B", "A & B"). */
    fun firstArtist(artist: String): String = artist.split(ARTIST_SPLIT).firstOrNull { it.isNotBlank() }?.trim() ?: artist.trim()

    /**
     * The first of [files] that is the song titled [title] by [artist], [durationMs] long; [prefer] goes first among
     * several. Without a known length nothing matches (a title and artist alone can be a live take or a remix).
     */
    fun find(files: Collection<File>, title: String, artist: String, durationMs: Long, prefer: (File) -> Boolean = { false }): File? {
        if (durationMs <= 0) return null
        val t = titleKey(title)
        val a = key(firstArtist(artist))
        if (t.isEmpty() || a.isEmpty()) return null
        val hits = files.filter { f ->
            f.durationMs > 0 && abs(f.durationMs - durationMs) <= SLACK_MS && titleKey(f.title) == t && key(firstArtist(f.artist)) == a
        }
        return hits.firstOrNull(prefer) ?: hits.firstOrNull()
    }

    const val SLACK_MS = 2_000L
}

/**
 * Where a song goes in a Bobbee playlist that a set of downloads adds to: in the set's own order, among the songs the
 * set has added so far, whichever order they finish in. Songs that failed leave no gap; when one is tried again and
 * finishes, it slots in where it belongs.
 */
object ListPlace {
    /**
     * [items] is the playlist in order, each given its place in the set when this set added it (null for everything
     * else). Returns the index a song at [place] goes in: just after the last of the set's songs before it, else just
     * before the first after it, else at the end.
     */
    fun index(items: List<Int?>, place: Int): Int {
        var after = -1
        var before = -1
        items.forEachIndexed { i, p ->
            if (p == null) return@forEachIndexed
            if (p < place) after = i else if (p > place && before < 0) before = i
        }
        return when {
            after >= 0 -> after + 1
            before >= 0 -> before
            else -> items.size
        }
    }
}
