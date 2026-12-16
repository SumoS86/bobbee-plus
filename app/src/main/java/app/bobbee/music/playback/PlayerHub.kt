@file:androidx.annotation.OptIn(markerClass = [UnstableApi::class])

package app.bobbee.music.playback

import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import app.bobbee.music.data.HistoryRepository
import app.bobbee.music.data.Library
import app.bobbee.music.data.ReplayGainMode
import app.bobbee.music.data.SavedPlayback
import app.bobbee.music.data.SettingsRepository
import app.bobbee.music.data.Track
import app.bobbee.music.lyrics.Lyrics
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.pow

data class QueueEntry(val uid: Int, val track: Track, val inserted: Boolean)

data class PlaybackState(
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val shuffled: Boolean = false,
    val durationMs: Long = 0,
) {
    val current: Track? get() = queue.getOrNull(index)?.track
    val currentEntry: QueueEntry? get() = queue.getOrNull(index)
}

/**
 * Just which song is current and whether it's playing: all a list needs to mark the playing row. It changes far less
 * often than [PlaybackState] (which also changes with the queue, duration and repeat mode), so lists reading this
 * aren't recomposed on every player update.
 */
data class NowPlayingMark(val path: String? = null, val isPlaying: Boolean = false, val playWhenReady: Boolean = false)

sealed interface SleepTimer {
    data object Off : SleepTimer
    data class Minutes(val minutes: Int, val endsAt: Long) : SleepTimer
    data class Tracks(val total: Int, val remaining: Int) : SleepTimer
}

data class LyricsState(val path: String? = null, val lyrics: Lyrics? = null, val loading: Boolean = false)

/**
 * Owns the ExoPlayer and everything around it: the queue (with "inserted" tracks), listen counting,
 * sleep timer, audio effects, lyrics loading and saving the queue between launches.
 * The UI talks to this directly; [PlaybackService] wraps the same player in a MediaSession for the
 * notification, lock screen and headset buttons.
 */
