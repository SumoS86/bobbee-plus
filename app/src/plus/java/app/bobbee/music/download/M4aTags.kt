package app.bobbee.music.download

import app.bobbee.music.data.SongCopies
import app.bobbee.music.data.SongSave
import app.bobbee.music.data.TagsUnsafe
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagTextField
import org.jaudiotagger.tag.mp4.field.Mp4TagCoverField
import org.jaudiotagger.tag.mp4.field.Mp4TrackField
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Puts the tags into an M4A this phone has just made.
 *
 * First the way the tag editor does ([SongSave]), which refuses a file put together in any way it doesn't know. That's
 * right for a song someone already has. But a phone maker's own MP4 writer may make every file like that, and a new
 * download has no tags yet that could be lost. So then jaudiotagger writes straight into the file, and the song is
 * checked afterwards: it must sound the same as before, and say what was put in.
 */
internal object M4aTags {
    /**
     * Tags [file], a song fresh from the phone's MP4 writer. [fill] puts the tags in, and is called again for the second
     * way. [copies] are the copies to save in. [heard] is how the phone plays a file: its length and a fingerprint of its
     * sound.
     */
    fun write(file: File, copies: SongCopies, heard: (File) -> String, log: (String) -> Unit, fill: (Tag) -> Unit) {
        // The writer leaves boxes that keep other apps, or jaudiotagger, from reading the tags.
        Mp4Clean.blank(file)
        try {
            val song = SongSave.open(file)
            fill(song.tag)
            song.commit(copies)
            return
        } catch (e: Exception) {
            // The file is as it was. The log says which rule it was and how the file is put together, nothing about the song.
            val rule = if (e is TagsUnsafe) e.message else e.javaClass.name + " at " + e.stackTrace.firstOrNull()
            log("M4A from this phone's writer refused ($rule): ${outline(file)}")
        }
        try {
            plainly(file, heard, fill)
        } catch (e: Exception) {
            throw IOException("This phone made an M4A whose tags can't be saved safely. Try another format", e)
        }
        log("M4A tagged without the copy; it sounds the same and its tags read back")
    }

    private fun plainly(file: File, heard: (File) -> String, fill: (Tag) -> Unit) {
        val before = heard(file)
        val af = AudioFileIO.read(file)
        val tag = af.tagOrCreateAndSetDefault
        fill(tag)
        val wanted = said(tag)
        af.commit()
        if (heard(file) != before) throw IOException("The sound isn't the same after the tags went in")
        val now = AudioFileIO.read(file).tag?.let(::said).orEmpty()
        wanted.forEach { (id, value) -> if (now[id] != value) throw IOException("$id didn't come out right") }
    }

    /** What [tag] says, by item: its texts, its track numbers, or its cover's bytes. */
    private fun said(tag: Tag): Map<String, List<Any>> = tag.fields.asSequence().groupBy({ it.id }) { f ->
        when (f) {
            is Mp4TagCoverField -> f.data.toList()
            // Its text differs before and after it's written; the numbers don't.
            is Mp4TrackField -> f.trackNo.toInt() to f.trackTotal.toInt()
            // As it is once written: half of a broken emoji, say, turns into a question mark then.
            is TagTextField -> String(f.content.toByteArray())
            else -> f.rawContent.toList()
        }
    }

    private val holders = setOf("moov", "trak", "mdia", "minf", "stbl", "udta", "moof", "traf")

    /** How [file] is put together: each box's name and size, and the same of those inside it. Nothing the boxes say. */
    internal fun outline(file: File): String = runCatching {
        var left = MOST_BOXES
        RandomAccessFile(file, "r").use { f ->
            fun walk(from: Long, to: Long): String {
                val out = ArrayList<String>()
                var at = from
                while (at < to) {
                    if (left-- <= 0) { out += "more"; break }
                    if (to - at < 8) { out += "${to - at} bytes over"; break }
                    f.seek(at)
                    var size = f.readInt().toLong() and 0xffffffffL
                    val name = ByteArray(4).also { f.readFully(it) }
                    var head = 8
                    if (size == 1L && to - at >= 16) { size = f.readLong(); head = 16 }
                    if (size == 0L) size = to - at
                    val type = String(name, Charsets.ISO_8859_1)
                    val shown = if (type.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '©' || it == '-' || it == ' ' }) type else name.joinToString("", "0x") { "%02x".format(it) }
                    if (size < head || size > to - at) { out += "$shown $size, with ${to - at} left"; break }
                    out += "$shown $size" + (if (head == 16) " wide" else "") + if (type in holders) " [${walk(at + head, at + size)}]" else ""
                    at += size
                }
                return out.joinToString(", ")
            }
            walk(0, f.length())
        }
    }.getOrElse { "not readable (${it.javaClass.name})" }

    private const val MOST_BOXES = 150
}
