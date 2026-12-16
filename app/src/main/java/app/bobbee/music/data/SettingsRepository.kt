package app.bobbee.music.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

enum class ThemeMode { System, Light, Dark }
enum class ColorSource { Artwork, Wallpaper, Preset }
enum class SchemePreset(val label: String, val seed: Int) {
    Garnet("Garnet", 0xFF7B1E3A.toInt()),
    Amethyst("Amethyst", 0xFF5B2A6E.toInt()),
    Sapphire("Sapphire", 0xFF1F3A73.toInt()),
    Emerald("Emerald", 0xFF1E5B44.toInt()),
}
/** ReplayGain: off, each song's own level, the album's level, or album level while an album plays in order (auto). */
enum class ReplayGainMode(val label: String) { Off("Off"), Track("Track"), Album("Album"), Auto("Auto") }

/** How big lyrics are drawn, as the main line's font size. */
enum class LyricsSize(val label: String, val sp: Int) { Small("S", 20), Medium("M", 24), Large("L", 30), Huge("XL", 36) }

/** What's behind the lyrics: the song's artwork, blurred, or the plain theme colour. */
enum class LyricsBackground(val label: String) { Artwork("Artwork"), Plain("Plain colour") }

/** When lyrics in a file's own tags are used: never, only if they're timed (default), or always first. */
enum class EmbeddedLyricsMode(val label: String) { Off("Off"), OnlySynced("Synced"), Always("Always") }

enum class ArtShape(val label: String) { Cookie("Cookie"), Scallop("Scallop"), Flower("Flower"), Sunny("Sunny"), Burst("Burst"), Clover("Clover"), Square("Square") }

data class Settings(
    val themeMode: ThemeMode = ThemeMode.System,
    val pureBlack: Boolean = true,
    val colorSource: ColorSource = ColorSource.Artwork,
    val preset: SchemePreset = SchemePreset.Garnet,
    val artShape: ArtShape = ArtShape.Cookie,
    val skipSilence: Boolean = false,
    val resumeOnHeadphones: Boolean = true,
    /** Pause when the music volume is turned right down, and carry on when it's turned back up. */
    val pauseWhenMuted: Boolean = false,
    val minTrackSeconds: Int = 30,
    val listenPercent: Int = 50,
    val eqEnabled: Boolean = false,
    val eqPreset: String = "flat",
    val eqBands: List<Float> = List(5) { 0f },
    val loudnessDb: Float = 0f,
    val speed: Float = 1f,
    val pitchSemitones: Float = 0f,
    /** What swiping a song right (start to end) and left does, in lists other than playlists and the queue. */
    val swipeRight: SwipeChoice = SwipeChoice.PlayNext,
    val swipeLeft: SwipeChoice = SwipeChoice.AddToQueue,
    /** In playlists (and a vibe's list), swiping removes both ways, or only left does. The queue always removes both ways. */
    val playlistSwipe: PlaylistSwipe = PlaylistSwipe.BothRemove,
    /** Keys of items pinned to the front of the Home speed dial, in order. */
    val speedDialPins: List<String> = emptyList(),
    /** Ease the volume in and out on play, pause and skip. */
    val fadePlayPause: Boolean = true,
    /** Fade each song out and the next one in over this many seconds (0 is off). Albums played in order stay gapless. */
    val fadeBetweenSeconds: Int = 0,
    /** Overlap the songs over those seconds (a true crossfade) instead of one fading out before the next fades in. */
    val crossfade: Boolean = false,
    /** Use the precise equalizer (DynamicsProcessing, with a limiter) where the phone has it. */
    val preciseEq: Boolean = true,
    val replayGain: ReplayGainMode = ReplayGainMode.Off,
    val replayGainPreampDb: Float = 0f,
    /** Gain for songs without ReplayGain tags, while ReplayGain is on. */
    val replayGainFallbackDb: Float = 0f,
    val preventClipping: Boolean = true,
    /** Look lyrics up online (LRCLIB) when a song has none. Off unless turned on. */
    val lyricsOnline: Boolean = false,
    val lyricsSize: LyricsSize = LyricsSize.Medium,
    val lyricsBackground: LyricsBackground = LyricsBackground.Plain,
    /** A romanised reading under lyric lines in other scripts (Korean, Cyrillic, kana…), worked out on the phone. */
    val lyricsRomanise: Boolean = false,
    /** The line being sung fills as it's sung; off, it lights up whole, with no redrawing while it's sung. */
    val lyricsDynamic: Boolean = true,
    val embeddedLyrics: EmbeddedLyricsMode = EmbeddedLyricsMode.OnlySynced,
    /** How strongly presses and gestures vibrate, 0 (off) to 100. */
    val hapticStrength: Int = 60,
    /** How combined artist and genre tags are split, and names never split. Null means the built-in lists. */
    val artistSeparators: List<String>? = null,
    val artistExceptions: List<String>? = null,
    val genreSeparators: List<String>? = null,
    val genreExceptions: List<String>? = null,
    /** Folders left out of the library (each with everything inside it). */
    val excludedFolders: List<String> = emptyList(),
    /** Keep each song's vibes in its MOOD tag too, and pick up vibes found there. Off unless turned on. */
    val vibesInFiles: Boolean = false,
    /** The fade length to go back to when "Between songs" is switched from Off to Fade or Crossfade. */
    val lastFadeSeconds: Int = 4,
    /** When the last backup was saved (0 for never). Not itself backed up. */
    val lastBackupAt: Long = 0L,
    // The effects (see [Look]); all on is how Bobbee has always looked.
    val lookVelvet: VelvetFinish = VelvetFinish.Full,
    val lookMotion: MotionStyle = MotionStyle.Expressive,
    val lookWarp: Boolean = true,
    val lookWave: Boolean = true,
    val lookBars: Boolean = true,
    val lookArtworkMotion: Boolean = true,
    val lookEntrances: Boolean = true,
    /** Switch to Performance while Battery Saver is on or the phone is hot. */
    val lookAuto: Boolean = true,
    // The full player (see PlayerOptions.kt). The background's default became Artwork in 0.8.0; the rest are as they were.
    val playerSeekbar: SeekbarStyle = SeekbarStyle.Wavy,
    /** Show the time left instead of the song's length. */
    val playerTimeLeft: Boolean = false,
    /** While dragging the seekbar, the time shows where you'd jump to. */
    /** The buttons under the play button, in order. Empty hides the bar. */
    val playerButtons: List<PlayerButton> = PlayerButton.defaults,
    val playerBackground: PlayerBackground = PlayerBackground.Artwork,
    // The player as redesigned in 0.8.0 (see PlayerOptions.kt).
    val playerLayout: PlayerLayout = PlayerLayout.Immersive,
    val miniArtwork: MiniArtwork = MiniArtwork.Glow,
    val miniSeekbar: MiniSeekbar = MiniSeekbar.Ring,
    val notificationButtons: NotificationButtons = NotificationButtons.LikeShuffle,
    /** The optional YouTube page (see online/). Off by default; while off, nothing of it runs and nothing goes online. */
    val pageYoutube: Boolean = false,
    /** The first-time notice about the YouTube page has been shown and accepted. */
    val youtubeNoticeSeen: Boolean = false,
    /** The first-run welcome has been finished (or skipped by having nothing to show). */
    val welcomeSeen: Boolean = false,
    val youtubeQuality: OnlineQuality = OnlineQuality.Best,
    /** Count plays from the YouTube page in History and stats. */
    val youtubeCountPlays: Boolean = false,
    /** Keep the YouTube page's own history of what's been heard from it. */
    val youtubeHistory: Boolean = true,
    /** Which listens History shows, chosen with its tags (they only show while it holds YouTube listens). */
    val historySources: HistorySources = HistorySources.Both,
    // Song lists and shapes; the defaults are how they have always been.
    val trackRowSize: TrackRowSize = TrackRowSize.Comfortable,
    val trackRowArtwork: Boolean = true,
    /** A small heart on liked songs in lists. */
    val trackRowHeart: Boolean = false,
    val trackRowExtra: TrackExtraLine = TrackExtraLine.None,
    val roundness: Roundness = Roundness.Default,
)

