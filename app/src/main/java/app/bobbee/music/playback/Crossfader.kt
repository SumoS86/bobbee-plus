@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package app.bobbee.music.playback

import android.content.Context
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * True crossfade: the next song starts while the last one is still fading out.
 *
 * ExoPlayer plays one song at a time, so a second, invisible "tail" player replays the end of the outgoing song,
 * silent and in step with the main player. Just before the overlap the main player eases out of the song while the
 * tail eases in on the same audio, so nothing is heard to change. Then the main player moves on to the next song,
 * which fades in, while the tail fades the old one out and is let go. The main player stays the only player for the
 * queue, notification, history and lyrics. If the tail can't get in step in time, it's dropped silently and the
 * songs fade one after the other instead.
 *
 * Only for songs running on into the next by themselves; never on a skip. The rules on which songs qualify are
 * the [Hooks]' to decide.
 */
class Crossfader(
    private val context: Context,
    private val scope: CoroutineScope,
    private val main: ExoPlayer,
    private val sessionId: Int,
    private val hooks: Hooks,
) {
    interface Hooks {
        /** The overlap in ms, or 0 when crossfading is off. */
        fun fadeMs(): Int

        /** Whether the song playing now may crossfade into the next one. */
        fun eligible(): Boolean

        /** The tail's plan for the song: its steady gain, silent until [joinAtUs], then its fade-out. */
        fun tailPlan(periodUid: Any, joinAtUs: Long, fadeUs: Long, handoffUs: Long): ItemPlan

        /** The main player eases out of [periodUid]'s audio just before [cutAtUs] (or, with null, plays it normally again). */
        fun cut(periodUid: Any?, cutAtUs: Long)

        /** Moves the main player on to the next song (an automatic move, not a skip). */
        fun moveOn()
    }

    private var job: Job? = null
    private var tail: ExoPlayer? = null
    private var tried: String? = null

    /** Set while the main player is being moved on by the crossfade itself. */
    var movingOn = false
        private set

    /** Whether a crossfade is under way, from its start until the old song has gone. */
    val running: Boolean get() = job?.isActive == true

    /** Something other than the crossfade moved or seeked the main player. */
    @Volatile private var interrupted = false

    init {
        main.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (DEBUG) Log.d(TAG, "discontinuity reason=$reason movingOn=$movingOn ${oldPosition.mediaItemIndex}->${newPosition.mediaItemIndex}")
                if (movingOn) return
                // (A seek adjustment follows every seek, the crossfade's own too, so only the seek itself counts.)
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_REMOVE) {
                    interrupted = true
                    tried = null
                }
            }
        })
    }

    /** Called a few times a second while playing; starts a crossfade when the song nears its end. */
    fun check() {
        if (job?.isActive == true) return
        val fade = hooks.fadeMs()
        if (fade <= 0 || !main.isPlaying) return
        val duration = main.duration
        if (duration == C.TIME_UNSET || duration <= 0) return
        val handoffAt = duration - fade
        val pos = main.currentPosition
        if (pos < handoffAt - LEAD_MS || pos > handoffAt - MIN_LEAD_MS) return
        val id = main.currentMediaItem?.mediaId ?: return
        if (tried == id) return
        tried = id
        if (!hooks.eligible()) return
        interrupted = false
        job = scope.launch {
            try {
                run(id, handoffAt, fade)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "crossfade dropped", e)
                hooks.cut(null, 0)
            } finally {
                release()
            }
        }
    }

    /** Drops any crossfade in progress (the main player goes on as normal). */
    fun cancel() {
        job?.cancel()
        hooks.cut(null, 0)
        release()
    }

    private suspend fun run(id: String, handoffAtMs: Long, fadeMs: Int) {
        val item = main.currentMediaItem ?: return
        val uid = main.currentTimeline.getUidOfPeriod(main.currentPeriodIndex)
        val plan = hooks.tailPlan(uid, handoffAtMs * 1000, fadeMs * 1000L, HANDOFF_MS * 1000)
        val t = build(plan)
        tail = t
        t.setMediaItem(item)
        t.playbackParameters = main.playbackParameters
        t.skipSilenceEnabled = main.skipSilenceEnabled
        t.prepare()
        t.seekTo(main.currentPosition + SEEK_AHEAD_MS)
        mirror(t)

        // 1. Get in step: jump when far off, then nudge the speed until within a few ms. Positions are read as an
        // average over a short window, as some phones report them in steps.
        val drift = Drift()
        var steady = 0
        // Once in step it stays "locked" through small wobbles in the readings; only a real slip unlocks it.
        var locked = false
        val commitAt = handoffAtMs - HANDOFF_MS - COMMIT_AHEAD_MS
        while (true) {
            if (gone(id)) return
            mirror(t)
            val pos = main.currentPosition
            if (pos >= commitAt) break
            if (t.playbackState == Player.STATE_READY && t.isPlaying && main.isPlaying) {
                drift.add(t.currentPosition - pos)
                val d = drift.mean()
                if (d != null) {
                    val speed = main.playbackParameters.speed
                    when {
                        abs(d) > JUMP_MS -> {
                            t.seekTo(main.currentPosition + SEEK_AHEAD_MS)
                            steady = 0
                            drift.clear()
                        }
                        abs(d) > IN_STEP_MS -> {
                            steady = 0
                            if (abs(d) > SLIP_MS) locked = false
                            t.setPlaybackSpeed(speed * (1f - d / 2000f).coerceIn(0.9f, 1.1f))
                            drift.clear()
                        }
                        else -> {
                            if (t.playbackParameters.speed != speed) {
                                t.setPlaybackSpeed(speed)
                                drift.clear()
                            }
                            if (++steady >= 3) locked = true
                        }
                    }
                    if (DEBUG) Log.d(TAG, "sync drift=${d}ms speed=${t.playbackParameters.speed} locked=$locked")
                }
            } else {
                drift.clear()
            }
            delay(if (main.isPlaying) TICK_MS else 200)
        }
        if (!locked) {
            if (DEBUG) Log.d(TAG, "not in step in time; plain fades instead")
            return
        }

        // 2. Committed: the main player eases out just before the overlap. Stay in step until then.
        hooks.cut(uid, handoffAtMs * 1000)
        drift.clear()
        while (main.currentPosition < handoffAtMs + 20) {
            if (gone(id)) {
                hooks.cut(null, 0)
                return
            }
            mirror(t)
            if (t.isPlaying && main.isPlaying) {
                drift.add(t.currentPosition - main.currentPosition)
                val d = drift.mean()
                if (d != null) {
                    val speed = main.playbackParameters.speed
                    t.setPlaybackSpeed(if (abs(d) > IN_STEP_MS) speed * (1f - d / 2000f).coerceIn(0.95f, 1.05f) else speed)
                    drift.clear()
                }
            }
            delay(if (main.isPlaying) TICK_MS else 200)
        }
        t.setPlaybackSpeed(main.playbackParameters.speed)

        // 3. The overlap: the main player moves on (the next song fades in there), the tail fades this one out.
        if (DEBUG) Log.d(TAG, "hand-over at ${main.currentPosition}ms, tail at ${t.currentPosition}ms")
        movingOn = true
        try {
            hooks.moveOn()
        } finally {
            movingOn = false
        }
        hooks.cut(null, 0)
        interrupted = false
        while (t.playbackState != Player.STATE_ENDED) {
            if (interrupted || main.playbackState == Player.STATE_IDLE || main.playbackState == Player.STATE_ENDED) {
                if (DEBUG) Log.d(TAG, "overlap cut short: interrupted=$interrupted state=${main.playbackState}")
                // A skip or seek mid-overlap: let the old song go quickly rather than cutting it off.
                fadeOut(t)
                return
            }
            mirror(t)
            delay(if (main.isPlaying) TICK_MS else 200)
        }
        if (DEBUG) Log.d(TAG, "tail finished; main now at ${main.currentPosition}ms of ${main.currentMediaItem?.mediaId}")
    }

    /** How far the tail is ahead of the main player (ms), averaged over the last [WINDOW_MS]. */
    private class Drift {
        private val times = ArrayDeque<Long>()
        private val diffs = ArrayDeque<Long>()

        fun add(diff: Long) {
            val now = android.os.SystemClock.uptimeMillis()
            times.addLast(now)
            diffs.addLast(diff)
            while (times.isNotEmpty() && now - times.first() > WINDOW_MS) {
                times.removeFirst()
                diffs.removeFirst()
            }
        }

        /** The average once the readings cover most of the window, else null. */
        fun mean(): Long? =
            if (times.size >= 4 && times.last() - times.first() >= WINDOW_MS * 3 / 4) diffs.sum() / diffs.size else null

        fun clear() {
            times.clear()
            diffs.clear()
        }
    }

    /** The song changed or was seeked by something other than the crossfade. */
    private fun gone(id: String) = interrupted || main.currentMediaItem?.mediaId != id || main.playbackState == Player.STATE_IDLE

    /** The tail follows the main player's play, pause and volume (its pause and play fades). */
    private fun mirror(t: ExoPlayer) {
        t.volume = main.volume
        if (t.playWhenReady != main.playWhenReady) t.playWhenReady = main.playWhenReady
    }

    private suspend fun fadeOut(t: ExoPlayer) {
        val from = t.volume
        val start = android.os.SystemClock.uptimeMillis()
        while (true) {
            val x = (android.os.SystemClock.uptimeMillis() - start) / ABORT_FADE_MS.toFloat()
            if (x >= 1f) break
            t.volume = from * (1f - SoundMath.fade(x.toDouble()))
            delay(12)
        }
        t.volume = 0f
    }

    private fun build(plan: ItemPlan): ExoPlayer {
        val processor = GainAudioProcessor { _, _ -> plan }
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(processor))
                    .setEnableFloatOutput(false)
                    .build()
        }
        return ExoPlayer.Builder(context, renderers)
            // Reads songs the same way as the main player, so songs from the YouTube page crossfade too.
            .setMediaSourceFactory(app.bobbee.music.online.Online.mediaSourceFactory(context))
            // No audio focus, headphone or wake-lock handling of its own: it only ever follows the main player.
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .setHandleAudioBecomingNoisy(false)
            .setWakeMode(C.WAKE_MODE_NONE)
            .build()
            // The same audio session, so the equalizer and loudness boost apply to both.
            .apply { audioSessionId = sessionId }
    }

    private fun release() {
        tail?.let { runCatching { it.release() } }
        tail = null
        movingOn = false
    }

    companion object {
        private const val TAG = "BobbeeCrossfade"
        private const val DEBUG = false

        /** The tail starts this long before the overlap, and not if there's less than [MIN_LEAD_MS] left to get in step. */
        const val LEAD_MS = 8_000L
        const val MIN_LEAD_MS = 3_500L

        /** How long the two players overlap on the same audio at the hand-over. */
        const val HANDOFF_MS = 120L

        /** The main player's ease-out is set this far ahead: audio is processed some way before it's heard. */
        const val COMMIT_AHEAD_MS = 1_500L

        const val IN_STEP_MS = 20L
        const val SLIP_MS = 50L
        const val JUMP_MS = 250L
        const val SEEK_AHEAD_MS = 120L
        /** Positions are averaged over this long before acting on them. */
        const val WINDOW_MS = 400L
        const val TICK_MS = 16L
        const val ABORT_FADE_MS = 250L
    }
}