class PlayerHub(
    private val context: Context,
    private val scope: CoroutineScope,
    private val library: StateFlow<Library>,
    private val history: HistoryRepository,
    private val settings: SettingsRepository,
    private val lyricsRepo: app.bobbee.music.lyrics.LyricsRepository,
    private val onlineLibrary: app.bobbee.music.online.OnlineLibrary,
    /** Hidden songs and artists: shuffling leaves them out (see [app.bobbee.music.data.HiddenSet]). */
    private val hidden: StateFlow<app.bobbee.music.data.HiddenSet> = MutableStateFlow(app.bobbee.music.data.HiddenSet()),
) {
    // ---- sound: gain and fades inside the audio sink (see SoundGain.kt) ----

    /** The sound settings the audio thread reads; replaced whenever settings change. */
    private data class SoundPrefs(
        val fadePlayPause: Boolean = true,
        val fadeBetweenMs: Int = 0,
        val crossfade: Boolean = false,
        val replayGain: ReplayGainMode = ReplayGainMode.Off,
        val preampDb: Float = 0f,
        val fallbackDb: Float = 0f,
        val preventClipping: Boolean = true,
        /** Room left for EQ boosts: the biggest boost, while the EQ is on. */
        val headroomDb: Float = 0f,
        val repeatMode: Int = Player.REPEAT_MODE_OFF,
    )

    @Volatile private var sound = SoundPrefs()
    private val replayGains = java.util.concurrent.ConcurrentHashMap<Any, ReplayGain>()
    private val gainProcessor = GainAudioProcessor { timeline, uid -> planFor(timeline, uid) }

    /** The main player's audio output (see [positionNow]). Set while the player below is built, so it's declared first. */
    @Volatile private var audioSink: GainAudioSink? = null

    /** When the main player's audio output really starts sounding (see [playbackNow]). */
    private val outputStart = OutputStart()

    /** When something last made the player's reported position start afresh: a seek, a new song, play or pause. */
    private var positionResetAt = 0L

    /** How many seeks the player has made (see [PlaybackNow.seeks]). */
    private var seeks = 0

    private val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
            GainAudioSink(
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(gainProcessor))
                    // The gain works on 16-bit audio, so float output stays off.
                    .setEnableFloatOutput(false)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    // The usual AudioTrack, seen as it's made, to tell when it really starts sounding.
                    .setAudioTrackProvider(outputStart)
                    .build(),
                replayGains,
                outputStart,
            ).also { audioSink = it }
    }

    val player: ExoPlayer = ExoPlayer.Builder(context, renderers)
        // Files as always; songs from the YouTube page are resolved to their stream as they load (see Online).
        .setMediaSourceFactory(app.bobbee.music.online.Online.mediaSourceFactory(context))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()

    private val sessionId = Util.generateAudioSessionId(context).also { player.audioSessionId = it }
    private val fx = AudioFx(sessionId)

    /** Where the main player eases out of a song for a crossfade (its period and the time), or null. */
    @Volatile private var cut: Pair<Any, Long>? = null

    private val crossfader = Crossfader(context, scope, player, sessionId, object : Crossfader.Hooks {
        override fun fadeMs() = if (sound.crossfade) sound.fadeBetweenMs else 0

        override fun eligible(): Boolean {
            val fadeMs = sound.fadeBetweenMs
            if (!sound.crossfade || fadeMs <= 0 || fadingOut || !player.playWhenReady) return false
            if (player.repeatMode == Player.REPEAT_MODE_ONE || !player.hasNextMediaItem()) return false
            // A sleep timer counting songs stops after this one: let it end on its own.
            (_sleep.value as? SleepTimer.Tracks)?.let { if (it.remaining <= 1) return false }
            val here = currentPath()?.let { lookup(it) } ?: return false
            val next = player.getMediaItemAt(player.nextMediaItemIndex).mediaId.let { lookup(parseId(it).second) } ?: return false
            // Albums played in order stay gapless, and short songs would be mostly fade.
            return !sameAlbum(here, next) && here.durationMs > 2L * fadeMs && next.durationMs > 2L * fadeMs
        }

        override fun tailPlan(periodUid: Any, joinAtUs: Long, fadeUs: Long, handoffUs: Long) =
            planFor(player.currentTimeline, periodUid).copy(fadeInUs = 0, fadeOutUs = fadeUs, cutAtUs = C.TIME_UNSET, joinAtUs = joinAtUs, handoffUs = handoffUs)

        override fun cut(periodUid: Any?, cutAtUs: Long) {
            val was = cut
            cut = periodUid?.let { it to cutAtUs }
            if (was != cut) replanCurrent()
        }

        override fun moveOn() {
            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        }
    })
    val effectsAvailable: Boolean get() = fx.available

    /** Whether this phone can use the precise equalizer (see [AudioFx]). */
    val preciseEqAvailable: Boolean get() = fx.preciseAvailable

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    /** See [NowPlayingMark]. */
    val mark: StateFlow<NowPlayingMark> = state
        .map { NowPlayingMark(it.current?.path, it.isPlaying, it.playWhenReady) }
        .stateIn(scope, SharingStarted.Eagerly, NowPlayingMark())

    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()

    private val _sleep = MutableStateFlow<SleepTimer>(SleepTimer.Off)
    val sleep: StateFlow<SleepTimer> = _sleep.asStateFlow()

    private val _lyrics = MutableStateFlow(LyricsState())
    val lyrics: StateFlow<LyricsState> = _lyrics.asStateFlow()

    /** True after the mini player was swiped away; cleared as soon as anything plays again. */
    private val _onlineProblems = kotlinx.coroutines.flow.MutableSharedFlow<app.bobbee.music.online.OnlineProblem>(extraBufferCapacity = 1)

    /** Songs from the YouTube page that couldn't play, and why, for the app to say so. */
    val onlineProblems: kotlinx.coroutines.flow.SharedFlow<app.bobbee.music.online.OnlineProblem> = _onlineProblems

    /** Puts a speed change made while paused into effect, once the change has settled (see the settings collector). */
    private var speedSettle: Job? = null

    /** While a song from the YouTube page waits for the network (see [watchOffline]). */
    private var offlineWait: Job? = null

    /**
     * A song from the YouTube page that lost the network waits where it was for the network to come back, and plays
     * on by itself when it does (see StreamRetry), as long as that's soon. After [OFFLINE_RESUME_MS] of silence without
     * a network it's paused instead, still ready to play with one tap, so sound never starts by itself long after it
     * stopped; and the app says why. Paused by anyone meanwhile, it stays paused.
     */
    private fun watchOffline() {
        val waiting = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING &&
            currentPath()?.let(app.bobbee.music.online.Online::isOnline) == true
        if (!waiting) {
            offlineWait?.cancel()
            offlineWait = null
            return
        }
        if (offlineWait?.isActive == true) return
        offlineWait = scope.launch {
            val since = android.os.SystemClock.uptimeMillis()
            while (isActive) {
                delay(1_000)
                val now = android.os.SystemClock.uptimeMillis()
                // Only for want of a network, this song's own: a slow one that's still loading is waited for.
                val id = currentPath()?.let(app.bobbee.music.online.Online::videoId)
                val offline = id != null && now - app.bobbee.music.online.StreamRetry.offlineAt(id) < OFFLINE_RECENT_MS
                if (now - since >= OFFLINE_RESUME_MS && offline) {
                    pause()
                    _onlineProblems.tryEmit(app.bobbee.music.online.OnlineProblem.Offline)
                    break
                }
            }
        }
    }

    /** Waiting for a network to come back, to load the paused song from the YouTube page again (see [waitForNetwork]). */
    private var networkWait: android.net.ConnectivityManager.NetworkCallback? = null

    /** Whether the playback service (and with it the media session) is running (see [sessionStarted]). */
    private var sessionOpen = false

    /**
     * Loads the paused song from the YouTube page again, still paused, as soon as a network comes back, so one tap then
     * plays it at once (see [loadAgain]). A network that's there already (but failing) doesn't count: only one that
     * comes after. Nor does one that's blocked for Bobbee (by an always-on VPN that blocks connections without it,
     * while it reconnects, by Data Saver, or by a firewall) until it's unblocked: loading on it would fail at once, and
     * so on round. Only while the playback service runs: with the app swiped away, nothing loads in the background.
     */
    private fun waitForNetwork() {
        if (networkWait != null || !sessionOpen) return
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        // None, too, while the network there is blocked for Bobbee.
        val there = cm.activeNetwork
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            // Told after each network comes (from Android 10, before which Bobbee doesn't run), and whenever it's
            // blocked or unblocked for Bobbee since.
            override fun onBlockedStatusChanged(network: android.net.Network, blocked: Boolean) {
                if (blocked || network == there) return
                val self = this
                scope.launch {
                    if (networkWait !== self) return@launch
                    stopWaitingForNetwork()
                    if (currentVideoId() == null) return@launch
                    // A network that has only just come can fail a first try (see StreamRetry.settling).
                    app.bobbee.music.online.StreamRetry.settling()
                    loadAgain(online = true)
                }
            }
        }
        networkWait = callback
        runCatching { cm.registerDefaultNetworkCallback(callback) }.onFailure { networkWait = null }
    }

    private fun stopWaitingForNetwork() {
        val callback = networkWait ?: return
        networkWait = null
        runCatching { context.getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
    }

    /** The playback service started: a song that stopped loading while paused offline is waited for again. */
    fun sessionStarted() {
        sessionOpen = true
        val error = player.playerError
        val stuck = currentVideoId()?.let { gaveUp(it) } == true ||
            (player.playbackState == Player.STATE_IDLE && error != null && isQuietError(error))
        if (stuck) waitForNetwork()
    }

    /** The playback service stopped (the app was swiped away while paused, say): nothing waits for a network any more. */
    fun sessionEnded() {
        sessionOpen = false
        stopWaitingForNetwork()
    }

    private fun currentVideoId(): String? = currentPath()?.let(app.bobbee.music.online.Online::videoId)

    // Songs from the YouTube page whose load in this player gave up while paused, for want of a network, until they're
    // loaded again (see StreamRetry.gaveUp). Only this player's: the crossfade's tail player loads the same songs by the
    // same rules, and its give-ups say nothing about this player's loads. Touched on the main thread only.
    private val givenUp = HashSet<String>()

    // The YouTube song the player was on until the last song change (see keepGiveUps).
    private var outgoingVideoId: String? = null

    /** Whether [videoId]'s load in this player gave up while paused and hasn't been started again since. */
    private fun gaveUp(videoId: String): Boolean = videoId in givenUp

    /** The YouTube songs the player would load ahead after the current one: the next two in play order. */
    private fun upcomingVideoIds(): List<String> {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val ids = ArrayList<String>(2)
        var i = player.currentMediaItemIndex
        repeat(2) {
            i = timeline.getNextWindowIndex(i, player.repeatMode, player.shuffleModeEnabled)
            if (i == C.INDEX_UNSET) return ids
            app.bobbee.music.online.Online.videoId(parseId(player.getMediaItemAt(i).mediaId).second)?.let(ids::add)
        }
        return ids
    }

    /**
     * Whether [error] is only a YouTube song losing its network while paused (see [waitForNetwork]). Nobody is waiting
     * for sound, so the notification, the lock screen and the system controls show the song paused, not failed (see
     * PlaybackService). That includes a load that gave up while paused and only comes out once play is pressed (see
     * [gaveUp]): it's loaded again then (see onPlayerError), with no message.
     */
    fun isQuietError(error: androidx.media3.common.PlaybackException): Boolean {
        if (!app.bobbee.music.online.StreamRetry.isNetwork(error)) return false
        val id = currentVideoId() ?: return false
        return !player.playWhenReady || gaveUp(id)
    }

    /**
     * Starts loading the current song again if it has stopped: idle (stopped, or after an error), or with a load from
     * the YouTube page that gave up while paused (see [gaveUp]). The player keeps such a load's error to
     * itself until what it has loaded runs out, and won't load any more meanwhile; a seek drops it and loads afresh
     * from where the song is (a millisecond on, as a seek to exactly where it is is ignored), but only with a network
     * ([online]): without one, the seek would only throw away what's loaded, so that plays first, and the song is
     * prepared again when it runs out (see onPlayerError). Paused, it stays paused. Every way of playing comes here
     * (see onPlayWhenReadyChanged), as does a network coming back.
     */
    private fun loadAgain(online: Boolean = usableNetwork()): Boolean {
        val id = currentVideoId()
        val given = id != null && gaveUp(id)
        when (reloadFor(player.mediaItemCount, player.playbackState == Player.STATE_IDLE, given, online)) {
            Reload.PREPARE -> player.prepare()
            Reload.SEEK -> player.seekTo(player.currentMediaItemIndex, player.currentPosition + 1)
            Reload.NOTHING -> return false
        }
        id?.let(givenUp::remove)
        // Loading again: playing, it keeps trying by itself; paused, a load that gives up again waits again.
        stopWaitingForNetwork()
        return true
    }

    /**
     * Whether loading the current song again can be expected to work: there's a network Bobbee may use, and if the song
     * failed for want of one, a network has come since (see [networkSince] and [reloadOnline]). A network can be there and
     * carry nothing (a VPN's tunnel reconnecting, Wi-Fi without internet); a seek then would only throw away what's
     * loaded (see loadAgain), so what's loaded plays first, and the song is loaded again when it runs out (see
     * onPlayerError).
     */
    private fun usableNetwork(): Boolean = reloadOnline(
        hasNetwork(),
        currentVideoId()?.let(app.bobbee.music.online.StreamRetry::offlineAt) ?: 0L,
        networkSince,
    )

    // When (uptime) a network last came for Bobbee: a new one, one unblocked for it, or one found to reach the internet
    // (see watchNetworks). Main thread.
    private var networkSince = 0L

    /** Notes when a network comes for Bobbee (see [networkSince]), for as long as the app runs. */
    private fun watchNetworks() {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            private var validated: android.net.Network? = null

            // Told after each network comes (from Android 10), and whenever it's blocked or unblocked for Bobbee since.
            override fun onBlockedStatusChanged(network: android.net.Network, blocked: Boolean) {
                if (!blocked) came()
            }

            override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                val reaches = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (reaches && validated != network) came()
                validated = if (reaches) network else null
            }

            private fun came() {
                val at = android.os.SystemClock.uptimeMillis()
                scope.launch { networkSince = maxOf(networkSince, at) }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
    }

    /** Whether there's a network Bobbee may use (none while it's blocked for Bobbee, either; see [waitForNetwork]). */
    private fun hasNetwork(): Boolean =
        context.getSystemService(android.net.ConnectivityManager::class.java)?.let { it.activeNetwork != null } ?: true

    /** Tries the current song again after an error, from where it stopped. */
    fun retry() {
        app.bobbee.music.online.StreamRetry.wanted = true
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
            // Prepared again from where it stopped, said outright rather than left to the source.
            player.seekTo(player.currentMediaItemIndex, player.currentPosition)
        }
        loadAgain()
        player.play()
    }

    /** Moves on past a song that couldn't play. After an error the player waits, so it's started again too. */
    fun skipProblem() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        markStartedByUser()
        player.prepare()
        player.play()
    }

    private val _miniHidden = MutableStateFlow(false)
    val miniHidden: StateFlow<Boolean> = _miniHidden.asStateFlow()
    private var playingBeforeDismiss = false

    private var nextUid = 1
    private val inserted = QueueMarks()
    private var shuffleOriginal: List<Int>? = null
    private var sleepJob: Job? = null
    private val restoredState = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var restored: Boolean
        get() = restoredState.value
        set(value) { restoredState.value = value }

    // Listen counting for the item that is playing now.
    private var listenedMs = 0L
    private var counted = false
    private var pausedByNoisy = false
    /** Paused because the volume went to 0 ("Pause when muted"), so turning it up carries on. */
    private var pausedByMute = false

    init {
        // A queue put back paused at start doesn't keep trying a lost network either (see StreamRetry).
        app.bobbee.music.online.StreamRetry.wanted = player.playWhenReady
        // A load that gave up while paused: wait for a network to load it again (the player says nothing until what it
        // has runs out, but its load events say so at once). Play pressed just as it gave up: load it again now.
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onLoadError(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean,
            ) {
                val uri = loadEventInfo.dataSpec.uri
                if (!app.bobbee.music.online.StreamRetry.gaveUp(uri.scheme == app.bobbee.music.online.Online.SCHEME, error, wasCanceled)) return
                val id = uri.lastPathSegment ?: return
                givenUp += id
                if (id == currentVideoId()) { if (player.playWhenReady) loadAgain() else waitForNetwork() }
            }
        })
        player.addListener(object : Player.Listener {
            /** The queue's songs or their order changed in the events being told now. */
            private var queueChanged = false

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                // The other reason, SOURCE_UPDATE, is a song's length arriving as it loads: the same songs in the same
                // order, so the queue's list is kept (with a whole library queued, every skip would copy it).
                if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
                queueChanged = true
                // Every edit is saved, also while paused. Not the queue being put back at the start (see restore): songs
                // missing just then, as on a card that isn't there yet, would be gone from the saved queue for good.
                if (restored) persistSoon()
            }

            // Comes after the events it covers, onTimelineChanged among them.
            override fun onEvents(p: Player, events: Player.Events) {
                val rebuild = queueChanged
                queueChanged = false
                syncState(rebuildQueue = rebuild)
                watchOffline()
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                positionResetAt = android.os.SystemClock.uptimeMillis()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // Another song waits for the network from now, not from when the last one began to (see watchOffline).
                offlineWait?.cancel()
                offlineWait = null
                // Give-ups of songs whose loads are gone now are forgotten (see keepGiveUps).
                val current = currentVideoId()
                givenUp.retainAll(keepGiveUps(current, upcomingVideoIds(), outgoingVideoId))
                outgoingVideoId = current
                // On to a song whose load (ahead of time) gave up while paused: load it again before it runs out.
                if (currentVideoId()?.let { gaveUp(it) } == true) loadAgain()
                // A song running on by itself comes with its position freshly worked out; any other change (a skip, a
                // new queue) is masked here before the player's thread has worked anything out.
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    positionResetAt = android.os.SystemClock.uptimeMillis()
                }
                listenedMs = 0
                counted = false
                _position.value = player.currentPosition
                val timer = _sleep.value
                // A crossfade moves on by seeking, but the song still ran out by itself.
                val auto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT || crossfader.movingOn
                if (timer is SleepTimer.Tracks && auto) {
                    val left = timer.remaining - 1
                    if (left <= 0) {
                        player.pause()
                        _sleep.value = SleepTimer.Off
                    } else {
                        _sleep.value = timer.copy(remaining = left)
                    }
                }
                loadLyrics()
                persistSoon()
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (tracks.isEmpty) return
                val path = currentPath()
                currentTracks.value = path to tracks
                // Lyrics were looked for before the file's own tags arrived: look again now they're here.
                if (path != null && path == resolvedWithoutTags) {
                    resolvedWithoutTags = null
                    loadLyrics(force = true)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                app.bobbee.music.online.StreamRetry.wanted = playWhenReady
                if (playWhenReady) {
                    _miniHidden.value = false
                    pausedByMute = false
                    // However it was asked to play (a queue tap, headphones, a widget), a stopped song loads again.
                    loadAgain()
                }
                pausedByNoisy = !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY
                if (!playWhenReady) persistSoon()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // A song from the YouTube page that couldn't play: say why (see OnlineProblem).
                val path = currentPath() ?: return
                if (app.bobbee.music.online.Online.isOnline(path)) {
                    // Paused and without a network, it stopped trying (see StreamRetry): it's loaded again when a
                    // network comes back (or play is pressed), still paused. Nobody is waiting for sound, so no message.
                    // Played meanwhile (or played on into a song whose load gave up ahead of time), it's loaded again
                    // now, and keeps trying as any playing song does.
                    if (isQuietError(error)) {
                        if (player.playWhenReady) loadAgain() else waitForNetwork()
                        return
                    }
                    // Stopped, so the buttons show Play; Retry and Skip start it again.
                    player.pause()
                    _onlineProblems.tryEmit(app.bobbee.music.online.OnlineProblem.of(error))
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                // At the end of the queue the player stops but still "wants" to play, so everything would keep
                // showing it as playing. Pause it, so the app, the notification and the lock screen all show it stopped.
                if (playbackState == Player.STATE_ENDED && player.playWhenReady) player.pause()
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) positionResetAt = android.os.SystemClock.uptimeMillis()
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) seeks++
                _position.value = player.currentPosition
                // A seek is saved straight away (after a short pause, as seeks come in runs while dragging): while paused,
                // nothing else would save it, and the song came back at the old place after a restart.
                if (reason == Player.DISCONTINUITY_REASON_SEEK) persistSoon()
            }
        })

        // Settings that drive the player and the effects.
        scope.launch {
            settings.settings.collect { s ->
                player.skipSilenceEnabled = s.skipSilence
                val params = PlaybackParameters(s.speed, 2.0.pow(s.pitchSemitones / 12.0).toFloat())
                if (params != player.playbackParameters) {
                    player.playbackParameters = params
                    // Paused, the sound already made at the old speed (about half a second) would play first on
                    // resume, and the position jump after it: start again from here, at the new speed. Within what's
                    // loaded, so nothing is fetched again. Once the slider has settled (it changes the speed at every
                    // step of a drag), and a millisecond on, as the player ignores a seek to exactly where it is.
                    speedSettle?.cancel()
                    speedSettle = scope.launch {
                        delay(SPEED_SETTLE_MS)
                        // Not while a crossfade is under way: it would take the seek for a skip and cut the old song off.
                        if (!player.playWhenReady && player.playbackState != Player.STATE_IDLE &&
                            player.playbackState != Player.STATE_ENDED && !crossfader.running
                        ) {
                            player.seekTo(player.currentPosition + 1)
                        }
                    }
                }
                fx.apply(s.eqEnabled, s.eqBands, s.loudnessDb, s.preciseEq)
                app.bobbee.music.online.Online.quality = s.youtubeQuality
                if (app.bobbee.music.online.Online.enabled != s.pageYoutube) {
                    app.bobbee.music.online.Online.enabled = s.pageYoutube
                    // Switched off: songs from the YouTube page leave the queue, so nothing more is fetched for them.
                    if (!s.pageYoutube) {
                        removeOnline()
                        app.bobbee.music.online.OnlineSearch.clear()
                    }
                }
                sound = sound.copy(
                    fadePlayPause = s.fadePlayPause,
                    fadeBetweenMs = s.fadeBetweenSeconds * 1000,
                    crossfade = s.crossfade,
                    replayGain = s.replayGain,
                    preampDb = s.replayGainPreampDb,
                    fallbackDb = s.replayGainFallbackDb,
                    preventClipping = s.preventClipping,
                    headroomDb = if (s.eqEnabled) (s.eqBands.maxOrNull() ?: 0f).coerceAtLeast(0f) else 0f,
                )
                replanCurrent()
            }
        }

        // Restore the last queue once the library is known.
        scope.launch {
            val lib = library.first { !it.isEmpty }
            restore(lib)
        }

        // Tags edited (or read) while songs are queued: the queue, the player and the notification show them as they are.
        scope.launch {
            library.collect { lib -> if (restored) refreshQueuedTags(lib) }
        }

        // Ticker: position for the UI, listen counting and periodic saving while playing.
        scope.launch {
            var sinceSave = 0L
            while (isActive) {
                if (!player.isPlaying) {
                    _position.value = player.currentPosition
                    state.map { it.isPlaying }.distinctUntilChanged().first { it }
                }
                _position.value = positionNow()
                crossfader.check()
                tickListen(250)
                sinceSave += 250
                if (sinceSave >= 15_000) {
                    sinceSave = 0
                    persist()
                }
                delay(250)
            }
        }

        registerHeadphoneResume()
        registerMuteWatch()
        watchFailures()
        watchNetworks()
    }

    // ---------------------------------------------------------------- state

    /** The [QueueMarks.changes] the queue's "inserted" marks were last copied at. */
    private var marksCopied = -1

    /**
     * Brings [state] up to date with the player. The queue's list is made again only when the queue itself changed
     * ([rebuildQueue], at a playlist change) or its marks did; any other event (a skip, a pause) keeps the same list,
     * which with a whole library queued saves copying every song at each one.
     */
    private fun syncState(rebuildQueue: Boolean) {
        val held = _state.value.queue
        val queue = when {
            rebuildQueue || held.size != player.mediaItemCount -> buildQueue()
            inserted.changes != marksCopied -> held.map { it.copy(inserted = it.uid in inserted) }
            else -> held
        }
        marksCopied = inserted.changes
        _state.update {
            it.copy(
                queue = queue,
                index = if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex,
                isPlaying = player.isPlaying,
                playWhenReady = player.playWhenReady && player.playbackState != Player.STATE_ENDED && !fadingOut,
                repeatMode = player.repeatMode.also { r -> if (sound.repeatMode != r) sound = sound.copy(repeatMode = r) },
                shuffled = shuffleOriginal != null,
                durationMs = player.duration.takeIf { d -> d != C.TIME_UNSET && d > 0 } ?: (queue.getOrNull(player.currentMediaItemIndex)?.track?.durationMs ?: 0L),
            )
        }
    }

    /**
     * Puts the library's titles, artists and albums on queued songs whose tags have changed since they were queued. Only
     * the details change (the same file, so playback carries on); a copy merged into another one isn't swapped for it.
     */
    private fun refreshQueuedTags(lib: app.bobbee.music.data.Library) {
        var changed = false
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            val (uid, path) = parseId(item.mediaId)
            val t = lib.byPath[path]?.takeIf { it.path == path } ?: continue
            val m = item.mediaMetadata
            if (m.title?.toString() == t.title && m.artist?.toString() == t.artist && m.albumTitle?.toString() == t.album) continue
            player.replaceMediaItem(i, t.toItem(uid))
            changed = true
        }
        if (changed) syncState(rebuildQueue = true)
    }

    /** The track for [path]: from the library, or a song from the YouTube page (see OnlineCatalog). */
    private fun lookup(path: String): Track? =
        library.value.byPath[path] ?: app.bobbee.music.online.OnlineCatalog[path]?.let { app.bobbee.music.online.Online.track(it) }

    /** Consecutive songs of one album (online songs have no album, so they never are). */
    private fun sameAlbum(a: Track?, b: Track?) = a != null && b != null && a.albumId >= 0 && a.albumId == b.albumId

    private fun buildQueue(): List<QueueEntry> {
        val out = ArrayList<QueueEntry>(player.mediaItemCount)
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            val (uid, path) = parseId(item.mediaId)
            val track = lookup(path) ?: placeholder(item, path)
            out += QueueEntry(uid, track, uid in inserted)
        }
        return out
    }

    private fun placeholder(item: MediaItem, path: String) = Track(
        id = -1, title = item.mediaMetadata.title?.toString() ?: path.substringAfterLast('/'),
        artist = item.mediaMetadata.artist?.toString() ?: "", album = item.mediaMetadata.albumTitle?.toString() ?: "",
        albumId = -1, albumArtist = "", durationMs = 0, trackNumber = 0, discNumber = 1, year = 0, genre = "",
        path = path, folder = path.substringBeforeLast('/'), fileName = path.substringAfterLast('/'), mimeType = "audio/*",
        sizeBytes = 0, bitrateKbps = 0, dateAdded = 0, dateModified = 0,
    )

    private fun currentPath(): String? = player.currentMediaItem?.let { parseId(it.mediaId).second }

    private fun parseId(mediaId: String): Pair<Int, String> {
        val i = mediaId.indexOf(':')
        return if (i <= 0) 0 to mediaId else (mediaId.substring(0, i).toIntOrNull() ?: 0) to mediaId.substring(i + 1)
    }

    private fun Track.toItem(uid: Int): MediaItem {
        val videoId = app.bobbee.music.online.Online.videoId(path)
        if (videoId != null) {
            // A song from the YouTube page: a stable address the player resolves as it loads, and its thumbnail as artwork.
            return MediaItem.Builder()
                .setMediaId("$uid:$path")
                .setUri(app.bobbee.music.online.Online.uriFor(videoId))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtist(artist)
                        .setDurationMs(durationMs.takeIf { it > 0 })
                        .setArtworkUri(
                            app.bobbee.music.online.OnlineCatalog[path]?.thumbUrl
                                ?.let { Uri.parse(app.bobbee.music.online.Online.sized(it, app.bobbee.music.online.Online.PLAYER_PX)) },
                        )
                        .build(),
                )
                .build()
        }
        val art = Uri.Builder().scheme(ART_SCHEME).authority("art")
            .appendQueryParameter("album", albumId.toString())
            .appendQueryParameter("track", uri.toString())
            .appendQueryParameter("path", path)
            .build()
        return MediaItem.Builder()
            .setMediaId("$uid:$path")
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setAlbumArtist(albumArtist)
                    .setArtworkUri(art)
                    .build(),
            )
            .build()
    }

    // ---------------------------------------------------------------- transport

    fun playTracks(tracks: List<Track>, startIndex: Int = 0, shuffle: Boolean = false) {
        @Suppress("NAME_SHADOWING") val tracks = app.bobbee.music.download.Plus.preferLocal(tracks, library.value) // Bobbee+
        if (tracks.isEmpty()) return
        // Shuffling is Bobbee's pick, so hidden songs stay out; played in order, a list plays as it is.
        val list = if (shuffle) hidden.value.filter(tracks).shuffled() else tracks
        val start = if (shuffle) 0 else startIndex.coerceIn(0, list.lastIndex)
        inserted.clear()
        shuffleOriginal = null
        player.setMediaItems(list.map { it.toItem(nextUid++) }, start, 0L)
        markStartedByUser()
        player.prepare()
        player.play()
    }

    /** Queue items for [tracks], for media browsers (Android Auto and the like), which hand them back to be played. */
    fun itemsFor(tracks: List<Track>): List<MediaItem> = tracks.map { it.toItem(nextUid++) }

    /**
     * A new queue from outside the app (a car, a watch, the system's media controls), made by [itemsFor]: like
     * [playTracks], except that playing is left to the caller. The queue that's already there is only moved within,
     * so its "inserted" marks survive a resume.
     */
    fun replaceQueue(items: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        val same = items.size == player.mediaItemCount && items.indices.all { items[it].mediaId == player.getMediaItemAt(it).mediaId }
        if (same) {
            if (startIndex != C.INDEX_UNSET) player.seekTo(startIndex, if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs)
            return
        }
        inserted.clear()
        shuffleOriginal = null
        if (startIndex == C.INDEX_UNSET) player.setMediaItems(items, false) else player.setMediaItems(items, startIndex, startPositionMs)
        markStartedByUser()
    }

    /**
     * The queue to resume (for Bluetooth play and the system's resume card): the current one, once the saved queue has
     * come back, or nothing if the library doesn't load in a few seconds.
     */
    suspend fun resumable(): Triple<List<MediaItem>, Int, Long>? {
        kotlinx.coroutines.withTimeoutOrNull(5_000) { restoredState.first { it } } ?: return null
        if (player.mediaItemCount == 0) return null
        return Triple(List(player.mediaItemCount) { player.getMediaItemAt(it) }, player.currentMediaItemIndex, player.currentPosition)
    }

    /** Plays [albums] in a random order, each one's songs in order, leaving hidden songs out. */
    fun shuffleAlbums(albums: List<app.bobbee.music.data.Album>) {
        val h = hidden.value
        val order = albums.shuffled().flatMap { a -> a.tracks.filterNot(h::hides) }.ifEmpty { albums.flatMap { it.tracks } }
        playTracks(order)
    }

    /** Takes every song from the YouTube page out of the queue (the page was switched off). */
    private fun removeOnline() {
        for (i in player.mediaItemCount - 1 downTo 0) {
            if (app.bobbee.music.online.Online.isOnline(parseId(player.getMediaItemAt(i).mediaId).second)) player.removeMediaItem(i)
        }
    }

    /** Plays songs from the YouTube page, from [startIndex]. */
    fun playOnline(items: List<app.bobbee.music.online.OnlineItem>, startIndex: Int = 0) {
        app.bobbee.music.online.OnlineCatalog.addAll(items)
        playTracks(items.map { app.bobbee.music.online.Online.track(it) }, startIndex)
    }

    /**
     * Plays a saved queue: its songs from the library, and, while the YouTube page is on, its songs from there, from
     * their kept details. [index] is the one to start at; if it's gone, it starts at the top.
     */
    fun playPaths(paths: List<String>, index: Int) {
        scope.launch {
            val onlineOn = settings.settings.value.pageYoutube
            if (onlineOn && paths.any(app.bobbee.music.online.Online::isOnline)) onlineLibrary.load(paths)
            val lib = library.value.byPath
            val picked = paths.withIndex().mapNotNull { (i, p) ->
                val t = lib[p] ?: if (onlineOn) app.bobbee.music.online.OnlineCatalog[p]?.let { app.bobbee.music.online.Online.track(it) } else null
                t?.let { i to it }
            }
            if (picked.isEmpty()) return@launch
            playTracks(picked.map { it.second }, picked.indexOfFirst { it.first == index }.coerceAtLeast(0))
        }
    }

    fun togglePlay() {
        // playWhenReady, not isPlaying: isPlaying is briefly false while the next track loads.
        if (player.playWhenReady && !fadingOut) pause() else play()
    }

    private var volumeJob: Job? = null

    /** A pause that's still easing the volume down (it already shows as paused). */
    private var fadingOut = false

    /**
     * Plays, easing the volume up from silence (if fades are on). With nothing queued, shuffles everything; at the
     * end of the queue, starts it again from the top. The notification, lock screen and headset buttons come here too.
     */
    fun play() {
        if (player.mediaItemCount == 0) {
            library.value.tracks.takeIf { it.isNotEmpty() }?.let { playTracks(it, shuffle = true) }
            return
        }
        // Wanted before anything loads, so a load that fails at once keeps trying (see StreamRetry); a stopped song
        // loads again (see loadAgain).
        app.bobbee.music.online.StreamRetry.wanted = true
        loadAgain()
        // Finished, or paused at the very end of the last track (a restored queue can be): start again from the top.
        val atEnd = !player.hasNextMediaItem() && player.duration > 0 && player.currentPosition >= player.duration - 1000
        if (player.playbackState == Player.STATE_ENDED || (!player.playWhenReady && atEnd)) {
            player.seekToDefaultPosition(0)
            markStartedByUser()
        }
        volumeJob?.cancel()
        val fade = sound.fadePlayPause
        // Pressed again while a pause was easing down: come back up from where the volume is.
        if (fadingOut) fadingOut = false else if (!player.playWhenReady) player.volume = if (fade) 0f else 1f
        player.play()
        syncState(rebuildQueue = false)
        if (fade) volumeJob = scope.launch { rampVolume(1f, PLAY_FADE_MS) } else player.volume = 1f
    }

    /** Pauses, easing the volume down first (if fades are on). */
    fun pause() {
        if (!player.playWhenReady || fadingOut) return
        volumeJob?.cancel()
        if (!sound.fadePlayPause || !player.isPlaying) {
            player.pause()
            player.volume = 1f
            return
        }
        fadingOut = true
        syncState(rebuildQueue = false)
        volumeJob = scope.launch {
            rampVolume(0f, PAUSE_FADE_MS)
            player.pause()
            fadingOut = false
            player.volume = 1f
            syncState(rebuildQueue = false)
        }
    }

    private suspend fun rampVolume(to: Float, ms: Long) {
        val from = player.volume
        val start = android.os.SystemClock.uptimeMillis()
        while (true) {
            val t = (android.os.SystemClock.uptimeMillis() - start).toFloat() / ms
            if (t >= 1f) break
            player.volume = from + (to - from) * SoundMath.fade(t.toDouble())
            delay(12)
        }
        player.volume = to
    }

    /** A manual skip dips the volume for a moment instead of cutting (songs only fade into each other on their own). */
    private fun skipWithFade(skip: () -> Unit) {
        if (!sound.fadePlayPause || !player.isPlaying || fadingOut) {
            skip()
            return
        }
        volumeJob?.cancel()
        volumeJob = scope.launch {
            rampVolume(0f, SKIP_FADE_OUT_MS)
            skip()
            rampVolume(1f, SKIP_FADE_IN_MS)
        }
    }

    fun next() = skipWithFade {
        player.seekToNextMediaItem()
        markStartedByUser()
    }

    fun previous() = skipWithFade {
        if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0) else player.seekToPreviousMediaItem()
        markStartedByUser()
    }

    /** Always moves to the previous track (unlike [previous], which first restarts the current one). */
    fun previousTrack() = skipWithFade {
        if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem() else player.seekTo(0)
        markStartedByUser()
    }

    /**
     * The queue entry you last started yourself (tapping a song, skipping, seeking or jumping in the queue): it plays
     * straight away rather than fading in. Songs only fade into each other when one runs on into the next.
     */
    @Volatile private var startedByUser: String? = null

    private fun markStartedByUser() {
        startedByUser = player.currentMediaItem?.mediaId
    }

    /**
     * Each song's gain and fades, worked out on the audio thread when its audio starts (or after a seek). Neighbours
     * come from the queue: songs fade into each other unless they're consecutive tracks of one album (kept gapless),
     * or the song was skipped to by hand.
     */
    private fun planFor(timeline: androidx.media3.common.Timeline, periodUid: Any?): ItemPlan {
        val s = sound
        val rg = periodUid?.let { replayGains[it] } ?: ReplayGain.NONE
        val index = if (periodUid == null || timeline.isEmpty) C.INDEX_UNSET else timeline.getIndexOfPeriod(periodUid)
        if (index == C.INDEX_UNSET) {
            return ItemPlan(SoundMath.steadyGain(rg, s.replayGain, false, s.preampDb, s.fallbackDb, s.preventClipping, s.headroomDb), C.TIME_UNSET, 0, 0)
        }
        val period = timeline.getPeriod(index, androidx.media3.common.Timeline.Period())
        val w = period.windowIndex
        val window = androidx.media3.common.Timeline.Window()
        val count = timeline.windowCount
        val wrap = s.repeatMode == Player.REPEAT_MODE_ALL
        fun trackAt(i: Int): Track? {
            val j = when {
                i in 0 until count -> i
                wrap && count > 1 -> (i + count) % count
                else -> return null
            }
            return lookup(parseId(timeline.getWindow(j, window).mediaItem.mediaId).second)
        }
        val here = trackAt(w)
        val prev = trackAt(w - 1)
        val next = trackAt(w + 1)
        val gain = SoundMath.steadyGain(rg, s.replayGain, sameAlbum(here, prev) || sameAlbum(here, next), s.preampDb, s.fallbackDb, s.preventClipping, s.headroomDb)
        val durationUs = period.durationUs.takeIf { it != C.TIME_UNSET && it > 0 } ?: here?.durationMs?.times(1000) ?: C.TIME_UNSET
        val fadeUs = s.fadeBetweenMs * 1000L
        val canFade = fadeUs > 0 && durationUs != C.TIME_UNSET && durationUs > fadeUs * 3 && s.repeatMode != Player.REPEAT_MODE_ONE
        val started = timeline.getWindow(w, window).mediaItem.mediaId == startedByUser
        val fadeIn = if (canFade && !started && prev != null && !sameAlbum(prev, here)) fadeUs else 0L
        val fadeOut = if (canFade && next != null && !sameAlbum(here, next)) fadeUs else 0L
        val c = cut
        if (c != null && c.first == periodUid) return ItemPlan(gain, durationUs, fadeIn, fadeOut, cutAtUs = c.second, handoffUs = Crossfader.HANDOFF_MS * 1000)
        return ItemPlan(gain, durationUs, fadeIn, fadeOut)
    }

    /** Re-plans the playing song after a sound setting changes, so it applies straight away. */
    private fun replanCurrent() {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return
        val uid = runCatching { timeline.getUidOfPeriod(player.currentPeriodIndex) }.getOrNull() ?: return
        gainProcessor.replan(timeline, uid)
    }

    /** Closes the player: stops playback (which also clears the notification) but keeps the queue. */
    fun dismiss() {
        crossfader.cancel()
        playingBeforeDismiss = player.isPlaying
        player.pause()
        _miniHidden.value = true
        persistSoon()
        player.stop()
    }

    fun undoDismiss() {
        _miniHidden.value = false
        player.prepare()
        if (playingBeforeDismiss) player.play()
    }

    /**
     * Where playback is right now, and whether it's moving. The player's own position moves only when its playback
     * thread wakes (every half of the audio output's buffer, about four times a second at normal speed) and stands
     * still in between, so on its own it can be a quarter of a second behind, by a different amount each time it's
     * read. This carries it on from when it was worked out, while really playing ([Player.isPlaying]: ready, not
     * buffering, not held by audio focus). If the player doesn't wake when it should (a stall), it's carried no further
     * and reads as not moving, rather than running ahead.
     */
    fun playbackNow(): PlaybackNow {
        val sink = audioSink
        val speed = player.playbackParameters.speed
        val reported = player.currentPosition
        val playing = player.isPlaying
        // Asleep for offload, the player carries its position on itself.
        if (player.isSleepingForOffload) return PlaybackNow(reported, playing, playing, speed, seeks)
        val askedAt = sink?.askedAt ?: 0L
        // Once started (or started again), the output takes a moment to sound: until then the song isn't moving.
        val soundingAt = if (playing && sink != null) outputStart.startedAt() else StartWatch.UNKNOWN
        return carriedOn(
            reported = reported,
            playing = playing,
            askedAt = askedAt,
            // A seek, skip or speed change (heard here at once), or the audio output started, stopped or emptied.
            resetAt = maxOf(positionResetAt, sink?.restartedAt ?: 0L),
            now = android.os.SystemClock.uptimeMillis(),
            speed = speed,
            durationMs = player.duration,
            capMs = carryCapMs(sink?.bufferUs ?: -1L, speed),
            soundingAt = soundingAt,
            startFrom = if (playing && sink != null) outputStart.startedFrom(reported, soundingAt).takeIf { soundingAt > 0 } ?: -1L else -1L,
            seeks = seeks,
        )
    }

    /** Where playback is right now (see [playbackNow]). */
    fun positionNow(): Long = playbackNow().positionMs

    fun seekTo(ms: Long) {
        player.seekTo(ms)
        markStartedByUser()
        _position.value = ms
    }

    fun skipTo(index: Int) {
        if (index in 0 until player.mediaItemCount) {
            player.seekToDefaultPosition(index)
            markStartedByUser()
            if (!player.isPlaying) player.play()
        }
    }

    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /**
     * Shuffle reorders the upcoming part of the queue itself, so the queue screen always shows the real
     * play order. Turning it off restores the earlier order of the tracks that are still queued.
     */
    fun toggleShuffle() {
        val q = _state.value.queue
        val cur = player.currentMediaItemIndex
        if (q.isEmpty()) return
        val upcoming = q.drop(cur + 1)
        val original = shuffleOriginal
        val newOrder: List<QueueEntry> = if (original == null) {
            shuffleOriginal = upcoming.map { it.uid }
            upcoming.shuffled()
        } else {
            shuffleOriginal = null
            val rank = original.withIndex().associate { it.value to it.index }
            upcoming.sortedBy { rank[it.uid] ?: Int.MAX_VALUE }
        }
        if (upcoming.isNotEmpty()) {
            player.replaceMediaItems(cur + 1, q.size, newOrder.map { it.track.toItem(it.uid) })
        }
        syncState(rebuildQueue = true)
    }

    // ---------------------------------------------------------------- queue editing

    /** Inserts right after the current track. Returns the new entries' ids (for undo). */
    fun playNext(tracks: List<Track>): List<Int> = insertAt(player.currentMediaItemIndex + 1, tracks, markInserted = true)

    /** Inserts after the run of tracks that were already inserted after the current one. */
    fun playAfterInserted(tracks: List<Track>): List<Int> {
        val q = _state.value.queue
        var i = player.currentMediaItemIndex + 1
        while (i < q.size && q[i].inserted) i++
        return insertAt(i, tracks, markInserted = true)
    }

    fun playLast(tracks: List<Track>): List<Int> = insertAt(player.mediaItemCount, tracks, markInserted = false)

    private fun insertAt(index: Int, tracks: List<Track>, markInserted: Boolean): List<Int> {
        @Suppress("NAME_SHADOWING") val tracks = app.bobbee.music.download.Plus.preferLocal(tracks, library.value) // Bobbee+
        if (tracks.isEmpty()) return emptyList()
        if (player.mediaItemCount == 0) {
            playTracks(tracks)
            return emptyList()
        }
        val uids = tracks.map { nextUid++ }
        if (markInserted) inserted += uids
        player.addMediaItems(index.coerceIn(0, player.mediaItemCount), tracks.mapIndexed { i, t -> t.toItem(uids[i]) })
        shuffleOriginal = shuffleOriginal?.let { it + uids }
        return uids
    }

    fun removeUids(uids: Collection<Int>) {
        val set = uids.toSet()
        val q = _state.value.queue
        q.indices.reversed().filter { q[it].uid in set }.forEach { player.removeMediaItem(it) }
        inserted -= set
    }

    /** Takes every entry for these files out of the queue (they were deleted). */
    fun removePaths(paths: Set<String>) {
        val q = _state.value.queue
        val gone = q.filter { it.track.path in paths }.map { it.uid }
        if (gone.isNotEmpty()) removeUids(gone)
    }

    /** Removes one entry and returns it, so the caller can offer undo with [restoreAt]. */
    fun removeAt(index: Int): QueueEntry? {
        if (index !in 0 until player.mediaItemCount) return null
        val entry = _state.value.queue.getOrNull(index)
        inserted -= entry?.uid ?: -1
        player.removeMediaItem(index)
        return entry
    }

    fun restoreAt(index: Int, entry: QueueEntry) {
        val uid = nextUid++
        if (entry.inserted) inserted += uid
        player.addMediaItem(index.coerceIn(0, player.mediaItemCount), entry.track.toItem(uid))
    }

    fun move(from: Int, to: Int) {
        if (from == to || from !in 0 until player.mediaItemCount || to !in 0 until player.mediaItemCount) return
        player.moveMediaItem(from, to)
    }

    /** Removes repeated tracks, keeping the one playing now and otherwise the first copy. Returns how many were removed. */
    fun removeDuplicates(): Int {
        val q = _state.value.queue
        val cur = player.currentMediaItemIndex
        val keep = HashMap<String, Int>()
        q.getOrNull(cur)?.let { keep[it.track.path] = cur }
        q.forEachIndexed { i, e -> keep.putIfAbsent(e.track.path, i) }
        val remove = q.indices.filter { keep[q[it].track.path] != it }
        remove.sortedDescending().forEach { player.removeMediaItem(it) }
        return remove.size
    }

    fun clearUpcoming() {
        val cur = player.currentMediaItemIndex
        if (cur + 1 < player.mediaItemCount) player.removeMediaItems(cur + 1, player.mediaItemCount)
    }

    fun saveQueue(name: String) {
        val q = _state.value.queue
        if (q.isNotEmpty()) history.saveQueue(name, q.map { it.track.path }, player.currentMediaItemIndex)
    }

    // ---------------------------------------------------------------- sleep timer

    fun setSleepMinutes(minutes: Int) {
        sleepJob?.cancel()
        val endsAt = System.currentTimeMillis() + minutes * 60_000L
        _sleep.value = SleepTimer.Minutes(minutes, endsAt)
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            player.pause()
            _sleep.value = SleepTimer.Off
        }
    }

    fun setSleepTracks(count: Int) {
        sleepJob?.cancel()
        _sleep.value = SleepTimer.Tracks(count, count)
    }

    fun cancelSleep() {
        sleepJob?.cancel()
        _sleep.value = SleepTimer.Off
    }

    // ---------------------------------------------------------------- listens

    private fun tickListen(ms: Long) {
        val track = _state.value.current ?: return
        if (counted) return
        val online = app.bobbee.music.online.Online.isOnline(track.path)
        // A file opened from another app isn't in the library, so it stays out of History too.
        if (track.isExternal) return
        listenedMs += ms
        val dur = track.durationMs.takeIf { it > 0 } ?: player.duration.coerceAtLeast(1)
        val pct = settings.settings.value.listenPercent.coerceIn(10, 100)
        val needed = minOf(dur * pct / 100, 4 * 60_000L).coerceAtLeast(10_000L)
        if (listenedMs >= needed) {
            counted = true
            // Songs from the YouTube page go in the page's own history, and stay out of the listens and stats of your own
            // music unless that's been turned on.
            if (online && settings.settings.value.youtubeHistory) onlineLibrary.recordPlay(track.path)
            if (!online) history.recordListen(track.path)
            else if (settings.settings.value.youtubeCountPlays) {
                // History lists it from its kept details.
                onlineLibrary.keep(track.path)
                history.recordListen(track.path)
            }
        }
    }

    // ---------------------------------------------------------------- lyrics

    /** The current item's tracks (with their tags), labelled with the item's path. */
    private val currentTracks = MutableStateFlow<Pair<String?, Tracks>>(null to Tracks.EMPTY)
    private var lyricsJob: Job? = null
    private var resolvedWithoutTags: String? = null

    private fun loadLyrics(force: Boolean = false, again: Boolean = false) {
        val path = currentPath()
        if (path == null) {
            lyricsJob?.cancel()
            _lyrics.value = LyricsState()
            return
        }
        if (!force && _lyrics.value.path == path) return
        lyricsJob?.cancel()
        _lyrics.value = LyricsState(path, null, loading = true)
        lyricsJob = scope.launch {
            // Lyrics in the file's own tags arrive with the track's details, just after it starts loading.
            val tracks = withTimeoutOrNull(2500) { currentTracks.first { it.first == path } }?.second
            resolvedWithoutTags = if (tracks == null) path else null
            val embedded = tracks?.let { app.bobbee.music.lyrics.Embedded.from(it) }
            val track = lookup(path) ?: _state.value.current
            val resolved = track?.let { lyricsRepo.resolve(it, embedded, again) }
            // Romanised readings under lines in other scripts, if they're wanted (off the main thread: ICU is slow to start).
            val found = if (resolved is Lyrics.Synced && settings.settings.value.lyricsRomanise) {
                withContext(Dispatchers.Default) { app.bobbee.music.lyrics.Romanise.apply(resolved, app.bobbee.music.lyrics.Romanise::icu) }
            } else resolved
            if (currentPath() == path) _lyrics.value = LyricsState(path, found, loading = false)
            // Look the next song up ahead of time (only does anything when online lyrics are on).
            _state.value.queue.getOrNull(player.currentMediaItemIndex + 1)?.track?.let { lyricsRepo.prefetch(it) }
        }
    }

    /** Looks for the current track's lyrics again (after saving, choosing or changing settings). */
    fun reloadLyrics() = loadLyrics(force = true)

    /** Songs looked up again from the lyrics page this session, so each is only asked about once more. */
    private val lyricsLookedAgain = HashSet<String>()

    /**
     * The lyrics page is showing "No lyrics found" for the current song: look once more, with the wider lookup, even
     * within the 6 hours a "not found" is kept, unless that same lookup already came up empty (see
     * [app.bobbee.music.lyrics.LyricsRepository.canLookAgain]).
     */
    fun lookUpLyricsAgain() {
        val path = currentPath() ?: return
        val shown = _lyrics.value
        if (shown.path != path || shown.loading || shown.lyrics != null || path in lyricsLookedAgain) return
        lyricsLookedAgain += path
        scope.launch {
            val track = lookup(path) ?: _state.value.current ?: return@launch
            if (lyricsRepo.canLookAgain(track) && currentPath() == path && _lyrics.value.lyrics == null) loadLyrics(force = true, again = true)
        }
    }

    // ---------------------------------------------------------------- saving and restoring

    private var persistJob: Job? = null

    private fun persistSoon() {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(800)
            persist()
        }
    }

    /** One save at a time, so an older one can't land after a newer one. */
    private val saving = Mutex()

    private suspend fun persist() {
        if (!restored) return
        saving.withLock {
            val q = _state.value.queue
            val index = player.currentMediaItemIndex
            val positionMs = player.currentPosition
            // Written out off the main thread: with a whole library queued that's 20,000 paths.
            withContext(Dispatchers.Default) {
                settings.savePlayback(
                    SavedPlayback(
                        paths = q.map { it.track.path },
                        index = index,
                        positionMs = positionMs,
                        inserted = q.withIndex().filter { it.value.inserted }.map { it.index }.toSet(),
                    ),
                )
                // Songs from the YouTube page are kept in the database while they're queued, so the queue can come back.
                onlineLibrary.rememberQueued(
                    q.map { it.track.path }.filter(app.bobbee.music.online.Online::isOnline).distinct()
                        .mapNotNull { app.bobbee.music.online.OnlineCatalog[it] },
                )
            }
        }
    }

    private suspend fun restore(lib: Library) {
        if (player.mediaItemCount > 0) {
            restored = true
            return
        }
        val saved = settings.loadPlayback()
        if (saved != null) {
            // The settings as saved, not the defaults the flow starts with: whether online songs may come back.
            val onlineOn = settings.current().pageYoutube
            if (onlineOn) {
                app.bobbee.music.online.Online.enabled = true
                onlineLibrary.load(saved.paths)
            }
            val items = ArrayList<MediaItem>()
            val kept = ArrayList<Int>()
            val plan = app.bobbee.music.online.Online.restorable(
                saved.paths,
                library = { lib.byPath[it] },
                online = { p -> app.bobbee.music.online.OnlineCatalog[p]?.let { app.bobbee.music.online.Online.track(it) } },
                onlineOn = onlineOn,
            )
            plan.forEach { (i, t) ->
                kept += i
                val uid = nextUid++
                if (i in saved.inserted) inserted += uid
                items += t.toItem(uid)
            }
            if (items.isNotEmpty()) {
                val index = restoredIndex(kept, saved.index)
                // The saved position only if the song it belongs to is still the one to start on (see restoredPositionMs).
                val startPath = parseId(items[index].mediaId).second
                player.setMediaItems(items, index, restoredPositionMs(saved.paths.getOrNull(saved.index), startPath, saved.positionMs))
                player.prepare()
            }
        }
        restored = true
        syncState(rebuildQueue = true)
        loadLyrics()
    }

    // ---------------------------------------------------------------- songs that can't be played

    private val failures = PlayFailures()
    private val _cantPlay = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** The title of a song that couldn't be played, for the app to say so (see [watchFailures]). */
    val cantPlay: kotlinx.coroutines.flow.SharedFlow<String> = _cantPlay

    /**
     * A song file that can't be played stops the player with an error, which would leave it showing Pause in silence.
     * Says so, and moves on to the next song, or stops after a few in a row or at the end of the queue (see
     * [PlayFailures]). An error that isn't about the file (the audio output, say) just stops, so the button shows Play.
     *
     * While paused, nothing happens: a queue coming back after a restart loads its song too, and mustn't leave the place
     * it was saved at by itself. Pressing Play loads the song again (see [loadAgain]), and a failure is dealt with then.
     */
    private fun watchFailures() {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (app.bobbee.music.online.Online.isOnline(currentPath() ?: return)) return // Bobbee+
                if (!player.playWhenReady) return
                if (!PlayFailures.unreadable(error.errorCode)) {
                    pause()
                    return
                }
                val item = player.currentMediaItem ?: return
                _cantPlay.tryEmit(item.mediaMetadata.title?.toString() ?: parseId(item.mediaId).second.substringAfterLast('/'))
                if (failures.failed(hasNext = player.hasNextMediaItem())) {
                    player.seekToNextMediaItem()
                    player.prepare()
                } else {
                    pause()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) failures.reset()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) failures.reset()
            }
        })
    }

    // ---------------------------------------------------------------- headphones

    /**
     * "Pause when muted". Android has no public callback for volume changes, but it keeps the volumes in
     * Settings.System, so a change there is checked against the music volume.
     */
    private fun registerMuteWatch() {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        var last = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (now == last) return
                last = now
                onMusicVolume(now)
            }
        }
        context.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, observer)
    }

    private fun onMusicVolume(volume: Int) {
        if (!settings.settings.value.pauseWhenMuted) {
            pausedByMute = false
            return
        }
        if (volume == 0 && player.playWhenReady) {
            pause()
            pausedByMute = true
        } else if (volume > 0 && pausedByMute && !player.playWhenReady) {
            play()
        }
    }

    private fun registerHeadphoneResume() {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val headphoneTypes = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (!pausedByNoisy || !settings.settings.value.resumeOnHeadphones) return
                if (addedDevices.any { it.isSink && it.type in headphoneTypes }) {
                    pausedByNoisy = false
                    player.play()
                }
            }
        }, null)
    }

    companion object {
        private const val PLAY_FADE_MS = 220L
        private const val PAUSE_FADE_MS = 260L
        private const val SKIP_FADE_OUT_MS = 90L
        private const val SKIP_FADE_IN_MS = 160L
        const val ART_SCHEME = "bobbee"
        /**
         * How long a song from the YouTube page may wait in silence for the network before it's paused rather than left
         * to play on by itself when the network comes back.
         */
        const val OFFLINE_RESUME_MS = 180_000L
        /** How recently a load must have failed for want of a network for a wait to count as one. */
        private const val OFFLINE_RECENT_MS = 10_000L
        /** How long the speed must stay put, while paused, before it's put into effect. */
        private const val SPEED_SETTLE_MS = 150L
    }
}

