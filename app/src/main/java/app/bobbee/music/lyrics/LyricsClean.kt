package app.bobbee.music.lyrics

import java.text.Normalizer

/**
 * Tidies titles and artist names before lyrics are looked up, and turns them into keys for telling whether two are
 * the same song. "Song (Remastered 2011)" by "ArtistVEVO" is looked up as "Song" by "Artist", and a YouTube upload
 * called "Artist - Song (Official Video)" as "Song" by "Artist". A live recording stays live: its title is tidied,
 * but only live lyrics records match it (see [LrclibMatch]).
 */
object LyricsClean {
    /** A bracketed part of a title: "(Remastered 2011)", "[Explicit]", "{Live}". */
    private val bracket = Regex("""\s*[(\[{]([^)\]}]*)[)\]}]""")

    /** The last " - " in a title and what follows it: "Song - 2011 Remaster". */
    private val dashTail = Regex("""^(.*\S)\s+[-–—]\s+(.+)$""")

    /** The first " - " in a title: "Artist - Song" in YouTube uploads. */
    private val dashHead = Regex("""^(.+?)\s+[-–—]\s+(.+)$""")

    /** Words that make a bracketed part, or the part after " - ", an extra rather than part of the song's name. */
    private val extraWords = Regex(
        """\b(re-?master(ed)?|(19|20)\d\d\s+(mix|version|edit)|radio\s+(edit|version|mix)|single\s+(edit|version)|album\s+version|explicit|clean|official|lyrics?|visuali[sz]er|audio|video|hd|hq|4k|m\s*/\s*v|mv|mono|stereo|bonus\s+track)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** How a bracketed part naming other artists, the producer or a film begins: "(feat. X)", "(From "Film")". */
    private val creditStart = Regex("""^\s*(feat\.?|ft\.?|featuring|with|prod\.?|produced\s+by|from)\s""", RegexOption.IGNORE_CASE)

    /** Other artists named after the title without brackets: "Song feat. X". */
    private val featTail = Regex("""\s+(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)

    /** Extras at the end of a YouTube title without brackets: "'Song' M/V", "Song Official Video". */
    private val videoTail = Regex("""\s+(official\s+(music\s+)?video|official\s+audio|lyric\s+video|lyrics|m\s*/\s*v|mv)\s*$""", RegexOption.IGNORE_CASE)

    private val liveWord = Regex("""\blive\b""", RegexOption.IGNORE_CASE)

    /** Album names of live recordings: "Live at Leeds", "Unplugged (Live)", "Live 1975-85". "Live Through This" isn't one. */
    private val liveAlbum = Regex(
        """\blive\s+(at|in|from|on)\b|[(\[{][^)\]}]*\blive\b[^)\]}]*[)\]}]|\s[-–—]\s.*\blive\b|^\s*live\s*$|^\s*live\s+\d""",
        RegexOption.IGNORE_CASE,
    )

    /** "Artist - Topic", YouTube's name for an artist's own music channel. */
    private val topic = Regex("""\s*-\s*topic\s*$""", RegexOption.IGNORE_CASE)
    private val vevo = Regex("""\s*vevo\s*$""", RegexOption.IGNORE_CASE)
    private val camel = Regex("""(?<=\p{Ll})(?=\p{Lu})""")

    /** What separates the main artist from the others in a name. "&", "and" and "+" stay: they're often one band's name. */
    private val otherArtists = Regex("""\s*[,;/]\s*|\s+(feat\.?|ft\.?|featuring|with|x|vs\.?)\s+""", RegexOption.IGNORE_CASE)

    /** The same, also splitting "&", "and" and "+", for comparing names: both sides are split alike. */
    private val anyArtists = Regex("""\s*[,;/&+]\s*|\s+(feat\.?|ft\.?|featuring|with|x|vs\.?|and)\s+""", RegexOption.IGNORE_CASE)

    private val marks = Regex("""\p{Mn}+""")
    private val spaces = Regex("""\s+""")
    private val quotes = Regex("""^["'“”‘’「」『』]+|["'“”‘’「」『』]+$""")

    /** Whether a bracketed part or a part after " - " is an extra: a remaster, an edit, a video, other artists. */
    private fun isExtra(part: String) =
        creditStart.containsMatchIn(part) || extraWords.containsMatchIn(part) || liveWord.containsMatchIn(part)

    /** [title] without bracketed extras, other artists, or a YouTube title's tail: "Song (Official Video) ft. X". */
    private fun withoutExtras(title: String): String {
        val t = bracket.replace(title) { m -> if (isExtra(m.groupValues[1])) "" else m.value }
        return videoTail.replace(featTail.replace(t, ""), "").replace(spaces, " ").trim()
    }

    /** [title] without its extras: "Song (Remastered 2011) [Explicit]" and "Song - Live at Wembley" become "Song". */
    fun title(title: String): String {
        var t = withoutExtras(title)
        while (true) {
            val m = dashTail.matchEntire(t.trim()) ?: break
            if (!isExtra(m.groupValues[2])) break
            t = m.groupValues[1]
        }
        t = t.replace(spaces, " ").trim().trimEnd('-', '–', '—', ' ').replace(quotes, "").trim()
        // A title that's nothing but extras ("(Intro)" or "Live") stays as it was.
        return t.ifEmpty { title.trim() }
    }

    /** Whether [title] says it's a live recording: "Song (Live)", "Song [Live at Wembley]", "Song - Live". */
    fun isLive(title: String): Boolean =
        bracket.findAll(title).any { liveWord.containsMatchIn(it.groupValues[1]) } ||
            dashTail.matchEntire(title.trim())?.let { liveWord.containsMatchIn(it.groupValues[2]) } == true

    /** Whether an album name says it's a live recording. */
    fun isLiveAlbum(album: String?): Boolean = album != null && liveAlbum.containsMatchIn(album)

    /** The main artist in [artist]: "Artist - Topic", "ArtistVEVO" and "Artist, Other" are all "Artist". */
    fun mainArtist(artist: String): String {
        var a = artist.trim().replace(topic, "")
        vevo.find(a)?.let { m ->
            a = a.substring(0, m.range.first)
            // "MarlowReyesVEVO" is "Marlow Reyes".
            if (' ' !in a) a = a.replace(camel, " ")
        }
        return a.split(otherArtists).firstOrNull { it.isNotBlank() }?.trim() ?: artist.trim()
    }

    /** Letters and digits only, in lower case and without accents, for comparing. */
    fun key(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "").filter { it.isLetterOrDigit() }

    /** A key for comparing song titles: "Rock & Roll (Remastered)" and "Rock and Roll" are the same. */
    fun titleKey(title: String): String = key(title(title).replace("&", " and "))

    /** A key for comparing artists: the first name in either, so "Simon & Garfunkel" and "Simon and Garfunkel" agree. */
    fun artistKey(artist: String): String {
        val main = mainArtist(artist)
        return key(main.split(anyArtists).firstOrNull { it.isNotBlank() } ?: main)
    }

    /**
     * [query] tidied for looking up: the title without extras and the main artist. For YouTube uploads
     * ([fromVideo]), and for any title starting with its own artist's name, "Artist - Song" is split; for uploads
     * whose channel isn't the artist, the name before the dash is taken as the artist. The album and length stay.
     */
    fun query(query: LyricsQuery, fromVideo: Boolean): LyricsQuery {
        var title = query.title
        var artist = mainArtist(query.artist)
        dashHead.matchEntire(withoutExtras(title))?.let { m ->
            val before = m.groupValues[1]
            val after = m.groupValues[2]
            if (artistKey(artist).isNotEmpty() && artistKey(before) == artistKey(artist)) {
                title = after
            } else if (fromVideo && !isExtra(title(after))) {
                // Not "Song - Remastered 2011": an upload by someone else, "Artist - Song".
                artist = mainArtist(before)
                title = after
            }
        }
        return query.copy(title = title(title), artist = artist)
    }
}
