package app.bobbee.music.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/** A forgotten line in writeSettings or parseSettings fails silently in the app (the value shows but isn't saved); here it fails loudly. */
class SettingsPersistenceTest {
    private val fields = Settings::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
        .onEach { it.isAccessible = true }

    /** Every property different from its default, so a property missing from write or parse can't hide behind its default. */
    private val sample = Settings(
        themeMode = ThemeMode.Dark,
        pureBlack = false,
        colorSource = ColorSource.Preset,
        preset = SchemePreset.Emerald,
        artShape = ArtShape.Clover,
        skipSilence = true,
        resumeOnHeadphones = false,
        minTrackSeconds = 45,
        listenPercent = 70,
        eqEnabled = true,
        eqPreset = "bass",
        eqBands = listOf(6f, 4f, 0f, -1f, 1f),
        loudnessDb = 3f,
        speed = 1.25f,
        pitchSemitones = -2f,
        swipeRight = SwipeChoice.Like,
        swipeLeft = SwipeChoice.AddToPlaylist,
        playlistSwipe = PlaylistSwipe.LeftRemoves,
        speedDialPins = listOf("album:1", "artist:Mara Quill"),
        fadePlayPause = false,
        fadeBetweenSeconds = 6,
        crossfade = true,
        preciseEq = false,
        replayGain = ReplayGainMode.Album,
        replayGainPreampDb = 2f,
        replayGainFallbackDb = -6f,
        preventClipping = false,
        lyricsOnline = true,
        embeddedLyrics = EmbeddedLyricsMode.Always,
        hapticStrength = 20,
        artistSeparators = listOf(",", " x "),
        artistExceptions = listOf("Simon & Garfunkel"),
        genreSeparators = listOf("/"),
        genreExceptions = listOf("Drum & Bass"),
        excludedFolders = listOf("/storage/emulated/0/Recordings"),
        vibesInFiles = true,
        lastFadeSeconds = 7,
        lastBackupAt = 1_700_000_000_000L,
        lookVelvet = VelvetFinish.Sheen,
        lookMotion = MotionStyle.Standard,
        lookWarp = false,
        lookWave = false,
        lookBars = false,
        lookArtworkMotion = false,
        lookEntrances = false,
        lookAuto = false,
        playerSeekbar = SeekbarStyle.Thick,
        playerTimeLeft = true,
        playerButtons = listOf(PlayerButton.Shuffle, PlayerButton.Sound),
        playerBackground = PlayerBackground.Gradient,
        playerLayout = PlayerLayout.FullBleed,
        miniArtwork = MiniArtwork.Spinning,
        miniSeekbar = MiniSeekbar.Wave,
        notificationButtons = NotificationButtons.ShuffleRepeat,
        pauseWhenMuted = true,
        pageYoutube = true,
        youtubeNoticeSeen = true,
        welcomeSeen = true,
        lyricsSize = LyricsSize.Huge,
        lyricsBackground = LyricsBackground.Artwork,
        lyricsRomanise = true,
        lyricsDynamic = false,
        youtubeQuality = OnlineQuality.DataSaver,
        youtubeCountPlays = true,
        youtubeHistory = false,
        historySources = HistorySources.YouTube,
        trackRowSize = TrackRowSize.Compact,
        trackRowArtwork = false,
        trackRowHeart = true,
        trackRowExtra = TrackExtraLine.Folder,
        roundness = Roundness.Rounder,
    )

    @Test fun sampleChangesEveryProperty() {
        val defaults = Settings()
        val same = fields.filter { it.get(sample) == it.get(defaults) }.map { it.name }
        assertEquals("Give these a non-default value in the sample", emptyList<String>(), same)
    }

    @Test fun everySettingSurvivesWriteAndRead() {
        val p = mutablePreferencesOf()
        writeSettings(p, sample)
        val back = parseSettings(p)
        for (f in fields) assertEquals("${f.name} didn't survive write and read", f.get(sample), f.get(back))
        assertEquals(sample, back)
    }

    /** Hiding every button is a real choice, not the same as never having chosen. */
    @Test fun noButtonsSurvivesWriteAndRead() {
        val p = mutablePreferencesOf()
        writeSettings(p, Settings(playerButtons = emptyList()))
        assertEquals(emptyList<PlayerButton>(), parseSettings(p).playerButtons)
        assertEquals(listOf(PlayerButton.Sound, PlayerButton.Lyrics), PlayerButton.parse("Sound,Nonsense,Lyrics,Sound"))
    }

    /** Older versions saved Queue in the row; it's dropped when read, since the queue opens from the Up next pill. */
    @Test fun queueIsDroppedFromSavedButtons() {
        assertEquals(listOf(PlayerButton.Lyrics, PlayerButton.Shuffle), PlayerButton.parse("Lyrics,Queue,Shuffle"))
        assertFalse(PlayerButton.Queue in PlayerButton.choices)
    }