/**
 * Where playback is at a moment (see [PlayerHub.playbackNow]): whether it's [playing], at what [speed], and whether
 * it's [moving] (playing, and the player not late to say where it is). [seeks] counts the player's seeks so far, so a
 * seek can be told from the song just moving on: a change since it was last looked at means one or more since.
 */
data class PlaybackNow(val positionMs: Long, val playing: Boolean, val moving: Boolean, val speed: Float, val seeks: Int = 0)

/**
 * The player's [reported] position carried on to [now] at [speed] from [askedAt], when the player last worked it out
 * (see [PlayerHub.playbackNow]). It's taken as it is while not playing, or when it hasn't been worked out since the last
 * seek, skip, play or pause ([resetAt]). It's carried at most [capMs]: past that the player is late to wake, and it
 * holds there, not moving. It never runs past the end.
 */
internal fun carriedOn(
    reported: Long,
    playing: Boolean,
    askedAt: Long,
    resetAt: Long,
    now: Long,
    speed: Float,
    durationMs: Long,
    capMs: Long,
    /** When the output was seen sounding since its last restart (see [OutputStart]), [StartWatch.NOT_YET], or [StartWatch.UNKNOWN]. */
    soundingAt: Long = StartWatch.UNKNOWN,
    /** Where the song was when it started sounding, or -1 when that isn't known. */
    startFrom: Long = -1L,
    seeks: Int = 0,
): PlaybackNow {
    if (!playing) return PlaybackNow(reported, false, false, speed, seeks)
    // Started, but not sounding yet: the song hasn't moved on.
    if (soundingAt == StartWatch.NOT_YET) return PlaybackNow(reported, true, false, speed, seeks)
    val since = now - askedAt
    var position: Long
    var moving = true
    if (askedAt <= resetAt || since < 0) {
        position = reported
    } else {
        position = reported + (minOf(since, capMs) * speed).toLong()
        moving = since <= capMs
    }
    // Just after it starts sounding, the player's position is late to move and then catches up over a second or so.
    // The song is at least as far on as the time it has been sounding (it was seen sounding no sooner than it began).
    if (soundingAt > 0 && startFrom >= 0 && resetAt <= soundingAt && now - soundingAt in 0..START_CATCH_UP_MS) {
        val sounded = startFrom + ((now - soundingAt) * speed).toLong()
        if (sounded > position) {
            position = sounded
            moving = true
        }
    }
    return PlaybackNow(if (durationMs > 0) minOf(position, maxOf(durationMs, reported)) else position, true, moving, speed, seeks)
}

