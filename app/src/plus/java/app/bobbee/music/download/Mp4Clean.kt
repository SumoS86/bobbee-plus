package app.bobbee.music.download

import java.io.File
import java.io.RandomAccessFile

/**
 * Takes out what a phone's own MP4 writer says about itself, so other apps can read the tags that go in next:
 * - moov/meta, from any Android: its version, in QuickTime's form. mutagen, which many tag editors on computers use,
 *   takes that for the song's tags and then finds none.
 * - moov/udta, from Samsung's: SDLN, smrd, and smta holding the phone model, which jaudiotagger fails on ("Unable to
 *   find next atom because identifier is invalid").
 *
 * Each is renamed to `free`, which makes it padding of the same size, so no offsets change.
 */
object Mp4Clean {
    fun blank(file: File) {
        RandomAccessFile(file, "rw").use { f ->
            val moov = find(f, 0, f.length(), "moov") ?: return
            for (type in listOf("udta", "meta")) {
                // As often as it's there: each is gone once it's renamed.
                while (true) {
                    val box = find(f, moov.first, moov.second, type) ?: break
                    f.seek(box.first - box.third + 4)
                    f.write("free".toByteArray())
                }
            }
        }
    }

    /** The body (start, end) of the first [type] box among the boxes in [from]..[to], and how long the head before it is. */
    private fun find(f: RandomAccessFile, from: Long, to: Long, type: String): Triple<Long, Long, Long>? {
        var pos = from
        val head = ByteArray(8)
        while (pos + 8 <= to) {
            f.seek(pos)
            f.readFully(head)
            var size = ((head[0].toLong() and 0xff) shl 24) or ((head[1].toLong() and 0xff) shl 16) or
                ((head[2].toLong() and 0xff) shl 8) or (head[3].toLong() and 0xff)
            var header = 8L
            if (size == 1L) { size = f.readLong(); header = 16 }
            if (size == 0L) size = to - pos
            if (size < header) return null
            if (String(head, 4, 4, Charsets.ISO_8859_1) == type) return Triple(pos + header, pos + size, header)
            pos += size
        }
        return null
    }
}