    /** Before 0.13.0 the row could have a heart; it's dropped when read, since the heart by the title is the only one. */
    @Test fun likeIsDroppedFromSavedButtons() {
        assertEquals(listOf(PlayerButton.Lyrics, PlayerButton.Shuffle), PlayerButton.parse("Lyrics,Like,Shuffle"))
        assertEquals(emptyList<PlayerButton>(), PlayerButton.parse("Like"))
        assertFalse(PlayerButton.entries.any { it.name == "Like" })
        // As stored on a phone that had it in the row.
        val p = mutablePreferencesOf()
        writeSettings(p, Settings())
        p[SettingsKeys.playerButtons] = "Like,Sound,Lyrics"
        assertEquals(listOf(PlayerButton.Sound, PlayerButton.Lyrics), parseSettings(p).playerButtons)
    }

    /** "Show where you're seeking" is always on since 0.13.0: the old switch, either way, reads without trouble and goes. */
    @Test fun theOldSeekPreviewSwitchIsIgnoredAndRemoved() {
        for (on in listOf(false, true)) {
            val stored = mutablePreferencesOf().also { it[booleanPreferencesKey("player_seek_preview")] = on }
            assertEquals(Settings(), parseSettings(stored))
            writeSettings(stored, parseSettings(stored))
            assertNull(stored[booleanPreferencesKey("player_seek_preview")])

            val here = mutablePreferencesOf()
            val old = JSONObject()
                .put("player_seek_preview", JSONObject().put("t", "b").put("v", on))
                .put("player_buttons", JSONObject().put("t", "s").put("v", "Like,Shuffle"))
            assertEquals(0, settingsFromJson(here, old))
            assertNull(here[booleanPreferencesKey("player_seek_preview")])
            assertEquals(listOf(PlayerButton.Shuffle), parseSettings(here).playerButtons)
            assertFalse("player_seek_preview" in settingsToJson(here).keys().asSequence().toList())
        }
    }

    /** Velvet saved before 0.8.0 was the old default, so it moves to Artwork; chosen afterwards, it stays. */
    @Test fun velvetFromBeforeTheRedesignBecomesArtwork() {
        val old = mutablePreferencesOf()
        old[SettingsKeys.playerBackground] = "Velvet"
        assertEquals(PlayerBackground.Artwork, parseSettings(old).playerBackground)
        old[SettingsKeys.playerBackground] = "Gradient"
        assertEquals(PlayerBackground.Gradient, parseSettings(old).playerBackground)

        val now = mutablePreferencesOf()
        writeSettings(now, Settings(playerBackground = PlayerBackground.Velvet))
        assertEquals(PlayerBackground.Velvet, parseSettings(now).playerBackground)
    }

    @Test fun nothingWrittenReadsAsDefaults() {
        assertEquals(Settings(), parseSettings(mutablePreferencesOf()))
    }

    @Test fun everyPropertyHasAKey() {
        assertEquals(fields.map { it.name }.toSet(), SettingsKeys.byProperty.keys)
    }

    @Test fun backupsLeaveOutFileWritingSettingsAndTheBackupTime() {
        val p = mutablePreferencesOf()
        writeSettings(p, sample)
        val json = settingsToJson(p)
        assertTrue(json.has("theme_mode"))
        assertFalse("saving vibes into files isn't backed up", json.has("vibes_in_files"))
        assertFalse("the last backup's time isn't backed up", json.has("last_backup_at"))

        // An older backup that does carry them doesn't switch them on.
        val old = JSONObject()
            .put("vibes_in_files", JSONObject().put("t", "b").put("v", true))
            .put("last_backup_at", JSONObject().put("t", "l").put("v", 5L))
            .put("queue_index", JSONObject().put("t", "i").put("v", 3))
            .put("skip_silence", JSONObject().put("t", "b").put("v", true))
        val into = mutablePreferencesOf()
        settingsFromJson(into, old)
        assertNull(into[booleanPreferencesKey("vibes_in_files")])
        assertNull(into[longPreferencesKey("last_backup_at")])
        assertEquals(true, into[booleanPreferencesKey("skip_silence")])
        assertNotEquals(sample.skipSilence, Settings().skipSilence)
    }

    @Test fun aBackupRestoresEverythingElse() {
        val p = mutablePreferencesOf()
        writeSettings(p, sample)
        val restored = mutablePreferencesOf()
        settingsFromJson(restored, settingsToJson(p))
        val back = parseSettings(restored)
        // Left out: settings that write to song files, the last backup's time, and how History is being viewed.
        assertEquals(sample.copy(vibesInFiles = false, lastBackupAt = 0L, historySources = HistorySources.Both), back)
    }

