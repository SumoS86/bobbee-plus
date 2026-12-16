package app.bobbee.music.online

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * How the players try again when loading a song fails.
 *
 * A song from the YouTube page that lost the network keeps trying, every few seconds, for as long as it takes: the
 * player waits where it was (buffering) and carries on by itself once the network is back. The player's hub pauses it
 * if the wait gets long. Paused (by anyone), it stops trying: the load gives up at once, the player keeps its place,
 * and the hub loads it again when a network comes back or play is pressed, so a paused phone doesn't keep at it for
 * hours. Loaded again for a network that has just come, it keeps trying for a few seconds first (see [settling]). If YouTube refuses the song's stream address (403 or 410: it
 * expired early, or the phone's address changed), the address is looked up afresh and tried once more: once per song
 * every few minutes (see [Refusals]), however many times the load had failed before. Anything else (a file, say) is
 * tried a few times and then given up, as before.
 */
@UnstableApi
object StreamRetry : LoadErrorHandlingPolicy {
    /** How many times a load that isn't waiting for the network is tried again before it fails (media3's own number). */
    const val TRIES = DefaultLoadErrorHandlingPolicy.DEFAULT_MIN_LOADABLE_RETRY_COUNT
    /** The longest wait between tries while waiting for the network. */
    const val MAX_WAIT_MS = 3_000L
    /** How long after a song's refused address was looked up again a refusal of the fresh one is given up. */
    const val REFUSED_WINDOW_MS = 5 * 60_000L

    private val usual = DefaultLoadErrorHandlingPolicy()
    private val refusals = Refusals()

    /** Whether the player wants to play (it isn't paused); the player's hub keeps it. */
    @Volatile var wanted = true

    /** How long a paused song's load keeps trying after a network comes back for it (see [settling]). */
    const val SETTLE_MS = 10_000L

    // Until when (uptime) a paused song's load keeps trying as if wanted (see settling).
    @Volatile private var settlingUntil = 0L

    /**
     * A network has just come back for a paused song, which is being loaded again: for [SETTLE_MS] its load keeps
     * trying as if it were playing, rather than giving up at the first failure. A network that has only just come can
     * fail a first try: a VPN's new network takes over from its old one, whose connections are then cut.
     */
    fun settling() {
        settlingUntil = android.os.SystemClock.uptimeMillis() + SETTLE_MS
    }

    /** Whether a load that failed for want of a network keeps trying [now]: wanted, or settling until [settlingUntil]. */
    internal fun keepsTrying(wanted: Boolean, now: Long, settlingUntil: Long) = wanted || now < settlingUntil

    // When (uptime) each song from the YouTube page last failed to load for want of a network, by video.
    private val offline = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * When (uptime) [videoId] last failed to load for want of a network; 0 if never. Each song its own: another song's
     * failure (loading ahead, say) says nothing about this one.
     */
    fun offlineAt(videoId: String): Long = offline[videoId] ?: 0L

