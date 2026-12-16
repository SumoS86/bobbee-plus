package app.bobbee.music.data


/**
 * Where settings live. Every category page has its own route, opened from the overview; [Names] and [Folders] are
 * reached from Library, and [Sound] is the player's Sound panel rather than a page.
 */
enum class SettingsPage(val route: String, val title: String, val parent: SettingsPage? = null) {
    Appearance("settings/appearance", "Appearance"),
    Player("settings/player", "Player"),
    Playback("settings/playback", "Playback"),
    Lyrics("settings/lyrics", "Lyrics"),
    Library("settings/library", "Library"),
    YouTube("settings/youtube", "YouTube"),
    Downloads("settings/downloads", "Downloads"), // Bobbee+
    Gestures("settings/gestures", "Gestures"),
    Backup("settings/backup", "Backup"),
    About("settings/about", "About"),
    Names("settings/library/names", "Artist and genre names", Library),
    Effects("settings/appearance/effects", "Effects", Appearance),
    Folders("settings/folders", "Folders", Library),
    Sound("", "Sound"),
    ;

    /** "Library › Names"-style trail for search results, ending at [group] when there is one. */
    fun trail(group: String?): String {
        val pages = generateSequence(this) { it.parent }.toList().reversed().map { if (it == Sound) "Player › Sound" else it.title }
        return (pages + listOfNotNull(group)).joinToString(" › ")
    }

    companion object {
        /** The pages listed on the overview, in order (About sits apart, last). */
        val categories = listOf(Appearance, Player, Playback, Lyrics, Library, YouTube, Downloads /* Bobbee+ */, Gestures, Backup)
    }
}

/** What this phone can do, for settings that aren't available everywhere. */
data class Availability(
    val sdk: Int,
    val effects: Boolean = true,
    val preciseEq: Boolean = true,
    /** The Sound panel opens from the player, which needs something playing or queued. */
    val playerReady: Boolean = true,
)

/**
 * One setting (or action) that can be found by search. [keys] are the [Settings] properties it controls, so the
 * "Changed" filter can tell when it differs from the defaults; the drift test checks every property is listed here
 * or in [SettingsRegistry.notInSettings].
 */
data class SettingEntry(
    val id: String,
    val page: SettingsPage,
    val title: String,
    val group: String? = null,
    val keywords: List<String> = emptyList(),
    val keys: List<String> = emptyList(),
    /** Why it can't be used on this phone right now, or null. */
    val unavailable: (Availability) -> String? = { null },
    /**
     * False keeps it out of backups: settings that write to song files or describe this phone are only ever set by
     * hand on each phone, so restoring a backup elsewhere doesn't switch them on.
     */
    val inBackup: Boolean = true,
)

object SettingsRegistry {
    private const val NEEDS_PLAYER = "Opens from the player, once something is playing"

