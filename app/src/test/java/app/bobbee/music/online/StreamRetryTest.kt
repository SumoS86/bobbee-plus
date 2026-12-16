package app.bobbee.music.online

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** A song from the YouTube page waits for a lost network for as long as it takes; anything else gives up as before. */
class StreamRetryTest {
    // The player's HTTP errors need a DataSpec, which needs an android.net.Uri, which a plain JVM test can't make: they're
    // made here without their constructors, with only what StreamRetry reads: the class and the reason.
    private fun <T : Throwable> bare(type: Class<T>, reason: Int): T {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = f.get(null)
        @Suppress("UNCHECKED_CAST")
        val e = unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type) as T
        androidx.media3.datasource.DataSourceException::class.java.getDeclaredField("reason").apply { isAccessible = true }.setInt(e, reason)
        return e
    }
    private fun http(reason: Int) = bare(HttpDataSource.HttpDataSourceException::class.java, reason)
    private fun refused(code: Int = 403) = bare(HttpDataSource.InvalidResponseCodeException::class.java, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS).also {
        HttpDataSource.InvalidResponseCodeException::class.java.getDeclaredField("responseCode").apply { isAccessible = true }.setInt(it, code)
    }
    private val usual = { 1_000L }
    // Only a refusal asks whether its song's address may be looked up again.
    private val unasked: () -> Boolean = { throw AssertionError("only a refusal asks") }

    @Test fun `no network, a lost connection or a timeout is a network failure, however wrapped`() {
        assertTrue(StreamRetry.isNetwork(UnknownHostException("rr1---sn.googlevideo.com")))
        // The YouTube lookup's own failure, wrapped as Online.stream does.
        assertTrue(StreamRetry.isNetwork(IOException("Couldn't find the song's audio", UnknownHostException("www.youtube.com"))))
        assertTrue(StreamRetry.isNetwork(SocketException("Software caused connection abort")))
        assertTrue(StreamRetry.isNetwork(SocketTimeoutException("timeout")))
        // The player's own download, cut mid-song.
        assertTrue(StreamRetry.isNetwork(http(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)))
        assertTrue(StreamRetry.isNetwork(http(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)))
    }

    @Test fun `a refusal from the server isn't a network failure`() {
        assertFalse(StreamRetry.isNetwork(refused()))
        assertFalse(StreamRetry.isNetwork(IOException("Source error", refused())))
        assertFalse(StreamRetry.isNetwork(IOException("The YouTube page is off")))
        assertFalse(StreamRetry.isNetwork(IOException("No audio stream for abc")))
    }

    @Test fun `a song from the YouTube page waits for the network forever, a little longer each time`() {
        val lost = UnknownHostException("www.youtube.com")
        assertEquals(500L, StreamRetry.waitMs(true, lost, 1, lookUpAgain = unasked, usual = usual))
        assertEquals(1_000L, StreamRetry.waitMs(true, lost, 2, lookUpAgain = unasked, usual = usual))
        assertEquals(StreamRetry.MAX_WAIT_MS, StreamRetry.waitMs(true, lost, 6, lookUpAgain = unasked, usual = usual))
        assertEquals(StreamRetry.MAX_WAIT_MS, StreamRetry.waitMs(true, lost, 10_000, lookUpAgain = unasked, usual = usual))
        assertEquals(Int.MAX_VALUE, StreamRetry.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA))
    }

    @Test fun `paused, a song from the YouTube page stops trying until it's loaded again`() {
        val lost = UnknownHostException("www.youtube.com")
        // Given up at once, so a paused phone doesn't keep at it for hours (the player's hub loads it again later).
        assertEquals(C.TIME_UNSET, StreamRetry.waitMs(true, lost, 1, wanted = false, lookUpAgain = unasked, usual = usual))
        assertEquals(C.TIME_UNSET, StreamRetry.waitMs(true, lost, 40, wanted = false, lookUpAgain = unasked, usual = usual))
        // Anything else, paused or not, as before.
        assertEquals(1_000L, StreamRetry.waitMs(false, IOException("bad file"), 1, wanted = false, lookUpAgain = unasked, usual = usual))
        // A refused address is looked up again paused too (one look-up, no loop): only a lost network waits.
        assertEquals(0L, StreamRetry.waitMs(true, refused(403), 3, wanted = false, lookUpAgain = { true }, usual = usual))
    }

    @Test fun `a refused address on the YouTube page is looked up again once per song, however many tries came before`() {
        assertTrue(StreamRetry.isRefused(refused(403)))
        assertTrue(StreamRetry.isRefused(IOException("Source error", refused(410))))
        assertFalse(StreamRetry.isRefused(refused(404)))
        assertFalse(StreamRetry.isRefused(UnknownHostException("x")))
        val refusals = StreamRetry.Refusals()
        var now = 1_000_000L
        fun wait(error: Throwable, count: Int, id: String = "abc") =
            StreamRetry.waitMs(true, error, count, lookUpAgain = { refusals.lookUpAgain(id, now) }, usual = usual)
        // The phone changes network: the connection drops (the load's first failure), then the new address is
        // refused (its second). Looked up again at once all the same.
        assertEquals(500L, wait(SocketException("Connection reset"), 1))
        assertEquals(0L, wait(refused(403), 2))
        // The fresh address refused too, a minute later: given up, no loop. Pressing play again (a new load, counting
        // from 1) doesn't start another round inside the window either.
        now += 60_000
        assertEquals(C.TIME_UNSET, wait(refused(403), 3))
        assertEquals(C.TIME_UNSET, wait(refused(410), 1))
        // Another song has its own look-up, even after an outage that ran its load's count up.
        assertEquals(0L, wait(refused(410), 40, id = "xyz"))
        assertEquals(C.TIME_UNSET, wait(refused(410), 41, id = "xyz"))
        // Once the window is over, the first song gets one more.
        now += StreamRetry.REFUSED_WINDOW_MS
        assertEquals(0L, wait(refused(403), 7))
        assertEquals(C.TIME_UNSET, wait(refused(403), 8))
    }

    @Test fun `a refused address is forgotten every time, given up or not, so Retry or a replay looks it up afresh`() {
        assertEquals(StreamRetry.After.FORGET, StreamRetry.after(true, refused(403), 0L))
        assertEquals(StreamRetry.After.FORGET, StreamRetry.after(true, refused(410), C.TIME_UNSET))
        assertEquals(StreamRetry.After.FORGET, StreamRetry.after(true, IOException("Source error", refused(403)), C.TIME_UNSET))
        // A lost network: noted while it keeps trying; given up while paused, the song is to be loaded again later.
        assertEquals(StreamRetry.After.OFFLINE, StreamRetry.after(true, UnknownHostException("x"), 500L))
        assertEquals(StreamRetry.After.GAVE_UP, StreamRetry.after(true, UnknownHostException("x"), C.TIME_UNSET))
        assertEquals(StreamRetry.After.GAVE_UP, StreamRetry.after(true, http(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED), C.TIME_UNSET))
        // Nothing for any other failure, or for anything not from the YouTube page.
        assertEquals(StreamRetry.After.NOTHING, StreamRetry.after(true, refused(404), C.TIME_UNSET))
        assertEquals(StreamRetry.After.NOTHING, StreamRetry.after(false, refused(403), C.TIME_UNSET))
        assertEquals(StreamRetry.After.NOTHING, StreamRetry.after(false, UnknownHostException("x"), C.TIME_UNSET))
    }

    @Test fun `the songs refused long ago are let go of`() {
        val refusals = StreamRetry.Refusals(windowMs = 1_000)
        for (i in 0 until 40) assertTrue(refusals.lookUpAgain("old$i", i.toLong()))
        // Each still gets its own window, kept or not.
        assertTrue(refusals.lookUpAgain("old0", 5_000))
        assertTrue(refusals.lookUpAgain("new", 5_000))
        assertFalse(refusals.lookUpAgain("new", 5_500))
    }

    @Test fun `anything else is tried a few times, then given up`() {
        // Another refusal on the YouTube page (404, say), a refusal of something not from it, and a file that can't be read.
        for ((online, error) in listOf(true to refused(404), false to refused(403), false to IOException("bad file"), false to UnknownHostException("x"))) {
            for (n in 1..StreamRetry.TRIES) assertEquals(1_000L, StreamRetry.waitMs(online, error, n, lookUpAgain = unasked, usual = usual))
            assertEquals(C.TIME_UNSET, StreamRetry.waitMs(online, error, StreamRetry.TRIES + 1, lookUpAgain = unasked, usual = usual))
        }
    }

    @Test fun aPausedLoadKeepsTryingOnlyWhileANetworkThatJustCameSettles() {
        assertTrue(StreamRetry.keepsTrying(wanted = true, now = 50_000, settlingUntil = 0))
        // Paused: given up at once, unless a network came back for it a moment ago.
        assertFalse(StreamRetry.keepsTrying(wanted = false, now = 50_000, settlingUntil = 0))
        assertTrue(StreamRetry.keepsTrying(wanted = false, now = 50_000, settlingUntil = 50_000 + StreamRetry.SETTLE_MS))
        assertFalse(StreamRetry.keepsTrying(wanted = false, now = 60_000, settlingUntil = 60_000))
    }

    @Test fun aLoadGaveUpOnlyIfItWontBeTriedAgainForWantOfANetwork() {
        assertTrue(StreamRetry.gaveUp(online = true, UnknownHostException("x"), wasCanceled = true))
        // Still trying (playing, or settling), or failed for another reason, or not from the YouTube page: no.
        assertFalse(StreamRetry.gaveUp(online = true, UnknownHostException("x"), wasCanceled = false))
        assertFalse(StreamRetry.gaveUp(online = true, refused(403), wasCanceled = true))
        assertFalse(StreamRetry.gaveUp(online = false, UnknownHostException("x"), wasCanceled = true))
    }
}
