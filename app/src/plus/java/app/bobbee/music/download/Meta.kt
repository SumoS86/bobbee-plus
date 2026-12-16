package app.bobbee.music.download

/** The tags a song is saved with. */
data class Tags(
    val title: String,
    val artists: List<String>,
    val album: String?,
    val albumArtist: String,
    /** yyyy-mm-dd when the release date is known, else just the year. */
    val date: String?,
    val year: String?,
    val trackNo: Int?,
    val trackTotal: Int?,
) {
    val artist: String get() = artists.joinToString(", ")
}

/** What an auto-generated ("Provided to YouTube by …") description says about the song. */
data class AutoInfo(val track: String, val artists: List<String>, val album: String?, val releaseDate: String?, val year: String?)

/**
 * Metadata clean-up: every song gets proper title, artist, album, album artist, date and track number tags, whether
 * it came from YouTube Music or a plain upload. Pure, so it's unit-tested.
 */
object Meta {
    // Bracketed noise in video titles: "(Official Music Video)", "[Lyrics]", "(HD)", "【MV】" ...
    private const val JUNK_WORDS = "official|video|audio|lyrics?|visuali[sz]er|m/?v|hd|hq|4k|remastered\\s+in\\s+4k" +
        "|full\\s+album|color\\s+coded|letra|legendado|explicit"
    private val JUNK_GROUP = Regex("""\s*[(\[{【]\s*[^)\]}】]*?\b(?:$JUNK_WORDS)\b[^)\]}】]*[)\]}】]""", RegexOption.IGNORE_CASE)
    /** Words in such brackets that mark a different recording: they stay ("(Live Video)" is "(Live)"). */
    private val VERSION = Regex("""\b(?:live|acoustic|remix(?:ed)?|remaster(?:ed)?|demo|unplugged|radio\s+edit)\b""", RegexOption.IGNORE_CASE)
    /** The video words in a junk bracket: what goes when the bracket stays. A 4K or HD "remaster" is the video's, so it goes too. */
    private val VIDEO_WORDS = Regex(
        """\b(?:(?:4k|hd)\s+remaster(?:ed)?|remaster(?:ed)?\s+in\s+(?:4k|hd)|(?:official\s+)?(?:music\s+|lyrics?\s+)?video|official|audio|lyrics?|""" +
            """visuali[sz]er|m/?v|hd|hq|4k|full\s+album|color\s+coded|letra|legendado|explicit)\b""",
        RegexOption.IGNORE_CASE,
    )
    /** Words left hanging once the video words go: "(Live in 4K)" is "(Live)", not "(Live in)". */
    private val DANGLING = Regex("""(?:\s+(?:in|on|at|with|w|from|and|&|\+))+$""", RegexOption.IGNORE_CASE)
    /** Brackets at the end of the artist side ("Erik Satie (Live)"): they belong to the song. */
    private val TRAILING_GROUPS = Regex("""(?:\s*[(\[](?!\s*(?:feat|ft|featuring)\b)[^)\]]*[)\]])+$""", RegexOption.IGNORE_CASE)
    /** A quoted song with a bracket after it: "'Blow The Candles' (Live)" is "Blow The Candles (Live)". */
    private val QUOTED_HEAD = Regex("""^['"“‘](.+?)['"”’](?=\s*[(\[]|$)""")
    private fun unquote(s: String) = QUOTED_HEAD.replace(s, "$1").trim('"', '\'', '“', '”')
    /** "Remastered" in a bracket that also says "video" is the video's ("(Official Video Remastered)"), like 4K or HD. */
    private val VIDEO = Regex("""\bvideos?\b""", RegexOption.IGNORE_CASE)
    private val REMASTER = Regex("""\bremaster(?:ed)?\b""", RegexOption.IGNORE_CASE)
    /** "Artist: Song", split only when the artist side is the channel's name ("Re: Letters" is a title). */
    private val COLON = Regex("""^([^:]+?)\s*:\s+(.+)$""")
    private val BRACKET_EDGES = Regex("""^[\s\-–—|/,:;·]+|[\s\-–—|/,:;·]+$""")
    private val JUNK_TAIL = Regex("""\s+(?:[|｜]|//)\s+.*$""")
    /** The same noise at the end of a title without brackets: "Song Official Video", "'Song' M/V" (as Bobbee's lyrics clean-up). */
    private val VIDEO_TAIL = Regex("""\s+(?:official\s+(?:music\s+)?video|official\s+audio|lyric\s+video|lyrics|(?:official\s+)?m\s*/?\s*v)\s*$""", RegexOption.IGNORE_CASE)
    private val ARTIST_SEP = Regex("""\s+[-–—~]\s+""")
    private val UPLOADER_NOISE = Regex("""(?:\s+-\s+Topic|VEVO|\s+Official)$""", RegexOption.IGNORE_CASE)
    private val ALBUM_PLAYLIST = Regex("""^(?:Album|EP|Single) [-–—] (.+)$""")
    private val SPACES = Regex("""\s{2,}""")