    /** A bad entry in a backup's settings is skipped on its own; the rest still come in. */
    @Test fun aBadSettingIsSkippedAndCounted() {
        val json = settingsToJson(mutablePreferencesOf().also { writeSettings(it, sample) })
        json.put("theme_mode", org.json.JSONObject().put("t", "i").put("v", 3)) // the wrong type for its setting
        json.put("pure_black", org.json.JSONObject().put("t", "b")) // no value
        json.put("not_an_object", 5)
        val p = mutablePreferencesOf()
        assertEquals(3, settingsFromJson(p, json))
        val back = parseSettings(p)
        assertEquals(sample.playerLayout, back.playerLayout)
        assertEquals(Settings().themeMode, back.themeMode)
    }

    private val floatRanges = mapOf(
        "speed" to SettingRanges.speed,
        "pitch_semitones" to SettingRanges.pitch,
        "loudness_db" to SettingRanges.loudness,
        "replay_gain_preamp_db" to SettingRanges.replayGainPreamp,
        "replay_gain_fallback_db" to SettingRanges.replayGainFallback,
    )
    private val intRanges = mapOf(
        "listen_percent" to SettingRanges.listenPercent,
        "min_track_seconds" to SettingRanges.minTrackSeconds,
        "haptic_strength" to SettingRanges.haptic,
        "fade_between_seconds" to SettingRanges.fadeBetween,
        "fade_last_seconds" to SettingRanges.fadeLength,
    )

    /** The number settings by key, as read back. */
    private fun numbers(s: Settings): Map<String, Number> = mapOf(
        "speed" to s.speed, "pitch_semitones" to s.pitchSemitones, "loudness_db" to s.loudnessDb,
        "replay_gain_preamp_db" to s.replayGainPreampDb, "replay_gain_fallback_db" to s.replayGainFallbackDb,
        "listen_percent" to s.listenPercent, "min_track_seconds" to s.minTrackSeconds, "haptic_strength" to s.hapticStrength,
        "fade_between_seconds" to s.fadeBetweenSeconds, "fade_last_seconds" to s.lastFadeSeconds,
    )

    @Test fun everyNumberSettingHasARange() {
        val numberKeys = settingTypes.filterValues { it == Float::class || it == Int::class }.keys
        assertEquals(numberKeys, floatRanges.keys + intRanges.keys)
    }

    /** A backup with a number below or above what its control allows (a speed of 0 crash-looped Bobbee) reads back at the nearest end. */
    @Test fun numbersOutOfRangeFromABackupReadBackInsideIt() {
        for (low in listOf(true, false)) {
            val json = JSONObject()
            floatRanges.forEach { (k, r) -> json.put(k, JSONObject().put("t", "f").put("v", if (low) r.start - 100.0 else r.endInclusive + 100.0)) }
            intRanges.forEach { (k, r) -> json.put(k, JSONObject().put("t", "i").put("v", if (low) r.first - 100 else r.last + 100)) }
            json.put("eq_bands", JSONObject().put("t", "s").put("v", if (low) "-40,0,0,0,0" else "0,0,0,0,40"))
            val p = mutablePreferencesOf()
            assertEquals(0, settingsFromJson(p, json))
            val s = parseSettings(p)
            val want = floatRanges.mapValues { (_, r) -> if (low) r.start else r.endInclusive } +
                intRanges.mapValues { (_, r) -> if (low) r.first else r.last }
            assertEquals(want, numbers(s))
            assertEquals(if (low) listOf(-12f, 0f, 0f, 0f, 0f) else listOf(0f, 0f, 0f, 0f, 12f), s.eqBands)
        }
    }

    /** "NaN" and "Infinity" read as numbers in JSON; no setting can be one, so they're skipped and counted. */
    @Test fun numbersThatArentNumbersAreSkipped() {
        val json = JSONObject()
        floatRanges.keys.forEachIndexed { i, k -> json.put(k, JSONObject().put("t", "f").put("v", if (i % 2 == 0) "NaN" else "-Infinity")) }
        json.put("eq_bands", JSONObject().put("t", "s").put("v", "0,NaN,0,0,0"))
        val p = mutablePreferencesOf()
        assertEquals(floatRanges.size, settingsFromJson(p, json))
        val s = parseSettings(p)
        assertEquals(numbers(Settings()), numbers(s))
        assertEquals(Settings().eqBands, s.eqBands)
    }