data class SavedPlayback(val paths: List<String>, val index: Int, val positionMs: Long, val inserted: Set<Int>)

private val Context.dataStore by preferencesDataStore("settings")

internal object SettingsKeys {
    val themeMode = stringPreferencesKey("theme_mode")
    val pureBlack = booleanPreferencesKey("pure_black")
    val colorSource = stringPreferencesKey("color_source")
    val preset = stringPreferencesKey("preset")
    val artShape = stringPreferencesKey("art_shape")
    val skipSilence = booleanPreferencesKey("skip_silence")
    val resumeOnHeadphones = booleanPreferencesKey("resume_headphones")
    val pauseWhenMuted = booleanPreferencesKey("pause_when_muted")
    val minTrackSeconds = intPreferencesKey("min_track_seconds")
    val listenPercent = intPreferencesKey("listen_percent")
    val eqEnabled = booleanPreferencesKey("eq_enabled")
    val eqPreset = stringPreferencesKey("eq_preset")
    val eqBands = stringPreferencesKey("eq_bands")
    val loudness = floatPreferencesKey("loudness_db")
    val speed = floatPreferencesKey("speed")
    val pitch = floatPreferencesKey("pitch_semitones")
    val swipeRight = stringPreferencesKey("swipe_right")
    val swipeLeft = stringPreferencesKey("swipe_left")
    val playlistSwipe = stringPreferencesKey("playlist_swipe")
    /** Before 0.12.6, one switch for both swipes ("Swipe tracks to queue"). Only read, to carry it over. */
    val legacyTrackSwipes = booleanPreferencesKey("track_swipes")
    val speedDialPins = stringPreferencesKey("speed_dial_pins")
    val excludedFolders = stringPreferencesKey("excluded_folders")
    val hapticStrength = intPreferencesKey("haptic_strength")
    val artistSeparators = stringPreferencesKey("artist_separators")
    val artistExceptions = stringPreferencesKey("artist_exceptions")
    val genreSeparators = stringPreferencesKey("genre_separators")
    val genreExceptions = stringPreferencesKey("genre_exceptions")
    val lyricsOnline = booleanPreferencesKey("lyrics_online")
    val lyricsSize = stringPreferencesKey("lyrics_size")
    val lyricsBackground = stringPreferencesKey("lyrics_background")
    val lyricsRomanise = booleanPreferencesKey("lyrics_romanise")
    val lyricsDynamic = booleanPreferencesKey("lyrics_dynamic")
    val vibesInFiles = booleanPreferencesKey("vibes_in_files")
    val fadePlayPause = booleanPreferencesKey("fade_play_pause")
    val fadeBetweenSeconds = intPreferencesKey("fade_between_seconds")
    val crossfade = booleanPreferencesKey("crossfade")
    val preciseEq = booleanPreferencesKey("precise_eq")
    val replayGain = stringPreferencesKey("replay_gain")
    val replayGainPreampDb = floatPreferencesKey("replay_gain_preamp_db")
    val replayGainFallbackDb = floatPreferencesKey("replay_gain_fallback_db")
    val preventClipping = booleanPreferencesKey("prevent_clipping")
    val embeddedLyrics = stringPreferencesKey("embedded_lyrics")
    val queuePaths = stringPreferencesKey("queue_paths")
    val queueIndex = intPreferencesKey("queue_index")
    val queuePos = longPreferencesKey("queue_position")
    val queueInserted = stringPreferencesKey("queue_inserted")
    val lastFadeSeconds = intPreferencesKey("fade_last_seconds")
    val lastBackupAt = longPreferencesKey("last_backup_at")
    val lookVelvet = stringPreferencesKey("look_velvet")
    val lookMotion = stringPreferencesKey("look_motion")
    val lookWarp = booleanPreferencesKey("look_warp")
    val lookWave = booleanPreferencesKey("look_wave")
    val lookBars = booleanPreferencesKey("look_bars")
    val lookArtworkMotion = booleanPreferencesKey("look_artwork_motion")
    val lookEntrances = booleanPreferencesKey("look_entrances")
    val lookAuto = booleanPreferencesKey("look_auto")
    val playerSeekbar = stringPreferencesKey("player_seekbar")
    val playerTimeLeft = booleanPreferencesKey("player_time_left")
    /** "Show where you're seeking", a switch until 0.13.0 (it's always on now). Only removed, never read. */
    val retiredSeekPreview = booleanPreferencesKey("player_seek_preview")
    val playerButtons = stringPreferencesKey("player_buttons")
    val playerBackground = stringPreferencesKey("player_background")
    val playerLayout = stringPreferencesKey("player_layout")
    val miniArtwork = stringPreferencesKey("mini_artwork")
    val miniSeekbar = stringPreferencesKey("mini_seekbar")
    val notificationButtons = stringPreferencesKey("notification_buttons")
    val pageYoutube = booleanPreferencesKey("page_youtube")
    val youtubeNoticeSeen = booleanPreferencesKey("youtube_notice_seen")
    val welcomeSeen = booleanPreferencesKey("welcome_seen")
    val youtubeQuality = stringPreferencesKey("youtube_quality")
    val youtubeCountPlays = booleanPreferencesKey("youtube_count_plays")
    val youtubeHistory = booleanPreferencesKey("youtube_history")
    val historySources = stringPreferencesKey("history_sources")
    val trackRowSize = stringPreferencesKey("track_row_size")
    val trackRowArtwork = booleanPreferencesKey("track_row_artwork")
    val trackRowHeart = booleanPreferencesKey("track_row_heart")
    val trackRowExtra = stringPreferencesKey("track_row_extra")
    val roundness = stringPreferencesKey("roundness")

