package app.bobbee.music.download

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.abs

data class FoundLyrics(val plain: String?, val synced: String?, val instrumental: Boolean = false) {
    val kind get() = when { synced != null -> "synced"; plain != null -> "plain"; else -> "instrumental" }
    /** What gets embedded: synced when there is some, so players can scroll it. */
    val text get() = synced ?: plain
}

/**
 * Lyrics from LRCLIB (https://lrclib.net) for a download: an exact lookup first, then a search checked against
 * artist, title and length. Only asked while downloading, and only when Settings › Downloads › Add lyrics from
 * LRCLIB is on.
 */
class LyricsClient(userAgent: String, private val get: (String) -> String? = { Net.getText(it, userAgent) }) {
    fun find(artist: String, title: String, album: String?, durationSec: Long?): FoundLyrics? {
        val simple = simplifyTitle(title)
        for (name in linkedSetOf(title, simple)) {
            val record = call("get", "artist_name" to artist, "track_name" to name, "album_name" to album,
                "duration" to durationSec?.takeIf { it > 0 }?.toString())
            (record as? JSONObject)?.let { toLyrics(it) }?.let { return it }
        }
        for (params in listOf(
            arrayOf("artist_name" to artist, "track_name" to title),
            arrayOf("artist_name" to artist, "track_name" to simple),
            arrayOf<Pair<String, String?>>("q" to "$artist $simple"),
        )) {
            val results = call("search", *params) as? JSONArray ?: continue
            pick((0 until results.length()).map { results.getJSONObject(it) }, artist, simple, durationSec)?.let { return it }
        }
        return null
    }

    private fun call(endpoint: String, vararg params: Pair<String, String?>): Any? {
        val query = params.filter { !it.second.isNullOrEmpty() }
            .joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
        val body = get("$API/$endpoint?$query") ?: return null
        return if (body.trimStart().startsWith("[")) JSONArray(body) else JSONObject(body)
    }

    companion object {
        const val API = "https://lrclib.net/api"
        /** Synced lyrics whose length is further off than this belong to a different edit. */
        private const val SYNC_TOLERANCE = 3.0

        private val TIMESTAMP = Regex("""^\s*\[\d+:\d+(?:[.:]\d+)?]\s?""", RegexOption.MULTILINE)
        private val LRC_HEADER = Regex("""^\[[a-z]+:[^\]]*]\s*$\n?""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
        private val FEAT = Regex("""\s*[(\[](?:feat\.?|ft\.?|featuring|with)\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
        private val VERSION = Regex(
            """\s*[(\[][^)\]]*\b(?:remaster(?:ed)?|version|edit|mono|stereo|explicit|clean|deluxe)\b[^)\]]*[)\]]""" +
                """|\s+-\s+.*\b(?:remaster(?:ed)?|version|edit|mono|stereo)\b.*$""",
            RegexOption.IGNORE_CASE,
        )

        fun stripTimestamps(lrc: String) = TIMESTAMP.replace(LRC_HEADER.replace(lrc, ""), "").trim()

        fun simplifyTitle(title: String) = VERSION.replace(FEAT.replace(title, ""), "").trim().ifEmpty { title }

        private fun norm(text: String) =
            Normalizer.normalize(text, Normalizer.Form.NFKD).lowercase().replace(Regex("""[^\p{L}\p{N}_]+"""), "")

        private fun JSONObject.str(key: String) = optString(key, "").takeIf { !isNull(key) }.orEmpty().trim().ifEmpty { null }

        fun toLyrics(r: JSONObject, allowSynced: Boolean = true): FoundLyrics? {
            var synced = r.str("syncedLyrics")
            var plain = r.str("plainLyrics")
            if (!allowSynced) {
                plain = plain ?: synced?.let { stripTimestamps(it) }
                synced = null
            }
            if (synced != null || plain != null) return FoundLyrics(plain ?: stripTimestamps(synced!!), synced)
            if (r.optBoolean("instrumental")) return FoundLyrics(null, null, instrumental = true)
            return null
        }

        fun pick(results: List<JSONObject>, artist: String, title: String, durationSec: Long?): FoundLyrics? {
            val wantArtist = norm(artist)
            val wantTitle = norm(title)
            fun matches(r: JSONObject): Boolean {
                val a = norm(r.str("artistName").orEmpty())
                val t = norm(simplifyTitle(r.str("trackName").orEmpty()))
                return a.isNotEmpty() && (wantArtist in a || a in wantArtist) && t.isNotEmpty() && (wantTitle == t || wantTitle in t)
            }
            fun offset(r: JSONObject) = if (durationSec != null && durationSec > 0) abs(r.optDouble("duration", 0.0) - durationSec) else 0.0
            val candidates = results.filter { matches(it) && toLyrics(it) != null }
                .sortedWith(compareBy({ it.str("syncedLyrics") == null }, { offset(it) }))
            if (candidates.isEmpty()) return null
            candidates.firstOrNull { offset(it) <= SYNC_TOLERANCE }?.let { return toLyrics(it) }
            // A different edit of the song: the words are still right, the timings are not.
            return toLyrics(candidates.minBy { offset(it) }, allowSynced = false)
        }
    }
}

