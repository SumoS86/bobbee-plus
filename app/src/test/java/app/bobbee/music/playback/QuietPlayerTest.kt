package app.bobbee.music.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The session's player in Bobbee+: a paused YouTube song's lost network kept from the session (QuietPlayer) on top of
 * the window over a long queue (WindowedPlayer). Both wrap each listener; a listener taken off must go from the player
 * underneath, and the session must hear both: the window's indexes and no quiet error.
 */
class QuietPlayerTest {
    /** [windows] windows of one period each, with uids "w<window>" and "p<period>" (as in SessionWindowTest). */
    private class Plain(private val windows: Int) : Timeline() {
        override fun getWindowCount() = windows
        override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window = window.apply {
            uid = "w$windowIndex"
            firstPeriodIndex = windowIndex
            lastPeriodIndex = windowIndex
        }
        override fun getPeriodCount() = windows
        override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean): Period = period.apply {
            uid = "p$periodIndex"
            windowIndex = periodIndex
        }
        override fun getIndexOfPeriod(uid: Any) = (uid as String).removePrefix("p").toIntOrNull()?.takeIf { it in 0 until periodCount } ?: C.INDEX_UNSET
        override fun getUidOfPeriod(periodIndex: Int): Any = "p$periodIndex"
    }

    /** A player with [count] songs, on [current], in [state], with [error]; it keeps the listeners it's given. */
    private class Fake(var count: Int, var current: Int) {
        var state = Player.STATE_READY
        var error: PlaybackException? = null
        val listeners = mutableListOf<Player.Listener>()
        val player = java.lang.reflect.Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, m, args ->
            when (m.name) {
                "getCurrentTimeline" -> Plain(count)
                "getMediaItemCount" -> count
                "getCurrentMediaItemIndex", "getCurrentPeriodIndex" -> current
                "getPlaybackState" -> state
                "getPlayerError" -> error
                "addListener" -> listeners.add(args[0] as Player.Listener).let { null }
                "removeListener" -> listeners.remove(args[0] as Player.Listener).let { null }
                "hashCode" -> 1
                "equals" -> false
                else -> when (m.returnType) { Int::class.java -> 0; Long::class.java -> 0L; Boolean::class.java -> false; else -> null }
            }
        } as Player
    }

    /** A playback error made without its constructor (which needs Android); only its identity matters here. */
    private fun error(): PlaybackException {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = f.get(null)
        return unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, PlaybackException::class.java) as PlaybackException
    }

    private class Heard : Player.Listener {
        val heard = mutableListOf<String>()
        override fun onPlayerError(error: PlaybackException) { heard += "error" }
        override fun onPlaybackStateChanged(playbackState: Int) { heard += "state $playbackState" }
        override fun onTimelineChanged(timeline: Timeline, reason: Int) { heard += "timeline ${timeline.windowCount}" }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            heard += "moved ${oldPosition.mediaItemIndex} to ${newPosition.mediaItemIndex}"
        }
    }

    private fun at(index: Int) = Player.PositionInfo(null, index, null, null, index, 0, 0, C.INDEX_UNSET, C.INDEX_UNSET)

    @Test fun `a listener taken off goes from the player underneath`() {
        val fake = Fake(count = 20_239, current = 0)
        val session = QuietPlayer(fake.player) { false }
        val a = Heard()
        val b = Heard()
        session.addListener(a)
        session.addListener(b)
        assertEquals(2, fake.listeners.size)
        session.removeListener(a)
        assertEquals(1, fake.listeners.size)
        session.removeListener(b)
        assertTrue(fake.listeners.isEmpty())
        // Taking off one that isn't there does nothing.
        session.removeListener(a)
        assertTrue(fake.listeners.isEmpty())
    }

    @Test fun `the session sees the window over a long queue through it`() {
        val fake = Fake(count = 20_239, current = 199)
        val session = QuietPlayer(fake.player) { false }
        assertEquals(300, session.mediaItemCount)
        assertEquals(199, session.currentMediaItemIndex)
        val heard = Heard()
        session.addListener(heard)
        fake.current = 200
        fake.listeners.single().onPositionDiscontinuity(at(199), at(200), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        // The window moved on a page: the session hears of the new part first, then the move in each part's terms.
        assertEquals(listOf("timeline 300", "moved 199 to 100"), heard.heard)
    }

    @Test fun `a new queue that leaves the old song far behind comes through it, the new part first`() {
        // Playing a short album while far down a whole library: the old song's place lies outside the new queue.
        val fake = Fake(count = 20_239, current = 370)
        val session = QuietPlayer(fake.player) { false }
        val heard = Heard()
        session.addListener(heard)
        fake.count = 6
        fake.current = 0
        fake.listeners.single().onTimelineChanged(Plain(6), Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
        fake.listeners.single().onPositionDiscontinuity(at(370), at(0), Player.DISCONTINUITY_REASON_REMOVE)
        assertEquals(listOf("timeline 6", "moved 299 to 0"), heard.heard)
    }

    @Test fun `random queue changes through it keep what the session hears within Media3's rules, as the window alone does`() {
        // SessionWindowFuzzTest's runs, with the quiet layer on top of the window.
        val problems = (1..300).flatMap { seed ->
            windowFuzz(seed, skipInside = false) { QuietPlayer(it) { false } } + windowFuzz(seed, skipInside = true) { QuietPlayer(it) { false } }
        }
        assertTrue("${problems.size} problems, first: ${problems.take(5).joinToString("\n")}", problems.isEmpty())
    }

    @Test fun `a quiet error is kept from the session, which sees the song paused, and any other error comes through`() {
        val fake = Fake(count = 3, current = 1)
        val quietOne = error()
        val session = QuietPlayer(fake.player) { it === quietOne }
        val heard = Heard()
        session.addListener(heard)
        val inner = fake.listeners.single()

        fake.state = Player.STATE_IDLE
        fake.error = quietOne
        inner.onPlayerError(quietOne)
        inner.onPlaybackStateChanged(Player.STATE_IDLE)
        assertNull(session.playerError)
        assertEquals(Player.STATE_BUFFERING, session.playbackState)
        assertEquals(listOf("state ${Player.STATE_BUFFERING}"), heard.heard)

        heard.heard.clear()
        val other = error()
        fake.error = other
        inner.onPlayerError(other)
        inner.onPlaybackStateChanged(Player.STATE_IDLE)
        assertSame(other, session.playerError)
        assertEquals(Player.STATE_IDLE, session.playbackState)
        assertEquals(listOf("error", "state ${Player.STATE_IDLE}"), heard.heard)
    }
}