    /** Each [Settings] property's key, so backups can leave out what the registry marks [SettingEntry.inBackup] false. */
    val byProperty: Map<String, Preferences.Key<*>> = mapOf(
        "themeMode" to themeMode, "pureBlack" to pureBlack, "colorSource" to colorSource, "preset" to preset, "artShape" to artShape,
        "skipSilence" to skipSilence, "resumeOnHeadphones" to resumeOnHeadphones, "pauseWhenMuted" to pauseWhenMuted, "minTrackSeconds" to minTrackSeconds,
        "listenPercent" to listenPercent, "eqEnabled" to eqEnabled, "eqPreset" to eqPreset, "eqBands" to eqBands,
        "loudnessDb" to loudness, "speed" to speed, "pitchSemitones" to pitch, "swipeRight" to swipeRight, "swipeLeft" to swipeLeft, "playlistSwipe" to playlistSwipe,
        "speedDialPins" to speedDialPins, "excludedFolders" to excludedFolders, "hapticStrength" to hapticStrength,
        "artistSeparators" to artistSeparators, "artistExceptions" to artistExceptions, "genreSeparators" to genreSeparators,
        "genreExceptions" to genreExceptions, "lyricsOnline" to lyricsOnline, "lyricsSize" to lyricsSize, "lyricsBackground" to lyricsBackground, "lyricsRomanise" to lyricsRomanise, "lyricsDynamic" to lyricsDynamic, "vibesInFiles" to vibesInFiles,
        "fadePlayPause" to fadePlayPause, "fadeBetweenSeconds" to fadeBetweenSeconds, "crossfade" to crossfade,
        "preciseEq" to preciseEq, "replayGain" to replayGain, "replayGainPreampDb" to replayGainPreampDb,
        "replayGainFallbackDb" to replayGainFallbackDb, "preventClipping" to preventClipping, "embeddedLyrics" to embeddedLyrics,
        "lastFadeSeconds" to lastFadeSeconds, "lastBackupAt" to lastBackupAt,
        "lookVelvet" to lookVelvet, "lookMotion" to lookMotion, "lookWarp" to lookWarp, "lookWave" to lookWave,
        "lookBars" to lookBars, "lookArtworkMotion" to lookArtworkMotion, "lookEntrances" to lookEntrances, "lookAuto" to lookAuto,
        "playerSeekbar" to playerSeekbar, "playerTimeLeft" to playerTimeLeft,
        "playerButtons" to playerButtons, "playerBackground" to playerBackground,
        "playerLayout" to playerLayout, "miniArtwork" to miniArtwork, "miniSeekbar" to miniSeekbar, "notificationButtons" to notificationButtons,
        "pageYoutube" to pageYoutube, "youtubeNoticeSeen" to youtubeNoticeSeen, "welcomeSeen" to welcomeSeen, "youtubeQuality" to youtubeQuality,
        "youtubeCountPlays" to youtubeCountPlays, "youtubeHistory" to youtubeHistory, "historySources" to historySources,
        "trackRowSize" to trackRowSize, "trackRowArtwork" to trackRowArtwork, "trackRowHeart" to trackRowHeart,
        "trackRowExtra" to trackRowExtra, "roundness" to roundness,
    )
}