    /** A store already holding a value out of range, or not a number, reads as something the player takes. */
    @Test fun aStoreWithBadNumbersStillReads() {
        val p = mutablePreferencesOf()
        p[androidx.datastore.preferences.core.floatPreferencesKey("speed")] = 0f
        p[androidx.datastore.preferences.core.floatPreferencesKey("pitch_semitones")] = Float.NaN
        p[androidx.datastore.preferences.core.intPreferencesKey("listen_percent")] = 0
        val s = parseSettings(p)
        assertEquals(0.5f, s.speed)
        assertEquals(0f, s.pitchSemitones)
        assertEquals(20, s.listenPercent)
        // What the player is handed for them: PlaybackParameters wants a speed and pitch above 0.
        assertTrue(s.speed > 0f && Math.pow(2.0, s.pitchSemitones / 12.0) > 0.0)
    }

    /** Before 0.12.6 one switch turned both swipes off; a phone that had it off keeps them off. */
    @Test fun theOldSwipeSwitchCarriesOver() {
        val legacy = androidx.datastore.preferences.core.booleanPreferencesKey("track_swipes")
        val off = mutablePreferencesOf().also { it[legacy] = false }
        assertEquals(SwipeChoice.Nothing to SwipeChoice.Nothing, parseSettings(off).let { it.swipeRight to it.swipeLeft })
        val on = mutablePreferencesOf().also { it[legacy] = true }
        assertEquals(SwipeChoice.PlayNext to SwipeChoice.AddToQueue, parseSettings(on).let { it.swipeRight to it.swipeLeft })
        // Once the settings are saved, the new keys say it and the old one goes.
        writeSettings(off, parseSettings(off))
        assertNull(off[legacy])
        assertEquals(SwipeChoice.Nothing, parseSettings(off).swipeRight)
        // Chosen afterwards, the new keys win over an old switch still stored.
        val both = mutablePreferencesOf().also { it[legacy] = false; it[SettingsKeys.swipeRight] = SwipeChoice.Like.name }
        assertEquals(SwipeChoice.Like to SwipeChoice.Nothing, parseSettings(both).let { it.swipeRight to it.swipeLeft })
    }

    /** A backup from before 0.12.6, with the swipe switch off, turns the swipes off on a phone that has them on. */
    @Test fun anOldBackupsSwipeSwitchIsRestored() {
        for (on in listOf(false, true)) {
            val here = mutablePreferencesOf().also { writeSettings(it, Settings(swipeRight = SwipeChoice.Like, swipeLeft = SwipeChoice.Like)) }
            val old = JSONObject().put("track_swipes", JSONObject().put("t", "b").put("v", on)).put("pure_black", JSONObject().put("t", "b").put("v", false))
            assertEquals(0, settingsFromJson(here, old))
            val s = parseSettings(here)
            val want = if (on) SwipeChoice.PlayNext to SwipeChoice.AddToQueue else SwipeChoice.Nothing to SwipeChoice.Nothing
            assertEquals(want, s.swipeRight to s.swipeLeft)
            assertNull("the old switch isn't kept", here[androidx.datastore.preferences.core.booleanPreferencesKey("track_swipes")])
        }
        // A newer backup says each swipe itself; an old switch alongside it (it shouldn't have one) doesn't override them.
        val here = mutablePreferencesOf()
        val newer = JSONObject()
            .put("swipe_right", JSONObject().put("t", "s").put("v", SwipeChoice.Like.name))
            .put("track_swipes", JSONObject().put("t", "b").put("v", false))
        settingsFromJson(here, newer)
        assertEquals(SwipeChoice.Like, parseSettings(here).swipeRight)
    }

    /** Every setting's key has a known type, including those only stored when set. */
    @Test fun everyKeyHasAType() {
        val missing = SettingsKeys.byProperty.values.map { it.name }.filter { it !in settingTypes }
        assertEquals(emptyList<String>(), missing)
    }

    /** The four settings that are null by default can't be restored as the wrong type either. */
    @Test fun wrongTypesForTheNameSettingsAreSkipped() {
        val json = JSONObject()
        listOf("artist_separators", "artist_exceptions", "genre_separators", "genre_exceptions").forEach { k ->
            json.put(k, JSONObject().put("t", "i").put("v", 3))
        }
        val p = mutablePreferencesOf()
        assertEquals(4, settingsFromJson(p, json))
        assertTrue(p.asMap().isEmpty())
    }

    /** A store that already holds a wrong-typed value reads it as the default instead of crashing. */
    @Test fun aDamagedStoreStillReads() {
        val p = mutablePreferencesOf()
        p[androidx.datastore.preferences.core.intPreferencesKey("artist_separators")] = 3
        p[androidx.datastore.preferences.core.intPreferencesKey("theme_mode")] = 1
        p[androidx.datastore.preferences.core.stringPreferencesKey("pure_black")] = "yes"
        val s = parseSettings(p)
        assertNull(s.artistSeparators)
        assertEquals(Settings().themeMode, s.themeMode)
        assertEquals(Settings().pureBlack, s.pureBlack)
    }
}
