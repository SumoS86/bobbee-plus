package app.bobbee.music.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin

/** The MP3 encoder's wiring of jump3r (pure Java, so it runs here as on the phone), and the FLAC header. */
class TranscodeTest {
    private fun sine(seconds: Int, rate: Int, channels: Int): ShortArray {
        val frames = seconds * rate
        return ShortArray(frames * channels) { i -> (sin(2 * PI * 440 * (i / channels) / rate) * 12_000).toInt().toShort() }
    }

    private fun encode(kbps: Int, rate: Int = 44_100, channels: Int = 2, seconds: Int = 3): ByteArray {
        val enc = Mp3Encoder(rate, channels, kbps)
        val pcm = sine(seconds, rate, channels)
        val out = ByteArrayOutputStream()
        // In pieces, as the decoder hands them over.
        var at = 0
        while (at < pcm.size) {
            val n = minOf(4_096 * channels, pcm.size - at)
            out.write(enc.encode(pcm.copyOfRange(at, at + n), n))
            at += n
        }
        out.write(enc.finish())
        return out.toByteArray()
    }

    /** MPEG-1 Layer III bitrates by index. */
    private val rates = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)

    @Test fun eachBitrateMakesConstantBitrateMp3OfTheRightSize() {
        for (kbps in DownloadFormat.mp3Rates) {
            val mp3 = encode(kbps)
            // No ID3 tag and no Info frame: it starts with a frame header. 0xFFFB = MPEG-1, Layer III, no CRC.
            assertEquals("$kbps: sync", 0xFF, mp3[0].toInt() and 0xFF)
            assertEquals("$kbps: MPEG-1 Layer III", 0xFB, mp3[1].toInt() and 0xFF)
            assertEquals("$kbps: bitrate in the header", kbps, rates[(mp3[2].toInt() and 0xF0) ushr 4])
            assertEquals("$kbps: 44.1 kHz", 0, (mp3[2].toInt() and 0x0C) ushr 2)
            // Three seconds at a constant rate, give or take the encoder's start and end.
            val expected = kbps * 1000 / 8 * 3
            assertTrue("$kbps: ${mp3.size} bytes, expected about $expected", mp3.size in (expected * 0.95).toInt()..(expected * 1.08).toInt())
        }
    }

    @Test fun monoAnd48kWork() {
        val mp3 = encode(128, rate = 48_000, channels = 1, seconds = 2)
        assertEquals(0xFB, mp3[1].toInt() and 0xFF)
        assertEquals("48 kHz", 1, (mp3[2].toInt() and 0x0C) ushr 2)
        assertEquals("mono", 3, (mp3[3].toInt() and 0xC0) ushr 6)
    }

    @Test fun flacHeaderKeepsStreamInfoAndMarksItLast() {
        val streamInfo = ByteArray(34) { (it + 1).toByte() }
        val block = byteArrayOf(0x00, 0x00, 0x00, 34) + streamInfo
        val vorbis = byteArrayOf(0x04, 0x00, 0x00, 0x02, 1, 2)
        val withMarker = Transcode.flacHeader("fLaC".toByteArray() + block + vorbis)
        val without = Transcode.flacHeader(block)
        val expected = "fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0x00, 0x00, 34) + streamInfo
        assertArrayEquals(expected, withMarker)
        assertArrayEquals(expected, without)
    }
}