    /**
     * Whether a load that won't be tried again ([wasCanceled], as the player's load events say) gave up for want of a
     * network while paused (see [After.GAVE_UP]). Each player hears only its own loads' events, so the hub keeps its
     * own player's give-ups this way, not the crossfade's tail player's (see PlayerHub.gaveUp).
     */
    fun gaveUp(online: Boolean, error: Throwable, wasCanceled: Boolean): Boolean =
        wasCanceled && after(online, error, C.TIME_UNSET) == After.GAVE_UP

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ) = usual.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val uri = loadErrorInfo.loadEventInfo.dataSpec.uri
        val online = uri.scheme == Online.SCHEME
        val error = loadErrorInfo.exception
        val videoId = uri.lastPathSegment
        val lookUpAgain = { videoId != null && refusals.lookUpAgain(videoId, android.os.SystemClock.elapsedRealtime()) }
        val trying = keepsTrying(wanted, android.os.SystemClock.uptimeMillis(), settlingUntil)
        val wait = waitMs(online, error, loadErrorInfo.errorCount, trying, lookUpAgain) { usual.getRetryDelayMsFor(loadErrorInfo) }
        if (videoId != null) when (after(online, error, wait)) {
            // A lost network, still trying or given up while paused (the player's hub hears of a give-up from its own
            // player: see gaveUp).
            After.OFFLINE, After.GAVE_UP -> {
                val now = android.os.SystemClock.uptimeMillis()
                offline[videoId] = now
                if (offline.size > 32) offline.values.removeIf { now - it > 60_000 }
            }
            After.FORGET -> YouTube.forgetStream(videoId)
            After.NOTHING -> Unit
        }
        return wait
    }

    /** What a failed load leaves to do besides waiting [wait] (see [after]). */
    internal enum class After { NOTHING, OFFLINE, FORGET, GAVE_UP }

    /**
     * What an [online] song's failed load leaves to do, given its [wait]: a lost network is noted ([After.OFFLINE]), or,
     * given up while paused, the song is to be loaded again later ([After.GAVE_UP]); a refused address is forgotten
     * every time ([After.FORGET]), given up or not, so the next try, Retry or replay looks it up afresh ([Refusals]
     * still allows the player only one look-up of its own every few minutes).
     */
    internal fun after(online: Boolean, error: Throwable, wait: Long): After = when {
        !online -> After.NOTHING
        isRefused(error) -> After.FORGET
        isNetwork(error) -> if (wait == C.TIME_UNSET) After.GAVE_UP else After.OFFLINE
        else -> After.NOTHING
    }

    /** Never fails a load by count alone: [getRetryDelayMsFor] decides when to give up. */
    override fun getMinimumLoadableRetryCount(dataType: Int) = Int.MAX_VALUE

    /**
     * How long to wait before trying the [errorCount]th failure of a load again, or [C.TIME_UNSET] to give up: forever
     * for an [online] song that lost the network while [wanted], a little longer each time up to [MAX_WAIT_MS] (paused,
     * not at all); at once for one whose address was refused, if [lookUpAgain] allows it (see [Refusals]); otherwise
     * [TRIES] times as [usual] would.
     */
    internal fun waitMs(
        online: Boolean, error: Throwable, errorCount: Int, wanted: Boolean = true, lookUpAgain: () -> Boolean, usual: () -> Long,
    ): Long = when {
        online && isNetwork(error) -> if (wanted) minOf(errorCount * 500L, MAX_WAIT_MS) else C.TIME_UNSET
        // YouTube refused the stream's address: once more at once, with a fresh one; refused again, it's given up.
        // Not counted by errorCount: that counts every failure of the load, lost connections too, so a refusal after
        // a dropped connection (the phone changing network, say) would be given up without a fresh address.
        online && isRefused(error) -> if (lookUpAgain()) 0L else C.TIME_UNSET
        errorCount > TRIES -> C.TIME_UNSET
        else -> usual()
    }

    /**
     * Which songs' refused addresses were looked up again lately. Each song gets one fresh look-up per [windowMs], so a
     * refusal can't loop, and one song's refusal doesn't count against the next song.
     */
    internal class Refusals(private val windowMs: Long = REFUSED_WINDOW_MS) {
        private val lookedUpAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

        /** Whether [videoId]'s address may be looked up again [now] (elapsed realtime); if so, that's noted. */
        fun lookUpAgain(videoId: String, now: Long): Boolean {
            var again = false
            lookedUpAt.compute(videoId) { _, at -> if (at == null || now - at >= windowMs) now.also { again = true } else at }
            if (lookedUpAt.size > 32) lookedUpAt.values.removeIf { now - it >= windowMs }
            return again
        }
    }

    /** Whether [error] is the stream's server refusing its address: 403 (forbidden) or 410 (gone). */
    internal fun isRefused(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(12).any {
        it is HttpDataSource.InvalidResponseCodeException && (it.responseCode == 403 || it.responseCode == 410)
    }

    /**
     * Whether [error] means there's no way through to the server (no network, no name lookup, a connection cut or timed
     * out), rather than the server answering with a refusal.
     */
    internal fun isNetwork(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(12).any { e ->
        when (e) {
            is HttpDataSource.InvalidResponseCodeException -> false
            is HttpDataSource.HttpDataSourceException -> e.reason == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                e.reason == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            else -> e is java.net.UnknownHostException || e is java.net.SocketException || e is java.net.SocketTimeoutException
        }
    }
}
