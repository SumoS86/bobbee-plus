package app.bobbee.music.download

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * Writes the tags of an Ogg Opus file (jaudiotagger can't), by swapping its OpusTags packet for a new one. The
 * Opus-in-Ogg rules make this simple: the OpusHead packet is alone on the first page, OpusTags starts the second, and
 * audio starts on a fresh page after it, so only the tags pages are rebuilt and the audio pages are renumbered.
 * Pure (no Android), so it's unit-tested.
 */
object OggOpusTags {
    class Picture(val data: ByteArray, val mime: String, val width: Int, val height: Int)

    /**
     * Writes [src] to [dst] with new tags, a page at a time: an hour-long download is tens of megabytes, and reading it
     * whole (with the copies made on the way) ran out of memory with two downloads at once.
     */
    fun write(src: java.io.File, dst: java.io.File, comments: List<Pair<String, String>>, picture: Picture?) {
        src.inputStream().buffered(1 shl 16).use { input ->
            dst.outputStream().buffered(1 shl 16).use { output -> write(input, output, comments, picture) }
        }
    }

    /** [write], in memory (for tests). */
    fun write(file: ByteArray, comments: List<Pair<String, String>>, picture: Picture?): ByteArray =
        ByteArrayOutputStream(file.size + (picture?.data?.size ?: 0) * 2).also { write(file.inputStream(), it, comments, picture) }.toByteArray()

    /**
     * Copies an Ogg Opus stream from [input] to [output], with its OpusTags packet swapped for one with [comments] and
     * [picture]. Only one page is held at a time; the audio pages after the tags are renumbered as they pass.
     */
    fun write(input: java.io.InputStream, output: java.io.OutputStream, comments: List<Pair<String, String>>, picture: Picture?) {
        val head = readPage(input)
        require(head != null && head.body.startsWith("OpusHead")) { "Not an Ogg Opus file" }
        output.write(head.raw)
        // The tags pages run from page 1 until one ends a packet (its last lacing value is under 255).
        while (true) {
            val p = readPage(input) ?: throw IllegalArgumentException("Unterminated OpusTags packet")
            if (p.laces.isNotEmpty() && p.laces.last() != 255) break
        }
        val tagPages = paginate(tagsPacket(comments, picture), head.serial, firstSeq = 1)
        tagPages.forEach { output.write(it) }
        var seq = 1 + tagPages.size
        while (true) {
            val p = readPage(input) ?: break
            output.write(p.withSeq(seq++))
        }
    }

    /** The comments [file] carries, for checking. */
    fun read(file: ByteArray): List<Pair<String, String>> {
        val input = file.inputStream()
        readPage(input)
        val packet = ByteArrayOutputStream()
        while (true) {
            val p = readPage(input) ?: break
            packet.write(p.body)
            if (p.laces.isNotEmpty() && p.laces.last() != 255) break
        }
        val b = ByteBuffer.wrap(packet.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        b.position(8)
        val vendor = b.int
        b.position(b.position() + vendor)
        return List(b.int) {
            val bytes = ByteArray(b.int).also { b.get(it) }
            String(bytes, Charsets.UTF_8).split("=", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        }
    }

    private class Page(val raw: ByteArray, val serial: Int, val laces: IntArray, val headLen: Int) {
        val body: ByteArray get() = raw.copyOfRange(headLen, raw.size)

        /** This page renumbered [seq], with its CRC worked out again (in place: the page isn't needed after). */
        fun withSeq(seq: Int): ByteArray {
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).putInt(18, seq).putInt(22, 0)
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).putInt(22, crc(raw))
            return raw
        }
    }

    private fun ByteArray.startsWith(s: String) = size >= s.length && s.indices.all { this[it] == s[it].code.toByte() }

    /** Reads up to [len] bytes into [b] at [off], stopping early only at the end; returns how many. (InputStream.readNBytes is Android 13+.) */
    private fun readUpTo(input: java.io.InputStream, b: ByteArray, off: Int, len: Int): Int {
        var n = 0
        while (n < len) {
            val r = input.read(b, off + n, len - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    /** The next page from [input], or null at its end. */
    private fun readPage(input: java.io.InputStream): Page? {
        val header = ByteArray(27)
        val got = readUpTo(input, header, 0, 27)
        if (got == 0) return null
        require(got == 27 && header.startsWith("OggS")) { "Bad Ogg page" }
        val n = header[26].toInt() and 0xff
        val lacing = ByteArray(n)
        require(readUpTo(input, lacing, 0, n) == n) { "Cut-off Ogg page" }
        val laces = IntArray(n) { lacing[it].toInt() and 0xff }
        val bodyLen = laces.sum()
        val raw = ByteArray(27 + n + bodyLen)
        header.copyInto(raw)
        lacing.copyInto(raw, 27)
        require(readUpTo(input, raw, 27 + n, bodyLen) == bodyLen) { "Cut-off Ogg page" }
        return Page(raw, ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(14), laces, 27 + n)
    }

    private fun tagsPacket(comments: List<Pair<String, String>>, picture: Picture?): ByteArray {
        val all = comments.filter { it.second.isNotEmpty() }.map { "${it.first}=${it.second}" } +
            listOfNotNull(picture?.let { "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(flacPicture(it)) })
        val out = ByteArrayOutputStream()
        fun le32(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        out.write("OpusTags".toByteArray())
        val vendor = "Bobbee+".toByteArray()
        le32(vendor.size); out.write(vendor)
        le32(all.size)
        all.forEach { val b = it.toByteArray(Charsets.UTF_8); le32(b.size); out.write(b) }
        return out.toByteArray()
    }

    /** A FLAC picture block (front cover), the form Vorbis comments carry cover art in. */
    private fun flacPicture(p: Picture): ByteArray {
        val mime = p.mime.toByteArray()
        return ByteBuffer.allocate(32 + mime.size + p.data.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(3).putInt(mime.size).put(mime).putInt(0)
            .putInt(p.width).putInt(p.height).putInt(24).putInt(0)
            .putInt(p.data.size).put(p.data).array()
    }

    /** [packet] as header pages (granule 0 where it ends, "none" before), continued across pages as needed. */
    private fun paginate(packet: ByteArray, serial: Int, firstSeq: Int): List<ByteArray> {
        val laces = ArrayList<Int>().apply {
            repeat(packet.size / 255) { add(255) }
            add(packet.size % 255)
        }
        val pages = ArrayList<ByteArray>()
        var lace = 0
        var offset = 0
        while (lace < laces.size) {
            val chunk = laces.subList(lace, minOf(lace + 255, laces.size))
            val bodyLen = chunk.sum()
            val ends = lace + chunk.size == laces.size
            val page = ByteBuffer.allocate(27 + chunk.size + bodyLen).order(ByteOrder.LITTLE_ENDIAN)
            page.put("OggS".toByteArray()).put(0).put(if (lace > 0) 1 else 0)
                .putLong(if (ends) 0L else -1L).putInt(serial).putInt(firstSeq + pages.size).putInt(0)
                .put(chunk.size.toByte())
            chunk.forEach { page.put(it.toByte()) }
            page.put(packet, offset, bodyLen)
            val bytes = page.array()
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(22, crc(bytes))
            pages += bytes
            offset += bodyLen
            lace += chunk.size
        }
        return pages
    }

    private val CRC_TABLE = IntArray(256) { i ->
        var r = i shl 24
        repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04c11db7 else r shl 1 }
        r
    }

    /** Ogg's CRC-32 (unreflected, polynomial 0x04c11db7), over a page whose CRC field is zero. */
    private fun crc(page: ByteArray): Int {
        var c = 0
        for (i in page.indices) {
            val b = if (i in 22..25) 0 else page[i].toInt() and 0xff
            c = (c shl 8) xor CRC_TABLE[((c ushr 24) xor b) and 0xff]
        }
        return c
    }
}