/**
 * [key]'s stored value, or null when it's missing or stored as another type (a damaged backup's), so reading the
 * settings never throws: a setting it can't read falls back to its default.
 */
/**
 * The stored values, taken once for a whole parse: each [Preferences.asMap] copies every value (the queue's paths too),
 * and reading each setting through it copied them some 75 times a parse.
 */
@JvmInline
internal value class Stored(val map: Map<Preferences.Key<*>, Any>)

private inline fun <reified T : Any> Stored.read(key: Preferences.Key<T>): T? = map[key] as? T

/**
 * The range each number setting's control allows. Reading settings keeps them inside it, so a damaged or hand-edited
 * backup can't hand the player a value it refuses (a speed of 0 crash-looped Bobbee on every start).
 */
object SettingRanges {
    val speed = 0.5f..2f
    val pitch = -6f..6f
    val loudness = 0f..12f
    val eqBand = -12f..12f
    val replayGainPreamp = -12f..12f
    val replayGainFallback = -12f..0f
    val listenPercent = 20..90
    val minTrackSeconds = 0..120
    val haptic = 0..100
    /** 0 is off. */
    val fadeBetween = 0..12
    val fadeLength = 1..12

    /** An [IntRange] as a slider's range. */
    val IntRange.floats: ClosedFloatingPointRange<Float> get() = first.toFloat()..last.toFloat()
}

/** A number read back as a setting: kept inside [range], or null (the default) when it isn't a number at all. */
private fun Float?.within(range: ClosedFloatingPointRange<Float>): Float? = this?.takeIf { it.isFinite() }?.coerceIn(range)
private fun Int?.within(range: IntRange): Int? = this?.coerceIn(range)

internal fun parseSettings(prefs: Preferences): Settings = parseSettings(Stored(prefs.asMap()))