/** How long after the output starts sounding its own start is a better guide than the player's position. */
internal const val START_CATCH_UP_MS = 2_000L

/**
 * How long the player's last word on its position can be carried on for: it wakes every half of the output's buffer
 * ([bufferUs]; 750 ms when it isn't known, the most Android's usual buffer holds) at [speed], plus some leeway.
 */
internal fun carryCapMs(bufferUs: Long, speed: Float): Long {
    val buffer = if (bufferUs > 0) bufferUs / 1000 else 750L
    return (buffer / 2 / speed.coerceAtLeast(0.1f)).toLong() + CARRY_LEEWAY_MS
}

/** How late the player can be to wake before its position stops being carried on. */
internal const val CARRY_LEEWAY_MS = 200L

/** How [PlayerHub.loadAgain] starts a stopped song loading again (see [reloadFor]). */
internal enum class Reload { PREPARE, SEEK, NOTHING }

/**
 * Whether a song can be loaded again: there's a network ([hasNetwork]), and if the song's load failed for want of one
 * (at [failedAt], uptime; 0 if never), a network has come since ([networkSince]), or within [NETWORK_GRACE_MS] before.
 * A network that was there all along may still carry nothing, however long ago it failed.
 */
internal fun reloadOnline(hasNetwork: Boolean, failedAt: Long, networkSince: Long): Boolean =
    hasNetwork && (failedAt == 0L || networkSince > failedAt - NETWORK_GRACE_MS)

