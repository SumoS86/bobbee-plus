package app.bobbee.music.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OggOpusTagsTest {
    /** A tiny Ogg Opus-shaped stream: head page, a tags page, then two "audio" pages. */
    private fun page(seq: Int, type: Int, granule: Long, body: ByteArray): ByteArray {
        val laces = ArrayList<Int>().apply { repeat(body.size / 255) { add(255) }; add(body.size % 255) }
        val b = ByteBuffer.allocate(27 + laces.size + body.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("OggS".toByteArray()).put(0).put(type.toByte()).putLong(granule).putInt(77).putInt(seq).putInt(0).put(laces.size.toByte())
        laces.forEach { b.put(it.toByte()) }
        b.put(body)
        return b.array()
    }

    private fun sample(): ByteArray {
        val tags = ByteArrayOutputStream().apply {
            write("OpusTags".toByteArray()); write(byteArrayOf(3, 0, 0, 0)); write("lib".toByteArray()); write(byteArrayOf(0, 0, 0, 0))
        }.toByteArray()
        return page(0, 2, 0, "OpusHead".toByteArray() + ByteArray(11)) + page(1, 0, 0, tags) +
            page(2, 0, 960, ByteArray(100) { 1 }) + page(3, 4, 1920, ByteArray(50) { 2 })
    }

    /** Written from file to file, a page at a time, it comes out the same as in memory. */
    @Test fun streamingGivesTheSameFile() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val src = java.io.File(dir, "in.opus").apply { writeBytes(sample()) }
            val dst = java.io.File(dir, "out.opus")
            val tags = listOf("TITLE" to "Song", "ARTIST" to "Band")
            val pic = OggOpusTags.Picture(ByteArray(70_000) { (it % 13).toByte() }, "image/jpeg", 8, 8)
            OggOpusTags.write(src, dst, tags, pic)
            assertArrayEquals(OggOpusTags.write(sample(), tags, pic), dst.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun roundTripWithBigPicture() {
        val pic = ByteArray(300_000) { (it % 251).toByte() }
        val out = OggOpusTags.write(sample(), listOf("TITLE" to "Song", "ARTIST" to "Band", "ALBUM" to ""), OggOpusTags.Picture(pic, "image/jpeg", 10, 10))
        val read = OggOpusTags.read(out).toMap()
        assertEquals("Song", read["TITLE"])
        assertEquals("Band", read["ARTIST"])
        assertTrue("empty fields are left out", "ALBUM" !in read)
        val block = java.util.Base64.getDecoder().decode(read["METADATA_BLOCK_PICTURE"])
        assertArrayEquals(pic, block.copyOfRange(block.size - pic.size, block.size))
        // The audio is still there, at the end, with page numbers carrying on.
        assertArrayEquals(ByteArray(50) { 2 }, out.copyOfRange(out.size - 50, out.size))
        var pos = 0; var expect = 0
        while (pos < out.size) {
            val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(expect++, bb.getInt(pos + 18))
            val n = out[pos + 26].toInt() and 0xff
            pos += 27 + n + (0 until n).sumOf { out[pos + 27 + it].toInt() and 0xff }
        }
        assertTrue(expect > 4)
    }
}
