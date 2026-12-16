package app.bobbee.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every way of playing (a queue tap, headphones plugged back in, a media key, the widget) comes through
 * onPlayWhenReadyChanged to loadAgain, which asks [reloadFor] what to do.
 */
class ReloadTest {
    @Test fun `play while stopped with a song there prepares it`() {
        assertEquals(Reload.PREPARE, reloadFor(items = 3, idle = true, gaveUp = false, online = true))
        // Stopped after the given-up load's error came out: prepared, not sought, with a network or without.
        assertEquals(Reload.PREPARE, reloadFor(items = 3, idle = true, gaveUp = true, online = true))
        assertEquals(Reload.PREPARE, reloadFor(items = 3, idle = true, gaveUp = true, online = false))
    }

    @Test fun `play with a load that gave up while paused seeks to drop its error`() {
        assertEquals(Reload.SEEK, reloadFor(items = 1, idle = false, gaveUp = true, online = true))
    }

    @Test fun `play with a load that gave up, still without a network, plays what's loaded first`() {
        // A seek would throw the loaded audio away; the error comes out when it runs out, and then it's prepared.
        assertEquals(Reload.NOTHING, reloadFor(items = 1, idle = false, gaveUp = true, online = false))
    }

    @Test fun `a song loading or loaded already, or no song at all, is left alone`() {
        assertEquals(Reload.NOTHING, reloadFor(items = 3, idle = false, gaveUp = false, online = true))
        assertEquals(Reload.NOTHING, reloadFor(items = 0, idle = true, gaveUp = false, online = true))
        assertEquals(Reload.NOTHING, reloadFor(items = 0, idle = false, gaveUp = true, online = true))
    }

    @Test fun `give-ups stand only for the current song and the songs loaded ahead of it`() {
        // A song gave up and was skipped away from: its load is gone, so coming back to it loads it afresh, unsought.
        assertEquals(setOf("b", "c", "d"), keepGiveUps("b", listOf("c", "d"), outgoing = "a"))
        // Back from it to the song before: it's next again, but the player let its load go.
        assertFalse("b" in keepGiveUps("a", listOf("b", "c"), outgoing = "b"))
        // A skip (or a run-on) into the song loaded ahead keeps that load, given up or not: it's sought to load again.
        assertTrue("b" in keepGiveUps("b", listOf("c"), outgoing = "a"))
        // Repeat one, or the same song twice: the next load is the same song's.
        assertTrue("a" in keepGiveUps("a", listOf("a"), outgoing = "a"))
        // Short songs: the one after next may be loading already.
        assertTrue("d" in keepGiveUps("b", listOf("c", "d"), outgoing = "a"))
        // Nothing playing from the YouTube page, nothing ahead: nothing stands.
        assertEquals(emptySet<String>(), keepGiveUps(null, emptyList(), outgoing = "a"))
    }

    @Test fun `a network that failed the song counts only once a network has come since, so Play plays what's loaded first`() {
        assertTrue(reloadOnline(hasNetwork = true, failedAt = 0L, networkSince = 0L))
        assertFalse(reloadOnline(hasNetwork = false, failedAt = 0L, networkSince = 0L))
        // There all along, but it failed the song (a VPN's tunnel reconnecting, Wi-Fi without internet): not yet,
        // however long ago that was.
        assertFalse(reloadOnline(hasNetwork = true, failedAt = 45_000, networkSince = 10_000))
        // A network came (a new one, unblocked, or found to reach the internet) after the failure.
        assertTrue(reloadOnline(hasNetwork = true, failedAt = 45_000, networkSince = 46_000))
    }

    @Test fun `a network that came just before the failure still counts, as when a VPN moves to it and the old one goes`() {
        assertEquals(2_000L, NETWORK_GRACE_MS)
        // The new network came a second before the load was cut by the old one going.
        assertTrue(reloadOnline(hasNetwork = true, failedAt = 45_000, networkSince = 44_000))
        assertTrue(reloadOnline(hasNetwork = true, failedAt = 45_000, networkSince = 43_001))
        // Two seconds or more before, it was there all along as far as the failure goes.
        assertFalse(reloadOnline(hasNetwork = true, failedAt = 45_000, networkSince = 43_000))
        assertFalse(reloadOnline(hasNetwork = true, failedAt = 45_000, networkSince = 30_000))
        // Still nothing without a network.
        assertFalse(reloadOnline(hasNetwork = false, failedAt = 45_000, networkSince = 44_000))
    }
}
