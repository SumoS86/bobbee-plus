package app.bobbee.music.online

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

/** A song from the YouTube page that can't connect says so on its first read, the same failure, so the place is kept. */
class FailOnReadTest {
    // A DataSpec needs an android.net.Uri, which a plain JVM test can't make: made here without its constructor.
    private val spec: DataSpec = run {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = f.get(null)
        unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, DataSpec::class.java) as DataSpec
    }

    private class Upstream(var failure: IOException? = null) : DataSource {
        var opens = 0
        var closes = 0
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long {
            opens++
            failure?.let { throw it }
            return 1_000L
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = length.also { buffer.fill(7, offset, offset + length) }
        override fun getUri(): Uri? = null
        override fun getResponseHeaders(): Map<String, List<String>> = mapOf("ETag" to listOf("x"))
        override fun close() {
            closes++
        }
    }

    @Test fun `a failed connection opens, then the same failure comes out of the first read`() {
        val lost = UnknownHostException("rr1---sn.googlevideo.com")
        val up = Upstream(lost)
        val source = FailOnRead(up) { true }
        assertEquals(C.LENGTH_UNSET.toLong(), source.open(spec))
        assertTrue(source.responseHeaders.isEmpty())
        try {
            source.read(ByteArray(8), 0, 8)
            fail("the first read reports the failure")
        } catch (e: IOException) {
            assertSame(lost, e)
        }
        source.close()
        assertEquals(1, up.closes)
    }

    @Test fun `once the connection works again, it reads as usual`() {
        val up = Upstream(UnknownHostException("www.youtube.com"))
        val source = FailOnRead(up) { true }
        source.open(spec)
        source.close()
        up.failure = null
        assertEquals(1_000L, source.open(spec))
        val buffer = ByteArray(4)
        assertEquals(4, source.read(buffer, 0, 4))
        assertEquals(7.toByte(), buffer[3])
        assertEquals(listOf("x"), source.responseHeaders["ETag"])
        assertEquals(2, up.opens)
    }

    @Test fun `other sources still fail as they open`() {
        val missing = java.io.FileNotFoundException("/sdcard/Music/gone.flac")
        val source = FailOnRead(Upstream(missing)) { false }
        try {
            source.open(spec)
            fail("a file that isn't there fails at once")
        } catch (e: IOException) {
            assertSame(missing, e)
        }
    }
}