    val entries: List<SettingEntry> = app.bobbee.music.download.Plus.settingEntries /* Bobbee+ */ + listOf(
        // Appearance
        SettingEntry("theme", SettingsPage.Appearance, "Theme", "Colours", listOf("dark mode", "light mode", "night", "system"), listOf("themeMode")),
        SettingEntry("pure-black", SettingsPage.Appearance, "Pure black", "Colours", listOf("oled", "amoled", "black background", "dark"), listOf("pureBlack")),
        SettingEntry("colour-source", SettingsPage.Appearance, "Colours from", "Colours", listOf("color", "artwork", "wallpaper", "material you", "dynamic", "accent"), listOf("colorSource")),
        SettingEntry("preset", SettingsPage.Appearance, "Preset colour", "Colours", listOf("color", "garnet", "amethyst", "sapphire", "emerald", "accent"), listOf("preset")),
        SettingEntry("art-shape", SettingsPage.Appearance, "Artwork shape", "Player", listOf("cover", "cookie", "circle", "square", "clover"), listOf("artShape")),
        SettingEntry("track-row-size", SettingsPage.Appearance, "Row size", "Song lists", listOf("density", "compact", "comfortable", "rows", "height"), listOf("trackRowSize")),
        SettingEntry("track-row-artwork", SettingsPage.Appearance, "Artwork in lists", "Song lists", listOf("cover", "thumbnail", "rows", "image"), listOf("trackRowArtwork")),
        SettingEntry("track-row-heart", SettingsPage.Appearance, "Heart on favourites", "Song lists", listOf("like", "favourite", "favorite", "favourites", "favorites", "rows"), listOf("trackRowHeart")),
        SettingEntry("track-row-extra", SettingsPage.Appearance, "Extra line", "Song lists", listOf("album", "format", "folder", "details", "third line", "rows"), listOf("trackRowExtra")),
        SettingEntry("roundness", SettingsPage.Appearance, "Roundness", "Shapes", listOf("corners", "radius", "rounded", "sharp", "square"), listOf("roundness")),
        SettingEntry(
            "look", SettingsPage.Appearance, "Look", "Effects",
            listOf("performance", "pretty", "balanced", "effects", "smooth", "lag", "stutter", "battery", "animations", "mode"),
        ),
        SettingEntry(
            "look-auto", SettingsPage.Appearance, "Battery Saver switches to Performance", "Effects",
            listOf("battery saver", "power saving", "heat", "hot", "thermal", "automatic"), listOf("lookAuto"),
        ),

        // Appearance › Effects
        SettingEntry("velvet", SettingsPage.Effects, "Velvet finish", "Surfaces", listOf("texture", "grain", "sheen", "pile", "fabric"), listOf("lookVelvet")),
        SettingEntry("motion-style", SettingsPage.Effects, "Motion", "Motion", listOf("animations", "springs", "bounce", "reduce motion"), listOf("lookMotion")),
        SettingEntry("entrances", SettingsPage.Effects, "Staggered entrances", "Motion", listOf("animations", "fade in", "lists"), listOf("lookEntrances")),
        SettingEntry("artwork-motion", SettingsPage.Effects, "Artwork motion", "Motion", listOf("morph", "spin", "turn", "rotate", "circle"), listOf("lookArtworkMotion")),
        SettingEntry("wave-animation", SettingsPage.Effects, "Wave animation", "While playing", listOf("seekbar", "progress", "wavy"), listOf("lookWave")),
        SettingEntry("playing-bars", SettingsPage.Effects, "Playing bars", "While playing", listOf("equaliser bars", "now playing", "animation"), listOf("lookBars")),
        SettingEntry(
            "warp", SettingsPage.Effects, "Mini player warp", "While playing", listOf("shader", "swipe", "stretch", "jelly"), listOf("lookWarp"),
            unavailable = { if (it.sdk < 33) "Needs Android 13 or newer" else null },
        ),

        // Player
        SettingEntry("player-seekbar", SettingsPage.Player, "Seekbar", "Seekbar and time", listOf("progress", "wavy", "straight", "thick", "scrubber"), listOf("playerSeekbar")),
        SettingEntry("player-time-left", SettingsPage.Player, "Show time left", "Seekbar and time", listOf("remaining", "countdown", "duration", "length"), listOf("playerTimeLeft")),
        SettingEntry("player-buttons", SettingsPage.Player, "Buttons", "Buttons", listOf("toolbar", "icons", "shuffle", "repeat", "lyrics", "order", "hide"), listOf("playerButtons")),
        SettingEntry("player-layout", SettingsPage.Player, "Layout", "Layout", listOf("immersive", "full-bleed", "full bleed", "edge to edge", "design", "style", "now playing"), listOf("playerLayout")),
        SettingEntry("player-background", SettingsPage.Player, "Background", "Layout", listOf("backdrop", "artwork", "blur", "velvet", "gradient", "accent", "colour"), listOf("playerBackground")),
        SettingEntry("mini-artwork", SettingsPage.Player, "Mini player artwork", "Mini player", listOf("glow", "spinning", "spin", "round", "thumbnail", "cover", "capsule"), listOf("miniArtwork")),
        SettingEntry("mini-seekbar", SettingsPage.Player, "Mini player seek bar", "Mini player", listOf("ring", "wave", "progress", "scrub", "seek", "pill", "capsule"), listOf("miniSeekbar")),

        // YouTube
        SettingEntry(
            "youtube-page", SettingsPage.YouTube, "YouTube page", null,
            listOf("online", "stream", "search", "internet", "video", "tab", "music"), listOf("pageYoutube"),
        ),
        SettingEntry("youtube-quality", SettingsPage.YouTube, "Audio quality", "Playback", listOf("bitrate", "data", "mobile", "stream"), listOf("youtubeQuality")),
        SettingEntry(
            "youtube-history", SettingsPage.YouTube, "Keep a YouTube history", "History",
            listOf("listens", "recent", "played", "record", "online", "clear", "delete", "forget"), listOf("youtubeHistory"),
        ),
        SettingEntry(
            "youtube-count-plays", SettingsPage.YouTube, "Count plays in History", "History",
            listOf("listens", "stats", "most played", "history", "online"), listOf("youtubeCountPlays"),
        ),
        // Chosen with the tags on History itself; search leads to the setting that puts YouTube songs there. It's how
        // History is being viewed on this phone, so a backup leaves it out.
        SettingEntry(
            "history-sources", SettingsPage.YouTube, "History tags", "History",
            listOf("your music", "youtube", "filter", "listens", "most played", "show", "hide"), listOf("historySources"),
            inBackup = false,
        ),

        // Playback
        SettingEntry("fade-play-pause", SettingsPage.Playback, "Fade on play and pause", "Transitions", listOf("volume", "ease", "skip"), listOf("fadePlayPause")),
        SettingEntry(
            "between-songs", SettingsPage.Playback, "Between songs", "Transitions",
            listOf("fade", "crossfade", "transition", "gap", "gapless", "overlap", "seconds", "length"), listOf("fadeBetweenSeconds", "crossfade"),
        ),
        // The same control, found by its best-known name.
        SettingEntry("crossfade", SettingsPage.Playback, "Crossfade", "Transitions", listOf("overlap", "blend", "mix", "transition", "dj")),
        SettingEntry("replaygain", SettingsPage.Playback, "ReplayGain", "Volume normalisation", listOf("volume", "normalise", "normalize", "normalization", "loudness", "level", "even out"), listOf("replayGain")),
        SettingEntry("replaygain-preamp", SettingsPage.Playback, "Pre-amp", "Volume normalisation", listOf("replaygain", "gain", "volume", "boost"), listOf("replayGainPreampDb")),
        SettingEntry("replaygain-fallback", SettingsPage.Playback, "Songs without ReplayGain", "Volume normalisation", listOf("untagged", "volume", "gain"), listOf("replayGainFallbackDb")),
        SettingEntry("prevent-clipping", SettingsPage.Playback, "Prevent clipping", "Volume normalisation", listOf("distortion", "peak", "replaygain"), listOf("preventClipping")),
        SettingEntry("skip-silence", SettingsPage.Playback, "Skip silence", "Behaviour", listOf("gaps", "quiet", "trim"), listOf("skipSilence")),
        SettingEntry("resume-headphones", SettingsPage.Playback, "Resume on headphones", "Behaviour", listOf("bluetooth", "headset", "reconnect", "earbuds"), listOf("resumeOnHeadphones")),
        SettingEntry("pause-muted", SettingsPage.Playback, "Pause when muted", "Behaviour", listOf("volume", "zero", "silent", "mute", "quiet"), listOf("pauseWhenMuted")),
        SettingEntry("listen-count", SettingsPage.Playback, "Count a listen after", "Behaviour", listOf("history", "play count", "scrobble", "percent"), listOf("listenPercent")),
        SettingEntry("notification-buttons", SettingsPage.Playback, "Notification buttons", "Behaviour", listOf("lock screen", "media controls", "like", "favourites", "favorites", "heart", "shuffle", "repeat", "notification"), listOf("notificationButtons")),

        // Lyrics
        SettingEntry("lyrics-online", SettingsPage.Lyrics, "Fetch lyrics online", null, listOf("lrclib", "internet", "network", "download", "privacy"), listOf("lyricsOnline")),
        SettingEntry("lyrics-size", SettingsPage.Lyrics, "Lyrics text size", null, listOf("font", "bigger", "smaller", "large", "zoom", "readable"), listOf("lyricsSize")),
        SettingEntry("lyrics-background", SettingsPage.Lyrics, "Lyrics background", null, listOf("artwork", "blur", "colour", "color", "plain"), listOf("lyricsBackground")),
        SettingEntry("lyrics-dynamic", SettingsPage.Lyrics, "Dynamic lyrics", null, listOf("karaoke", "fill", "sweep", "synced", "animation", "battery", "highlight", "words"), listOf("lyricsDynamic")),
        SettingEntry("lyrics-romanise", SettingsPage.Lyrics, "Romanised lyrics", null, listOf("romanization", "romanisation", "pinyin", "korean", "japanese", "transliterate", "pronunciation", "latin"), listOf("lyricsRomanise")),
        SettingEntry("lyrics-tags", SettingsPage.Lyrics, "Lyrics in the song's tags", null, listOf("embedded", "synced", "timed", "lrc"), listOf("embeddedLyrics")),

        // Library
        SettingEntry("rescan", SettingsPage.Library, "Rescan", "Scan", listOf("index", "refresh", "reload", "scan", "update library")),
        SettingEntry("hidden", SettingsPage.Library, "Hidden songs and artists", "Hidden", listOf("hide", "block", "dislike", "never play", "exclude", "shuffle", "mixes")),
        SettingEntry("folders", SettingsPage.Folders, "Folders", null, listOf("exclude", "hide", "include", "directories", "left out"), listOf("excludedFolders")),
        SettingEntry("min-length", SettingsPage.Library, "Minimum track length", "Sources", listOf("short", "ringtones", "voice notes", "duration"), listOf("minTrackSeconds")),
        SettingEntry(
            "file-access", SettingsPage.Library, "All-files access", "Sources", listOf("permission", "storage", "lrc", "folder covers", "tag editing"),
            unavailable = { if (it.sdk < 30) "Only needed on Android 11 and newer" else null },
        ),
        SettingEntry(
            "names", SettingsPage.Names, "Artist and genre names", null, listOf("split", "feat", "featuring", "separators", "together"),
            listOf("artistSeparators", "artistExceptions", "genreSeparators", "genreExceptions"),
        ),

        // Gestures
        SettingEntry("vibration", SettingsPage.Gestures, "Vibration", null, listOf("haptics", "vibrate", "feedback", "buzz"), listOf("hapticStrength")),
        SettingEntry("swipe-right", SettingsPage.Gestures, "Swipe right", "Swiping songs", listOf("swipe", "play next", "queue", "like", "favourites", "favorites", "playlist", "gesture"), listOf("swipeRight")),
        SettingEntry("swipe-left", SettingsPage.Gestures, "Swipe left", "Swiping songs", listOf("swipe", "add to queue", "queue", "like", "favourites", "favorites", "playlist", "gesture"), listOf("swipeLeft")),
        SettingEntry("playlist-swipe", SettingsPage.Gestures, "In playlists", "Swiping songs", listOf("swipe", "remove", "playlist", "vibe"), listOf("playlistSwipe")),
        SettingEntry("guide-mini", SettingsPage.Gestures, "Mini player gestures", "How gestures work", listOf("swipe", "skip", "drag")),
        SettingEntry("guide-player", SettingsPage.Gestures, "Player gestures", "How gestures work", listOf("double tap", "like", "favourites", "favorites", "swipe", "skip")),
        SettingEntry("guide-queue", SettingsPage.Gestures, "Queue gestures", "How gestures work", listOf("reorder", "drag", "remove")),

        // Backup
        SettingEntry("backup", SettingsPage.Backup, "Back up", "Backup and restore", listOf("export", "save", "json", "backup", "last backup", "your data")),
        SettingEntry("restore", SettingsPage.Backup, "Restore", "Backup and restore", listOf("import", "backup")),
        SettingEntry("relink", SettingsPage.Backup, "Relink moved songs", "Moved songs", listOf("moved", "renamed", "missing", "path")),
        SettingEntry("vibes-in-files", SettingsPage.Backup, "Save vibes in song files", "Keep it with your files", listOf("mood", "tags", "vibes"), listOf("vibesInFiles"), inBackup = false),
        SettingEntry("ratings-in-files", SettingsPage.Backup, "Save ratings into song files", "Keep it with your files", listOf("stars", "rating", "popm", "tags")),

        // About
        SettingEntry("about", SettingsPage.About, "About", null, listOf("version", "licence", "license", "privacy", "font")),

        // The player's Sound panel
        SettingEntry(
            "equalizer", SettingsPage.Sound, "Equalizer", null, listOf("eq", "bass", "treble", "presets", "bands"), listOf("eqEnabled", "eqPreset", "eqBands"),
            unavailable = { if (!it.effects) "Not supported on this phone" else if (!it.playerReady) NEEDS_PLAYER else null },
        ),
        SettingEntry(
            "precise-eq", SettingsPage.Sound, "Precise equalizer", "Equalizer", listOf("dynamics", "limiter", "eq"), listOf("preciseEq"),
            unavailable = { if (!it.preciseEq) "Not supported on this phone" else if (!it.playerReady) NEEDS_PLAYER else null },
        ),
        SettingEntry("loudness-boost", SettingsPage.Sound, "Loudness boost", null, listOf("volume", "louder", "gain"), listOf("loudnessDb"), unavailable = { if (!it.playerReady) NEEDS_PLAYER else null }),
        SettingEntry("speed", SettingsPage.Sound, "Speed", null, listOf("tempo", "faster", "slower", "playback speed"), listOf("speed"), unavailable = { if (!it.playerReady) NEEDS_PLAYER else null }),
        SettingEntry("pitch", SettingsPage.Sound, "Pitch", null, listOf("key", "semitones"), listOf("pitchSemitones"), unavailable = { if (!it.playerReady) NEEDS_PLAYER else null }),
        SettingEntry("sleep-timer", SettingsPage.Sound, "Sleep timer", null, listOf("stop", "timer", "bedtime", "night"), unavailable = { if (!it.playerReady) NEEDS_PLAYER else null }),
    )