private fun parseSettings(p: Stored) = Settings(
    themeMode = p.read(SettingsKeys.themeMode)?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.System,
    pureBlack = p.read(SettingsKeys.pureBlack) ?: true,
    colorSource = p.read(SettingsKeys.colorSource)?.let { runCatching { ColorSource.valueOf(it) }.getOrNull() } ?: ColorSource.Artwork,
    preset = p.read(SettingsKeys.preset)?.let { runCatching { SchemePreset.valueOf(it) }.getOrNull() } ?: SchemePreset.Garnet,
    artShape = p.read(SettingsKeys.artShape)?.let { runCatching { ArtShape.valueOf(it) }.getOrNull() } ?: ArtShape.Cookie,
    skipSilence = p.read(SettingsKeys.skipSilence) ?: false,
    resumeOnHeadphones = p.read(SettingsKeys.resumeOnHeadphones) ?: true,
    pauseWhenMuted = p.read(SettingsKeys.pauseWhenMuted) ?: false,
    minTrackSeconds = p.read(SettingsKeys.minTrackSeconds).within(SettingRanges.minTrackSeconds) ?: 30,
    listenPercent = p.read(SettingsKeys.listenPercent).within(SettingRanges.listenPercent) ?: 50,
    eqEnabled = p.read(SettingsKeys.eqEnabled) ?: false,
    eqPreset = p.read(SettingsKeys.eqPreset) ?: "flat",
    eqBands = p.read(SettingsKeys.eqBands)?.split(',')?.mapNotNull { it.toFloatOrNull().within(SettingRanges.eqBand) }?.takeIf { it.size == 5 } ?: List(5) { 0f },
    loudnessDb = p.read(SettingsKeys.loudness).within(SettingRanges.loudness) ?: 0f,
    speed = p.read(SettingsKeys.speed).within(SettingRanges.speed) ?: 1f,
    pitchSemitones = p.read(SettingsKeys.pitch).within(SettingRanges.pitch) ?: 0f,
    // Before 0.12.6 one switch turned both swipes on or off; off carries over as both doing nothing.
    swipeRight = p.read(SettingsKeys.swipeRight)?.let { v -> SwipeChoice.entries.firstOrNull { it.name == v } }
        ?: if (p.read(SettingsKeys.legacyTrackSwipes) == false) SwipeChoice.Nothing else SwipeChoice.PlayNext,
    swipeLeft = p.read(SettingsKeys.swipeLeft)?.let { v -> SwipeChoice.entries.firstOrNull { it.name == v } }
        ?: if (p.read(SettingsKeys.legacyTrackSwipes) == false) SwipeChoice.Nothing else SwipeChoice.AddToQueue,
    playlistSwipe = p.read(SettingsKeys.playlistSwipe)?.let { v -> PlaylistSwipe.entries.firstOrNull { it.name == v } } ?: PlaylistSwipe.BothRemove,
    speedDialPins = p.read(SettingsKeys.speedDialPins)?.split('\n')?.filter { it.isNotBlank() }.orEmpty(),
    excludedFolders = p.read(SettingsKeys.excludedFolders)?.split('\n')?.filter { it.isNotBlank() }.orEmpty(),
    hapticStrength = p.read(SettingsKeys.hapticStrength).within(SettingRanges.haptic) ?: 60,
    artistSeparators = p.read(SettingsKeys.artistSeparators)?.let(::unlines),
    artistExceptions = p.read(SettingsKeys.artistExceptions)?.let(::unlines),
    genreSeparators = p.read(SettingsKeys.genreSeparators)?.let(::unlines),
    genreExceptions = p.read(SettingsKeys.genreExceptions)?.let(::unlines),
    lyricsOnline = p.read(SettingsKeys.lyricsOnline) ?: false,
    lyricsSize = p.read(SettingsKeys.lyricsSize)?.let { runCatching { LyricsSize.valueOf(it) }.getOrNull() } ?: LyricsSize.Medium,
    lyricsBackground = p.read(SettingsKeys.lyricsBackground)?.let { runCatching { LyricsBackground.valueOf(it) }.getOrNull() } ?: LyricsBackground.Plain,
    lyricsRomanise = p.read(SettingsKeys.lyricsRomanise) ?: false,
    lyricsDynamic = p.read(SettingsKeys.lyricsDynamic) ?: true,
    vibesInFiles = p.read(SettingsKeys.vibesInFiles) ?: false,
    fadePlayPause = p.read(SettingsKeys.fadePlayPause) ?: true,
    fadeBetweenSeconds = p.read(SettingsKeys.fadeBetweenSeconds).within(SettingRanges.fadeBetween) ?: 0,
    crossfade = p.read(SettingsKeys.crossfade) ?: false,
    preciseEq = p.read(SettingsKeys.preciseEq) ?: true,
    replayGain = p.read(SettingsKeys.replayGain)?.let { v -> ReplayGainMode.entries.firstOrNull { it.name == v } } ?: ReplayGainMode.Off,
    replayGainPreampDb = p.read(SettingsKeys.replayGainPreampDb).within(SettingRanges.replayGainPreamp) ?: 0f,
    replayGainFallbackDb = p.read(SettingsKeys.replayGainFallbackDb).within(SettingRanges.replayGainFallback) ?: 0f,
    preventClipping = p.read(SettingsKeys.preventClipping) ?: true,
    embeddedLyrics = p.read(SettingsKeys.embeddedLyrics)?.let { v -> EmbeddedLyricsMode.entries.firstOrNull { it.name == v } } ?: EmbeddedLyricsMode.OnlySynced,
    lastFadeSeconds = p.read(SettingsKeys.lastFadeSeconds).within(SettingRanges.fadeLength) ?: 4,
    lastBackupAt = p.read(SettingsKeys.lastBackupAt)?.coerceAtLeast(0L) ?: 0L,
    lookVelvet = p.read(SettingsKeys.lookVelvet)?.let { v -> VelvetFinish.entries.firstOrNull { it.name == v } } ?: VelvetFinish.Full,
    lookMotion = p.read(SettingsKeys.lookMotion)?.let { v -> MotionStyle.entries.firstOrNull { it.name == v } } ?: MotionStyle.Expressive,
    lookWarp = p.read(SettingsKeys.lookWarp) ?: true,
    lookWave = p.read(SettingsKeys.lookWave) ?: true,
    lookBars = p.read(SettingsKeys.lookBars) ?: true,
    lookArtworkMotion = p.read(SettingsKeys.lookArtworkMotion) ?: true,
    lookEntrances = p.read(SettingsKeys.lookEntrances) ?: true,
    lookAuto = p.read(SettingsKeys.lookAuto) ?: true,
    playerSeekbar = p.read(SettingsKeys.playerSeekbar)?.let { v -> SeekbarStyle.entries.firstOrNull { it.name == v } } ?: SeekbarStyle.Wavy,
    playerTimeLeft = p.read(SettingsKeys.playerTimeLeft) ?: false,
    playerButtons = p.read(SettingsKeys.playerButtons)?.let(PlayerButton::parse) ?: PlayerButton.defaults,
    playerBackground = parsePlayerBackground(p),
    playerLayout = p.read(SettingsKeys.playerLayout)?.let { v -> PlayerLayout.entries.firstOrNull { it.name == v } } ?: PlayerLayout.Immersive,
    miniArtwork = p.read(SettingsKeys.miniArtwork)?.let { v -> MiniArtwork.entries.firstOrNull { it.name == v } } ?: MiniArtwork.Glow,
    miniSeekbar = p.read(SettingsKeys.miniSeekbar)?.let { v -> MiniSeekbar.entries.firstOrNull { it.name == v } } ?: MiniSeekbar.Ring,
    notificationButtons = p.read(SettingsKeys.notificationButtons)?.let { v -> NotificationButtons.entries.firstOrNull { it.name == v } } ?: NotificationButtons.LikeShuffle,
    pageYoutube = p.read(SettingsKeys.pageYoutube) ?: false,
    youtubeNoticeSeen = p.read(SettingsKeys.youtubeNoticeSeen) ?: false,
    welcomeSeen = p.read(SettingsKeys.welcomeSeen) ?: false,
    youtubeQuality = p.read(SettingsKeys.youtubeQuality)?.let { v -> OnlineQuality.entries.firstOrNull { it.name == v } } ?: OnlineQuality.Best,
    youtubeCountPlays = p.read(SettingsKeys.youtubeCountPlays) ?: false,
    youtubeHistory = p.read(SettingsKeys.youtubeHistory) ?: true,
    historySources = p.read(SettingsKeys.historySources)?.let { v -> HistorySources.entries.firstOrNull { it.name == v } } ?: HistorySources.Both,
    trackRowSize = p.read(SettingsKeys.trackRowSize)?.let { v -> TrackRowSize.entries.firstOrNull { it.name == v } } ?: TrackRowSize.Comfortable,
    trackRowArtwork = p.read(SettingsKeys.trackRowArtwork) ?: true,
    trackRowHeart = p.read(SettingsKeys.trackRowHeart) ?: false,
    trackRowExtra = p.read(SettingsKeys.trackRowExtra)?.let { v -> TrackExtraLine.entries.firstOrNull { it.name == v } } ?: TrackExtraLine.None,
    roundness = p.read(SettingsKeys.roundness)?.let { v -> Roundness.entries.firstOrNull { it.name == v } } ?: Roundness.Default,
)