/**
 * How long before a load failed a network may have come and still count as coming after it (see [reloadOnline]): as a
 * VPN moves to a new network, a load can be cut by the old one going just after the new one comes.
 */
internal const val NETWORK_GRACE_MS = 2_000L

/**
 * Which songs' give-ups (see PlayerHub.gaveUp) still stand once the player has moved from [outgoing] to [current]: the
 * current song's, as a skip into the song loaded ahead goes on with that load, given up or not; and those of the songs
 * it loads ahead from there ([upcoming]), which may already be loading. Not the song it moved from, unless it's the
 * same song again (repeat one): the player let that load go. Any other song's load is gone too (one loaded ahead of a
 * song skipped past): loaded afresh if it comes round again, a stale give-up would only reload it.
 */
internal fun keepGiveUps(current: String?, upcoming: List<String>, outgoing: String?): Set<String> = buildSet {
    addAll(upcoming)
    if (outgoing != current) outgoing?.let(::remove)
    current?.let(::add)
}

/**
 * How a stopped song starts loading again, given the queue's [items], whether the player is [idle] (stopped, or after
 * an error), whether the current song's load [gaveUp] while paused, and whether there's a network ([online]): idle,
 * it's prepared; given up, a seek drops the load's hidden error, though only with a network (without one it would only
 * throw away what's loaded, which plays first, and the error then comes out and it's prepared); anything else is
 * loading, or loaded, already.
 */
internal fun reloadFor(items: Int, idle: Boolean, gaveUp: Boolean, online: Boolean): Reload = when {
    items == 0 -> Reload.NOTHING
    idle -> Reload.PREPARE
    gaveUp && online -> Reload.SEEK
    else -> Reload.NOTHING
}