    fun cleanTitle(title: String): String = SPACES.replace(VIDEO_TAIL.replace(cleanBrackets(title), ""), " ").trim()

    /**
     * Junk brackets and " | …" tails gone, without [VIDEO_TAIL]: for titles that are already the song's own ("- Topic"
     * channels), where a last word like "Lyrics" is part of the name.
     */
    private fun cleanBrackets(title: String): String =
        SPACES.replace(JUNK_TAIL.replace(JUNK_GROUP.replace(title) { kept(it.value) }, ""), " ").trim()

    /** A junk bracket ([JUNK_GROUP]) as it stays in the title: its version words without the video words, or nothing. */
    private fun kept(bracket: String): String {
        val b = bracket.trim()
        val inside = b.substring(1, b.length - 1).let { if (VIDEO.containsMatchIn(it)) REMASTER.replace(it, " ") else it }
        val bare = BRACKET_EDGES.replace(SPACES.replace(VIDEO_WORDS.replace(inside, " "), " "), "")
        val left = BRACKET_EDGES.replace(DANGLING.replace(bare, ""), "")
        if (!VERSION.containsMatchIn(left)) return ""
        return " ${b.first()}$left${b.last()}"
    }

    /**
     * "Artist - Song (Official Video)" → ("Artist", "Song"). With the [uploader]'s name, "Song - Artist" on the
     * artist's own channel ("Vexations [Official Music Video] - Erik Satie" from Erik Satie) is turned round too, and
     * "Artist: Song" from it is split at the colon.
     */
    fun splitArtistTitle(title: String, uploader: String? = null): Pair<String?, String> {
        val cleaned = cleanTitle(title)
        val channel = uploader?.let { nameKey(cleanUploader(it)) }.orEmpty()
        // "Artist: Song" from the artist's own channel ("Vivaldi: The Four Seasons" from Vivaldi). Only then:
        // otherwise a colon is part of the title ("Re: Letters", "Part 2: …").
        if (channel.isNotEmpty()) COLON.matchEntire(cleaned)?.let { m ->
            val (x, y) = m.destructured
            if (y.isNotBlank() && nameKey(x) == channel) return x.trim() to unquote(y.trim())
        }
        val parts = cleaned.split(ARTIST_SEP, limit = 2)
        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
            val (a, b) = parts[0].trim() to parts[1].trim()
            // "\"Song\" - Artist": the quoted side is the song, though otherwise the left side is the artist.
            if (quoted(a) && !quoted(b)) return b to a.trim('"', '“', '”')
            // "Song - Artist" from the artist's channel: the side that names the channel is the artist.
            val tail = TRAILING_GROUPS.find(b)?.value.orEmpty()
            val bName = b.substring(0, b.length - tail.length).trim()
            if (channel.isNotEmpty() && nameKey(FEAT_TAIL.replace(bName, "")) == channel && nameKey(a) != channel) return bName to unquote(a) + tail
            return a to unquote(b)
        }
        return null to cleaned
    }

    /** "Artist feat. X": what follows the artist, left out when comparing it with the channel. */
    private val FEAT_TAIL = Regex("""\s*[(\[]?\s*\b(?:feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)

    /** A name for comparing: lower case, without spaces ("ErikSatie" from "ErikSatieVEVO" is "Erik Satie"). */
    private fun nameKey(s: String): String = s.lowercase().filterNot { it.isWhitespace() }

    private fun quoted(s: String) = s.length > 2 && s.first() in "\"“" && s.last() in "\"”"

    /**
     * The channel's name without " - Topic", "VEVO" or " Official". A run-together VEVO name stays as it is
     * ("MarlowReyesVEVO" is "MarlowReyes"): splitting it would mangle OneRepublic and McFly.
     */
    fun cleanUploader(name: String): String = UPLOADER_NOISE.replace(name, "").trim().ifEmpty { name }

    /** YouTube Music album playlists are titled "Album - Name", "EP - Name" or "Single - Name". */
    fun albumName(playlistTitle: String): String = ALBUM_PLAYLIST.matchEntire(playlistTitle)?.groupValues?.get(1) ?: playlistTitle

    fun parseAutoGenerated(description: String): AutoInfo? {
        if (!description.contains("Provided to YouTube by") && !description.contains("Auto-generated by YouTube")) return null
        val lines = description.lines().map { it.trim() }
        val i = lines.indexOfFirst { it.contains(" · ") }
        if (i < 0) return null
        val parts = lines[i].split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val album = lines.drop(i + 1).firstOrNull { it.isNotEmpty() }
            ?.takeUnless { it.startsWith("℗") || it.startsWith("©") || it.startsWith("Released on") || it.startsWith("Auto-generated") }
        val year = Regex("""℗\s*(\d{4})(?!\d)""").find(description)?.groupValues?.get(1)
        val release = Regex("""Released on\s*:\s*(\d{4}-\d{2}-\d{2})""").find(description)?.groupValues?.get(1)
        return AutoInfo(parts[0], parts.drop(1), album, release, year)
    }

    /**
     * The tags for a video titled [title] from [uploader], with its [description] and [uploadDate] (yyyy-mm-dd), and
     * whatever the album listing knew ([album]).
     */
    fun resolve(title: String, uploader: String, description: String, uploadDate: String?, album: AlbumRef?): Tags {
        val auto = parseAutoGenerated(description)
        val track: String
        val artists: List<String>
        when {
            auto != null -> { track = auto.track; artists = auto.artists }
            // Artist channels ("X - Topic") already have clean titles; don't split "Song - Remastered".
            uploader.endsWith(" - Topic") -> { track = cleanBrackets(title).ifEmpty { title }; artists = listOf(cleanUploader(uploader)) }
            else -> {
                val (a, t) = splitArtistTitle(title, uploader)
                track = t.ifEmpty { title }
                artists = listOf(a ?: cleanUploader(uploader).ifEmpty { "Unknown Artist" })
            }
        }
        // Prefers the music release date over the upload date.
        val (date, year) = when {
            auto?.releaseDate != null && (auto.year == null || auto.releaseDate.startsWith(auto.year)) -> auto.releaseDate to auto.releaseDate.take(4)
            auto?.year != null -> auto.year to auto.year
            uploadDate != null && uploadDate.length >= 4 -> uploadDate.take(4) to uploadDate.take(4)
            else -> null to null
        }
        return Tags(
            title = track,
            artists = artists,
            album = auto?.album ?: album?.name,
            albumArtist = album?.artist?.takeIf { it.isNotBlank() } ?: artists.first(),
            date = date,
            year = year,
            trackNo = album?.number,
            trackTotal = album?.total,
        )
    }

    private val URL = Regex("""https?://\S+""")
    private val BARE = Regex("""(?:www\.|(?:m\.|music\.)?youtube\.com/|youtu\.be/)\S+""", RegexOption.IGNORE_CASE)

    /** The first link in [text] (shared text often has words around it). */
    fun findUrl(text: String): String? =
        URL.find(text)?.value ?: BARE.find(text)?.value?.let { "https://$it" }

    /** A file or folder name that's safe everywhere. */
    fun safe(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().trim('.').trim().take(120).ifEmpty { "_" }

    /** `<Album Artist>/<Album>/` under Music. */
    fun folder(tags: Tags): String = "Music/${safe(tags.albumArtist)}/${safe(tags.album ?: "Singles")}/"

    /** Names a memory card (FAT) won't take for a file or folder, whatever follows the dot. */
    private val RESERVED = Regex("""^(?:con|prn|aux|nul|com\d|lpt\d)(?:\..*)?$""", RegexOption.IGNORE_CASE)

    /** What Android and memory cards can't store in a name. Slashes too, so a typed name is always one folder. */
    private val UNSTORABLE = Regex("""[\\/:*?"<>|\u0000-\u001f\u007f]""")

    /**
     * A typed folder name ("One folder for this playlist") made safe: what can't be stored is left out (emoji and
     * accents stay), spaces tidied, dots and spaces trimmed from the ends (a leading dot would hide it), the length kept
     * within what phones and cards allow. Null when nothing is left. Being one name with no slashes, the folder it makes
     * ([playlistFolder]) is always straight under Music.
     */
    fun folderName(typed: String): String? {
        var s = SPACES.replace(UNSTORABLE.replace(typed, "").replace('\t', ' '), " ").trim().trim('.', ' ')
        s = fit(s, maxChars = 100, maxBytes = 180).trimEnd('.', ' ')
        if (s.isEmpty()) return null
        return if (RESERVED.matches(s)) "${s}_" else s
    }

    /** `Music/<name>/` for a name from [folderName]. */
    fun playlistFolder(name: String): String {
        require(name.isNotEmpty() && '/' !in name && name != "." && name != "..") { "Not one folder name: $name" }
        return "Music/$name/"
    }

    /** Whether [folder] (a relative path such as `Music/Gym mix/`) is somewhere downloads may go: under Music, no `..`. */
    fun underMusic(folder: String): Boolean =
        folder.startsWith("Music/") && folder.endsWith("/") && folder.split('/').none { it == "." || it == ".." }

    /** [s] cut to [maxChars] UTF-16 units and [maxBytes] of UTF-8, never through the middle of a character. */
    internal fun fit(s: String, maxChars: Int, maxBytes: Int): String {
        var chars = 0
        var bytes = 0
        var end = 0
        while (end < s.length) {
            val cp = s.codePointAt(end)
            val n = Character.charCount(cp)
            val b = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            if (chars + n > maxChars || bytes + b > maxBytes) break
            chars += n
            bytes += b
            end += n
        }
        return s.substring(0, end)
    }

    /**
     * A song's name in a playlist's folder: `01 - Artist - Title.ext`, numbered by its place in the playlist so the
     * folder sorts in the playlist's order (Bobbee sorts "2" before "10", so 100 and on follow 99). Long names are cut
     * to fit a phone's or card's limit, the title first.
     */
    fun playlistFileName(number: Int, tags: Tags, ext: String): String {
        val head = "%02d - ".format(number)
        val artist = fit(safe(tags.artist), 80, 120)
        val roomForTitle = MAX_NAME_BYTES - utf8(head) - utf8(artist) - utf8(" - ") - utf8(".$ext")
        val title = fit(safe(tags.title), 120, roomForTitle.coerceAtLeast(16)).trimEnd()
        return "$head$artist - $title.$ext"
    }

    /** [playlistFileName], then names for when another song already has it: "(Live)" from its YouTube title, then "(2)" on. */
    fun playlistFileNames(number: Int, tags: Tags, videoTitle: String, ext: String): List<String> {
        val base = playlistFileName(number, tags, ext).removeSuffix(".$ext")
        val telling = dropped(videoTitle)?.let { fit("$base (${safe(it)})", 200, MAX_NAME_BYTES - utf8(".$ext")) }
        return listOf("$base.$ext") + listOfNotNull(telling?.let { "$it.$ext" }) + (2..99).map { "${fit(base, 190, MAX_NAME_BYTES - 10)} ($it).$ext" }
    }

    private const val MAX_NAME_BYTES = 240
    private fun utf8(s: String) = s.toByteArray(Charsets.UTF_8).size

    private val LEADING_NUMBER = Regex("""^(\d{1,4}) - """)

    /** The number for a song added to a folder on its own: one after the highest `NN - ` there, so it sorts last. */
    fun nextNumber(names: Collection<String>): Int =
        (names.mapNotNull { LEADING_NUMBER.find(it)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0) + 1

    fun fileName(tags: Tags, ext: String): String =
        (tags.trackNo?.let { "%02d - ".format(it) } ?: "") + safe(tags.title) + "." + ext

    /** Noise inside the brackets [cleanTitle] drops, for [dropped]. */
    private val NOISE = Regex("\\b(?:$JUNK_WORDS|music|lyric)\\b", RegexOption.IGNORE_CASE)

    /**
     * What the brackets [cleanTitle] drops from [title] still say once their noise is gone: "Song (Dance Practice Video)"
     * gives "Dance Practice", "Song (Official Video)" nothing ("Song (Live Video)" keeps "(Live)" in its title, so it gives
     * nothing here either). It tells two songs apart that clean up to the same title.
     */
    fun dropped(title: String): String? =
        JUNK_GROUP.findAll(title)
            .filter { kept(it.value).isEmpty() }
            .map { NOISE.replace(it.value.trim().trim('(', ')', '[', ']', '{', '}', '【', '】'), " ") }
            .map { SPACES.replace(it.replace(Regex("[^\\p{L}\\p{N}' ]"), " "), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifEmpty { null }

    /**
     * Names to save a song as, best first: the usual one ([fileName]); then, for when a different song already has it, one
     * keeping what its YouTube title ([videoTitle]) says that the cleaned title doesn't ("Song (Live).m4a"); then
     * "Song (2).m4a" and on.
     */
    fun fileNames(tags: Tags, videoTitle: String, ext: String): List<String> {
        val base = fileName(tags, ext).removeSuffix(".$ext")
        val telling = dropped(videoTitle)?.let { safe("$base ($it)") }
        return listOf("$base.$ext") + listOfNotNull(telling?.let { "$it.$ext" }) + (2..99).map { "$base ($it).$ext" }
    }
}