/**
 * The player's background. Before 0.8.0 the default was Velvet, and every save writes every setting, so a stored
 * Velvet from then is almost always the old default rather than a choice. Settings saved before 0.8.0 have no layout
 * yet; for those, Velvet becomes Artwork, the new default that comes with the Immersive player. Once anything is
 * saved in 0.8.0 the layout is stored too, and Velvet chosen from then on stays.
 */
private fun parsePlayerBackground(p: Stored): PlayerBackground {
    val stored = p.read(SettingsKeys.playerBackground)?.let { v -> PlayerBackground.entries.firstOrNull { it.name == v } }
    return when {
        stored == null -> PlayerBackground.Artwork
        stored == PlayerBackground.Velvet && p.read(SettingsKeys.playerLayout) == null -> PlayerBackground.Artwork
        else -> stored
    }
}

/** Writes every setting into [p]. Every [Settings] property needs a line here, or it won't be saved (the round-trip test checks). */
internal fun writeSettings(p: MutablePreferences, s: Settings) {
    p[SettingsKeys.themeMode] = s.themeMode.name
    p[SettingsKeys.pureBlack] = s.pureBlack
    p[SettingsKeys.colorSource] = s.colorSource.name
    p[SettingsKeys.preset] = s.preset.name
    p[SettingsKeys.artShape] = s.artShape.name
    p[SettingsKeys.skipSilence] = s.skipSilence
    p[SettingsKeys.resumeOnHeadphones] = s.resumeOnHeadphones
    p[SettingsKeys.pauseWhenMuted] = s.pauseWhenMuted
    p[SettingsKeys.minTrackSeconds] = s.minTrackSeconds
    p[SettingsKeys.listenPercent] = s.listenPercent
    p[SettingsKeys.eqEnabled] = s.eqEnabled
    p[SettingsKeys.eqPreset] = s.eqPreset
    p[SettingsKeys.eqBands] = s.eqBands.joinToString(",")
    p[SettingsKeys.loudness] = s.loudnessDb
    p[SettingsKeys.speed] = s.speed
    p[SettingsKeys.pitch] = s.pitchSemitones
    p[SettingsKeys.swipeRight] = s.swipeRight.name
    p[SettingsKeys.swipeLeft] = s.swipeLeft.name
    p[SettingsKeys.playlistSwipe] = s.playlistSwipe.name
    // Carried over into the two above: it's not read again once they're written.
    p.remove(SettingsKeys.legacyTrackSwipes)
    p[SettingsKeys.speedDialPins] = s.speedDialPins.joinToString("\n")
    p[SettingsKeys.excludedFolders] = s.excludedFolders.joinToString("\n")
    p[SettingsKeys.hapticStrength] = s.hapticStrength
    s.artistSeparators?.let { p[SettingsKeys.artistSeparators] = it.joinToString("\n") } ?: p.remove(SettingsKeys.artistSeparators)
    s.artistExceptions?.let { p[SettingsKeys.artistExceptions] = it.joinToString("\n") } ?: p.remove(SettingsKeys.artistExceptions)
    s.genreSeparators?.let { p[SettingsKeys.genreSeparators] = it.joinToString("\n") } ?: p.remove(SettingsKeys.genreSeparators)
    s.genreExceptions?.let { p[SettingsKeys.genreExceptions] = it.joinToString("\n") } ?: p.remove(SettingsKeys.genreExceptions)
    p[SettingsKeys.lyricsOnline] = s.lyricsOnline
    p[SettingsKeys.lyricsSize] = s.lyricsSize.name
    p[SettingsKeys.lyricsBackground] = s.lyricsBackground.name
    p[SettingsKeys.lyricsRomanise] = s.lyricsRomanise
    p[SettingsKeys.lyricsDynamic] = s.lyricsDynamic
    p[SettingsKeys.vibesInFiles] = s.vibesInFiles
    p[SettingsKeys.fadePlayPause] = s.fadePlayPause
    p[SettingsKeys.fadeBetweenSeconds] = s.fadeBetweenSeconds
    p[SettingsKeys.crossfade] = s.crossfade
    p[SettingsKeys.preciseEq] = s.preciseEq
    p[SettingsKeys.replayGain] = s.replayGain.name
    p[SettingsKeys.replayGainPreampDb] = s.replayGainPreampDb
    p[SettingsKeys.replayGainFallbackDb] = s.replayGainFallbackDb
    p[SettingsKeys.preventClipping] = s.preventClipping
    p[SettingsKeys.embeddedLyrics] = s.embeddedLyrics.name
    p[SettingsKeys.lastFadeSeconds] = s.lastFadeSeconds
    if (s.lastBackupAt > 0) p[SettingsKeys.lastBackupAt] = s.lastBackupAt else p.remove(SettingsKeys.lastBackupAt)
    p[SettingsKeys.lookVelvet] = s.lookVelvet.name
    p[SettingsKeys.lookMotion] = s.lookMotion.name
    p[SettingsKeys.lookWarp] = s.lookWarp
    p[SettingsKeys.lookWave] = s.lookWave
    p[SettingsKeys.lookBars] = s.lookBars
    p[SettingsKeys.lookArtworkMotion] = s.lookArtworkMotion
    p[SettingsKeys.lookEntrances] = s.lookEntrances
    p[SettingsKeys.lookAuto] = s.lookAuto
    p[SettingsKeys.playerSeekbar] = s.playerSeekbar.name
    p[SettingsKeys.playerTimeLeft] = s.playerTimeLeft
    p.remove(SettingsKeys.retiredSeekPreview)
    p[SettingsKeys.playerButtons] = PlayerButton.format(s.playerButtons)
    p[SettingsKeys.playerBackground] = s.playerBackground.name
    p[SettingsKeys.playerLayout] = s.playerLayout.name
    p[SettingsKeys.miniArtwork] = s.miniArtwork.name
    p[SettingsKeys.miniSeekbar] = s.miniSeekbar.name
    p[SettingsKeys.notificationButtons] = s.notificationButtons.name
    p[SettingsKeys.pageYoutube] = s.pageYoutube
    p[SettingsKeys.youtubeNoticeSeen] = s.youtubeNoticeSeen
    p[SettingsKeys.welcomeSeen] = s.welcomeSeen
    p[SettingsKeys.youtubeQuality] = s.youtubeQuality.name
    p[SettingsKeys.youtubeCountPlays] = s.youtubeCountPlays
    p[SettingsKeys.youtubeHistory] = s.youtubeHistory
    p[SettingsKeys.historySources] = s.historySources.name
    p[SettingsKeys.trackRowSize] = s.trackRowSize.name
    p[SettingsKeys.trackRowArtwork] = s.trackRowArtwork
    p[SettingsKeys.trackRowHeart] = s.trackRowHeart
    p[SettingsKeys.trackRowExtra] = s.trackRowExtra.name
    p[SettingsKeys.roundness] = s.roundness.name
}