    /**
     * [Settings] properties with no setting of their own: pins are arranged on Home, the last fade length is
     * remembered while "Between songs" is Off, and the last backup's time is shown on Backup.
     */
    val notInSettings = setOf("speedDialPins", "lastFadeSeconds", "lastBackupAt", "youtubeNoticeSeen", "welcomeSeen")

    /** Properties left out of backups: settings marked so, and the last backup's time (a restore isn't a backup). */
    val notInBackup: Set<String> = entries.filter { !it.inBackup }.flatMap { it.keys }.toSet() + "lastBackupAt"

    fun byId(id: String): SettingEntry? = entries.firstOrNull { it.id == id }

    /**
     * Settings matching [query], best first, scored like track search: the title counts most, then keywords
     * (so "volume" finds ReplayGain), then the group and page names.
     */
    fun search(query: String): List<SettingEntry> {
        val words = SearchText.words(query)
        if (words.isEmpty()) return emptyList()
        return entries
            .map { e -> e to SearchRank.score(fieldsFor(e), words) }
            .filter { it.second > 0f }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private val searchFields = HashMap<String, List<SearchRank.Field>>()

    private fun fieldsFor(e: SettingEntry): List<SearchRank.Field> = synchronized(searchFields) {
        searchFields.getOrPut(e.id) {
            listOf(SearchRank.Field(e.title, 1f)) +
                e.keywords.map { SearchRank.Field(it, 0.8f) } +
                listOfNotNull(e.group?.let { SearchRank.Field(it, 0.5f) }, SearchRank.Field(e.page.title, 0.4f))
        }
    }

    @Volatile private var memo: Pair<Settings, Set<String>>? = null

    /**
     * Ids of the entries that differ from the defaults in [s]. The answer for the latest [s] is kept, so it's worked out
     * once (off the main thread, see the Settings warm-up) rather than on every open of Settings.
     */
    fun changedIds(s: Settings): Set<String> =
        knownChangedIds(s) ?: entries.filter { changed(it, s) }.map { it.id }.toSet().also { memo = s to it }

    /** [changedIds] if it's already known for [s], without working it out. */
    fun knownChangedIds(s: Settings): Set<String>? = memo?.takeIf { it.first == s }?.second

    /** Whether [entry] differs from the defaults in [s]. Actions and guides, with no [SettingEntry.keys], never do. */
    fun changed(entry: SettingEntry, s: Settings): Boolean = entry.keys.any { read(s, it) != read(DEFAULTS, it) }

    private val DEFAULTS = Settings()

    // Plain Java reflection (no kotlin-reflect); proguard-rules.pro keeps these field names in release builds.
    private val fields = HashMap<String, java.lang.reflect.Field>()

    private fun read(s: Settings, key: String): Any? {
        val f = synchronized(fields) {
            fields.getOrPut(key) { Settings::class.java.getDeclaredField(key).apply { isAccessible = true } }
        }
        return f.get(s)
    }
}
