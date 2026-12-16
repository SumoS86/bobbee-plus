package app.bobbee.music.download

import app.bobbee.music.data.M4aFiles
import app.bobbee.music.data.SongCopies
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagCoverField
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.random.Random

/** A song this phone has just made gets its tags, whether or not the careful way knows how the phone put it together. */
class M4aTagsTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "fresh-${System.nanoTime()}").apply { mkdirs() }
    private val song = File(dir, "7.m4a")
    private val log = ArrayList<String>()
    private val cover = byteArrayOf(-1, -40, -1, -32) + Random(3).nextBytes(60_000)
    private val lyrics = "First line\nSecond line, 滝 and ü\n".repeat(40)

    init { Logger.getLogger("org.jaudiotagger").level = Level.OFF }

    @After fun tidy() { dir.deleteRecursively() }

    private fun fill(tag: Tag) {
        tag.setField(FieldKey.TITLE, "Flower Duet 🌸")
        tag.setField(FieldKey.ARTIST, "Clara Schumann, Nellie Melba")
        tag.setField(FieldKey.YEAR, "1902-05-01")
        tag.setField(FieldKey.TRACK, "3")
        tag.setField(FieldKey.TRACK_TOTAL, "12")
        tag.setField(FieldKey.LYRICS, lyrics)
        tag.setField(Mp4TagCoverField(cover))
    }

    /** The sound by the file's own list of where its chunks are, and its length. */
    private fun heard(f: File): String = M4aFiles.chunks(f.readBytes()).toString() + AudioFileIO.read(f).audioHeader.preciseTrackLength

    private fun write(heard: (File) -> String = ::heard, fill: (Tag) -> Unit = ::fill) = M4aTags.write(song, SongCopies("app.test", null), heard, { log += it }, fill)

    private fun tagged(what: String, before: ByteArray) {
        val after = song.readBytes()
        fun said(id: String) = M4aFiles.values(after, id)
        assertEquals(what, listOf("Flower Duet 🌸"), said("©nam"))
        assertEquals(what, listOf("Clara Schumann, Nellie Melba"), said("©ART"))
        assertEquals(what, listOf("1902-05-01"), said("©day"))
        assertEquals(what, listOf(lyrics), said("©lyr"))
        assertArrayEquals(what, cover, M4aFiles.boxes(M4aFiles.items(after).single { it.first == "covr" }.second).single().content.let { M4aFiles.boxes(it).single().content }.drop(8).toByteArray())
        assertEquals(what, M4aFiles.chunks(before), M4aFiles.chunks(after))
        assertEquals(what, M4aFiles.audio(before).map { it.toList() }, M4aFiles.audio(after).map { it.toList() })
        alone(what)
    }

    /** Nothing half-written beside the song. */
    private fun alone(what: String) = assertEquals(what, listOf("7.m4a"), dir.list()!!.toList())

    /** What Samsung's writer adds, by what [Mp4Clean] is for: user data whose smta doesn't hold boxes, as jaudiotagger expects of it. */
    private val samsung = listOf(
        M4aFiles.box("SDLN", "SEQ_PLAY".toByteArray()), M4aFiles.box("smrd", "TRUEBLUE".toByteArray()),
        M4aFiles.box("smta", M4aFiles.ints(0), M4aFiles.box("mdln", "SM-X000".toByteArray()), ByteArray(12) { 7 }),
    )

    @Test fun `Samsung's own boxes go through the careful way`() {
        val user = M4aFiles.box("udta", *samsung.toTypedArray())
        for (first in listOf(false, true)) for (wide in listOf(false, true)) for (plan in listOf(
            M4aFiles.Plan(items = null, userData = samsung, inIndex = listOf(M4aFiles.androidVersion), indexFirst = first, wideOffsets = wide, gap = 500),
            M4aFiles.Plan(items = null, inIndex = listOf(user, M4aFiles.androidVersion), indexFirst = first, wideOffsets = wide),
            M4aFiles.Plan(items = null, inIndex = listOf(M4aFiles.androidVersion, user), indexFirst = first, wideOffsets = wide),
        )) {
            val before = M4aFiles.build(plan)
            song.writeBytes(before)
            write()
            assertEquals("the careful way", emptyList<String>(), log)
            tagged("index first $first, wide $wide", before)
        }
    }

    /** Files the careful way refuses, each a guess at what a phone maker's writer might do. */
    private fun odd(plan: M4aFiles.Plan): Map<String, ByteArray> {
        val good = M4aFiles.build(plan)
        return mapOf(
            "a box with places in it" to good + M4aFiles.box("mfra", ByteArray(24)),
            "a list of pieces at the end" to good + M4aFiles.box("iloc", ByteArray(24)),
        )
    }

    @Test fun `a song the careful way refuses still gets its tags`() {
        for (first in listOf(false, true)) for (extra in listOf(emptyList(), samsung)) {
            for ((what, before) in odd(M4aFiles.Plan(items = null, userData = extra, inIndex = listOf(M4aFiles.androidVersion), indexFirst = first))) {
                log.clear()
                song.writeBytes(before)
                write()
                assertTrue("$what: $log", log.size == 2 && "refused (Not a plain M4A" in log[0] && "moov" in log[0])
                tagged("$what, index first $first", before)
                assertEquals(listOf("3", "12"), AudioFileIO.read(song).tag.let { listOf(it.getFirst(FieldKey.TRACK), it.getFirst(FieldKey.TRACK_TOTAL)) })
            }
        }
    }

    @Test fun `trouble of any other kind in the careful way doesn't cost the song either`() {
        val before = M4aFiles.build(M4aFiles.Plan(items = null))
        song.writeBytes(before)
        var calls = 0
        write { if (++calls == 1) throw IllegalStateException("Clara Schumann") else fill(it) }
        tagged("second time", before)
        assertFalse("the log names the song: $log", log.any { "Clara" in it })
    }

    private fun fails(what: String, heard: (File) -> String) {
        song.writeBytes(odd(M4aFiles.Plan(items = null)).values.first())
        try {
            write(heard)
        } catch (e: IOException) {
            assertEquals(what, "This phone made an M4A whose tags can't be saved safely. Try another format", e.message)
            return alone(what)
        }
        fail("$what was let through")
    }

    @Test fun `a song that doesn't come out right fails`() {
        var calls = 0
        fails("another sound") { "${calls++}" }
        fails("a file that doesn't open") { throw IOException("no sound in it") }
        // Put back as it was, without its tags.
        val untagged = odd(M4aFiles.Plan(items = null)).values.first()
        fails("tags that didn't stay") { it.writeBytes(untagged); "the same" }
    }

    /** Tags as a song from YouTube may have them, with or without each of the parts. */
    private fun anyTags(r: Random): (Tag) -> Unit {
        fun text(most: Int) = List(r.nextInt(1, most)) { listOf("la", "é", "滝", "🌸", "\uD83C", " ", "\n", "\r\n", "\t", ";", "\u0000", "x").random(r) }.joinToString("").ifBlank { "x" }
        val texts = listOf(FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.ALBUM_ARTIST, FieldKey.YEAR, FieldKey.LYRICS).filter { r.nextBoolean() }
            .associateWith { if (it == FieldKey.YEAR) "${r.nextInt(1900, 2030)}" else text(if (it == FieldKey.LYRICS) 3000 else 30) } + (FieldKey.TITLE to text(30))
        val track = if (r.nextBoolean()) "${r.nextInt(1, 200)}" else null
        val total = if (r.nextBoolean()) "${r.nextInt(1, 200)}" else null
        val picture = if (r.nextBoolean()) byteArrayOf(-1, -40, -1, -32) + r.nextBytes(r.nextInt(10, 90_000)) else null
        return { tag ->
            texts.forEach { (k, v) -> tag.setField(k, v) }
            track?.let { tag.setField(FieldKey.TRACK, it) }
            total?.let { tag.setField(FieldKey.TRACK_TOTAL, it) }
            picture?.let { tag.setField(Mp4TagCoverField(it)) }
        }
    }

    /** One more thing in a file that the careful way may not know. */
    private fun oddity(r: Random, good: ByteArray): ByteArray = when (r.nextInt(6)) {
        0 -> good + M4aFiles.box(listOf("mfra", "iloc", "ssix", "cmov").random(r), r.nextBytes(r.nextInt(8, 60)))
        1 -> good + r.nextBytes(r.nextInt(1, 40))
        2 -> M4aFiles.box("ftyp", "mp42".toByteArray(), ByteArray(4)).let { good + it }
        // A box of an unknown kind beside the tracks, refused by name.
        3 -> M4aFiles.cat(*M4aFiles.boxes(good).map { b -> if (b.type == "moov") M4aFiles.box("moov", b.content, M4aFiles.box("cmov", r.nextBytes(12))) else b.bytes }.toTypedArray())
        4 -> good + M4aFiles.box("sefd", r.nextBytes(30)) + "SEFT".toByteArray()
        else -> good
    }

    @Test fun `whatever the old way tagged well is still tagged`() {
        val r = Random(20261215)
        var old = 0
        var plain = 0
        repeat(600) { n ->
            val first = r.nextBoolean()
            val good = M4aFiles.build(
                M4aFiles.Plan(
                    items = null, indexFirst = first, wideOffsets = r.nextInt(6) == 0, wideAudio = r.nextInt(8) == 0, topFree = r.nextBoolean(),
                    gap = if (r.nextBoolean()) r.nextInt(1, 5000) else 0, userData = if (r.nextBoolean()) samsung else emptyList(),
                    inIndex = if (r.nextInt(4) > 0) listOf(M4aFiles.androidVersion) else emptyList(),
                ),
            )
            // An index that's grown before the sound would point to the wrong places; the writer never makes that.
            val before = oddity(r, good).takeIf { M4aFiles.run { runCatching { chunks(it) == chunks(good) }.getOrDefault(!first) } } ?: good
            val tags = anyTags(r)
            // As it was before: the index's user data blanked, then straight into the file.
            val was = File(dir, "was.m4a").apply { writeBytes(before) }
            val worked = runCatching {
                Mp4Clean.blank(was)
                val heardBefore = heard(was)
                val af = AudioFileIO.read(was)
                tags(af.tagOrCreateAndSetDefault)
                af.commit()
                heardBefore == heard(was) && M4aFiles.items(was.readBytes()).isNotEmpty()
            }.getOrDefault(false)
            val wanted = if (worked) M4aFiles.items(was.readBytes()).associate { it.first to it.second.toList() } else null
            was.delete()
            song.writeBytes(before)
            log.clear()
            val now = runCatching { write(fill = tags) }
            alone("$n")
            if (wanted != null) {
                old++
                if (log.isNotEmpty()) plain++
                assertTrue("$n: ${now.exceptionOrNull()?.stackTraceToString()} $log", now.isSuccess)
                assertEquals("$n", wanted, M4aFiles.items(song.readBytes()).associate { it.first to it.second.toList() })
            }
            if (now.isSuccess) {
                assertEquals("$n", M4aFiles.chunks(good), M4aFiles.chunks(song.readBytes()))
                assertTrue("$n", M4aFiles.items(song.readBytes()).any { it.first == "©nam" })
            }
        }
        println("the old way tagged $old of 600; $plain of those are refused by the careful way")
        assertTrue("$old, $plain", old > 300 && plain > 100)
    }

    @Test fun `the log has boxes and sizes, and nothing they say`() {
        song.writeBytes(M4aFiles.build(M4aFiles.Plan(items = listOf(M4aFiles.item("©nam", "Flower Duet")), userData = samsung)) + M4aFiles.ints(900) + byteArrayOf(1, 2, 3, 4))
        val said = M4aTags.outline(song)
        assertTrue(said, Regex("""^ftyp \d+, free 8, mdat \d+, moov \d+ \[mvhd 108, trak \d+ \[.*stbl \d+ \[.*], udta \d+ \[SDLN 16, smrd 16, smta \d+, meta \d+]], 0x01020304 900, with 8 left$""").matches(said))
        assertFalse(said, "Flower" in said || "SM-X" in said)
        song.writeBytes(ByteArray(0))
        assertEquals("", M4aTags.outline(song))
    }
}