/** DataStore key names never written to or read from a backup: the saved queue, and what [SettingsRegistry.notInBackup] lists. */
private fun keptOutOfBackups(name: String): Boolean =
    name.startsWith("queue_") || name in SettingsRegistry.notInBackup.mapNotNull { SettingsKeys.byProperty[it]?.name }

/** Every setting except those [keptOutOfBackups], as typed values. */
internal fun settingsToJson(p: Preferences): org.json.JSONObject {
    val out = org.json.JSONObject()
    p.asMap().forEach { (key, value) ->
        if (keptOutOfBackups(key.name)) return@forEach
        val type = when (value) {
            is Boolean -> "b"
            is Int -> "i"
            is Long -> "l"
            is Float -> "f"
            is String -> "s"
            else -> return@forEach
        }
        out.put(key.name, org.json.JSONObject().put("t", type).put("v", value))
    }
    return out
}

/**
 * What type each setting's key is stored as, by key name: every setting written out, with the ones that are only stored
 * when set (the name separators and exceptions, the last backup's time) given a value, so none is missing.
 */
internal val settingTypes: Map<String, kotlin.reflect.KClass<*>> by lazy {
    val all = Settings(
        artistSeparators = emptyList(), artistExceptions = emptyList(), genreSeparators = emptyList(), genreExceptions = emptyList(),
        lastBackupAt = 1L,
    )
    androidx.datastore.preferences.core.mutablePreferencesOf().also { writeSettings(it, all) }
        .asMap().entries.associate { it.key.name to it.value::class }
}

/**
 * Puts a backup's settings into [p]. The saved queue is left alone, and so are settings that write to song files
 * (saving vibes into files is only ever turned on by hand on each phone) and the last backup's time. Each entry goes in
 * on its own: one that can't be read, or whose type doesn't match the setting it names (which would break reading the
 * settings afterwards), is skipped and counted. Returns how many were skipped.
 */
internal fun settingsFromJson(p: MutablePreferences, json: org.json.JSONObject): Int {
    val types = settingTypes
    var skipped = 0
    for (name in json.keys()) {
        if (keptOutOfBackups(name)) continue
        try {
            val e = json.getJSONObject(name)
            val v: Any = when (e.getString("t")) {
                "b" -> e.getBoolean("v")
                "i" -> e.getInt("v")
                "l" -> e.getLong("v")
                // org.json reads "NaN" and "Infinity" as numbers; no setting can be one.
                "f" -> e.getDouble("v").toFloat().also { if (!it.isFinite()) throw org.json.JSONException("$name isn't a number") }
                "s" -> e.getString("v")
                else -> throw org.json.JSONException("Unknown type for $name")
            }
            types[name]?.let { want -> if (want != v::class) throw org.json.JSONException("$name isn't a ${want.simpleName}") }
            when (v) {
                is Boolean -> p[booleanPreferencesKey(name)] = v
                is Int -> p[intPreferencesKey(name)] = v
                is Long -> p[longPreferencesKey(name)] = v
                is Float -> p[floatPreferencesKey(name)] = v
                is String -> p[stringPreferencesKey(name)] = v
            }
        } catch (_: org.json.JSONException) {
            skipped++
        }
    }
    // A backup from before 0.12.6 has the one swipe switch: it decides both swipes, as it would have on that phone.
    val legacy = SettingsKeys.legacyTrackSwipes.name
    if (json.has(legacy) && !json.has(SettingsKeys.swipeRight.name) && !json.has(SettingsKeys.swipeLeft.name)) {
        val on = runCatching { json.getJSONObject(legacy).getBoolean("v") }.getOrNull()
        if (on != null) {
            p[SettingsKeys.swipeRight] = (if (on) SwipeChoice.PlayNext else SwipeChoice.Nothing).name
            p[SettingsKeys.swipeLeft] = (if (on) SwipeChoice.AddToQueue else SwipeChoice.Nothing).name
        }
    }
    p.remove(SettingsKeys.legacyTrackSwipes)
    // A backup from before 0.13.0 may have the seek preview switch, which is gone.
    p.remove(SettingsKeys.retiredSeekPreview)
    return skipped
}


class SettingsRepository(private val context: Context, private val scope: CoroutineScope) {
    /**
     * The settings, parsed off the main thread: the store is written every 15 s while playing (the queue's place is kept
     * in it), and each write is parsed again.
     */
    private val parsed = kotlinx.coroutines.flow.MutableStateFlow(Settings()) // Bobbee+: filled by hand, for loaded()
    val settings: StateFlow<Settings> = parsed

    /** Set once [settings] holds what's saved rather than the stand-in it starts with (see [loaded]). */
    private val read = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        // Collected from the start, as stateIn(Eagerly) did; the first read is marked once it's in [settings].
        scope.launch {
            try {
                context.dataStore.data
                    .map(::parseSettings)
                    .flowOn(kotlinx.coroutines.Dispatchers.Default)
                    .collect {
                        parsed.value = it
                        read.complete(Unit)
                    }
            } finally {
                // A store that fails is still reported as it was; [loaded] just stops waiting (with the defaults).
                read.complete(Unit)
            }
        }
    }

    /** The settings once they've been read from the store (before that, [settings] holds the defaults). */
    suspend fun loaded(): Settings { // Bobbee+
        read.await()
        return settings.value
    }

    suspend fun current(): Settings = parseSettings(context.dataStore.data.first())

    /** Every setting, for a backup (see [settingsToJson]). */
    suspend fun exportJson(): org.json.JSONObject = settingsToJson(context.dataStore.data.first())

    /** Puts settings from a backup back (see [settingsFromJson]); returns how many couldn't be read. */
    suspend fun importJson(json: org.json.JSONObject): Int {
        var skipped = 0
        context.dataStore.edit { p -> skipped = settingsFromJson(p, json) }
        return skipped
    }

    /** Notes that a backup was just saved, for "Last backed up" on the Backup page. */
    fun markBackedUp() = update { it.copy(lastBackupAt = System.currentTimeMillis()) }

    fun update(block: (Settings) -> Settings) {
        scope.launch {
            context.dataStore.edit { p ->
                writeSettings(p, block(parseSettings(p)))
            }
        }
    }

    suspend fun savePlayback(state: SavedPlayback) {
        context.dataStore.edit { p ->
            p[SettingsKeys.queuePaths] = state.paths.joinToString("\n")
            p[SettingsKeys.queueIndex] = state.index
            p[SettingsKeys.queuePos] = state.positionMs
            p[SettingsKeys.queueInserted] = state.inserted.joinToString(",")
        }
    }

    suspend fun loadPlayback(): SavedPlayback? {
        val p = context.dataStore.data.first()
        val paths = p[SettingsKeys.queuePaths]?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        if (paths.isEmpty()) return null
        return SavedPlayback(
            paths = paths,
            index = p[SettingsKeys.queueIndex] ?: 0,
            positionMs = p[SettingsKeys.queuePos] ?: 0L,
            inserted = p[SettingsKeys.queueInserted]?.split(',')?.mapNotNull { it.toIntOrNull() }?.toSet().orEmpty(),
        )
    }
}

/** One value per line; separators keep their spaces (" x "), so only empty lines are dropped. */
private fun unlines(s: String): List<String> = s.split('\n').filter { it.isNotEmpty() }
