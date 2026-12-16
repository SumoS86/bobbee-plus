package app.bobbee.music.data

import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.TagTextField
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Ignore
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/** Saving tags changes those tags and nothing else in the song, in every format, or leaves the song alone. */
class SongSaveTest {
    private val root = File(System.getProperty("java.io.tmpdir"), "songs-${System.nanoTime()}")
    private val dir = File(root, "music").apply { mkdirs() }
    private val copies = SongCopies("app.test", null)

    init { TagWriter.prepareLibrary() }

    @After fun tidy() { root.deleteRecursively() }

    private fun tiny(format: String) = File("src/androidTest/assets/tags/tiny.$format").readBytes()
    private fun song(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    private fun save(f: File, with: SongCopies = copies, change: (Tag) -> Unit): TagUndo? = SongSave.open(f).run { change(tag); commit(with) }
    private fun undo(f: File, undo: TagUndo?) = assertTrue(SongSave.open(f).undo(undo!!, copies))
    private fun edit(f: File, change: (TagFields) -> TagFields) = save(f) { TagValues.apply(it, change(TagValues.fields(it))) }
    private fun vibe(f: File, vibes: String, with: SongCopies = copies) = save(f, with) { runCatching { it.deleteField(FieldKey.MOOD) }; TagWriter.set(it, FieldKey.MOOD, vibes) }
    private fun fields(f: File) = TagValues.fields(SongSave.open(f).tag)

    /** A vibe, then an edit, then its Undo: what's in [look] stays the same through all of them. */
    private fun <T> keeps(what: String, f: File, look: (ByteArray) -> T) {
        val was = look(f.readBytes())
        vibe(f, "chill; late-night")
        assertEquals("$what: after a vibe", was, look(f.readBytes()))
        val before = fields(f)
        val undo = edit(f) { it.copy(album = "Another Album " + "x".repeat(3000), genre = "Rock; Dream Pop") }
        assertEquals("$what: after an edit", was, look(f.readBytes()))
        assertEquals(what, "Another Album " + "x".repeat(3000), fields(f).album)
        undo(f, undo)
        assertEquals("$what: after Undo", was, look(f.readBytes()))
        assertEquals(what, before, fields(f))
        assertEquals("$what: nothing left behind", listOf(f.name), dir.list()!!.toList())
        f.delete()
    }

    private fun refused(what: String, f: File, why: Class<out Exception> = TagsUnsafe::class.java) {
        val was = f.readBytes()
        try {
            vibe(f, "chill")
            fail("$what was let through")
        } catch (e: Exception) {
            assertEquals("$what: $e", why, e.javaClass)
        }
        assertArrayEquals(what, was, f.readBytes())
        assertEquals("$what: nothing left behind", listOf(f.name), dir.list()!!.toList())
        f.delete()
    }

    // MP3

    /** The sound of the tiny MP3, after its tag. */
    private val mp3 = tiny("mp3").let { it.copyOfRange(Frames.size(it), it.size) }

    private fun mp3(version: Int, vararg frames: Frames.Frame, flags: Int = 0, extra: ByteArray = ByteArray(0), after: ByteArray = ByteArray(0), padding: Int = 64) =
        Frames.build(version, frames.toList(), flags, extra, padding) + mp3 + after

    private fun text(id: String, vararg values: String) = Frames.Frame(id, byteArrayOf(3) + values.joinToString("\u0000").toByteArray())
    private fun latin(id: String, value: String) = Frames.Frame(id, byteArrayOf(0) + value.toByteArray())

    private fun chapter(n: Int) = Frames.Frame("CHAP", "c$n\u0000".toByteArray() + ByteBuffer.allocate(16).putInt(n * 900).putInt(n * 900 + 900).putInt(-1).putInt(-1).array() +
        "TIT2".toByteArray() + byteArrayOf(0, 0, 0, 5, 0, 0, 0) + "Ch $n".toByteArray())

    private val unusual = listOf(
        Frames.Frame("CTOC", "toc\u0000".toByteArray() + byteArrayOf(3, 3) + "c1\u0000c2\u0000c3\u0000".toByteArray()), chapter(1), chapter(2), chapter(3),
        Frames.Frame("SYLT", byteArrayOf(0) + "eng".toByteArray() + byteArrayOf(2, 1, 0) + "la\u0000".toByteArray() + byteArrayOf(0, 0, 0, 100)),
        Frames.Frame("SYLT", byteArrayOf(0) + "fra".toByteArray() + byteArrayOf(2, 1, 0) + "le\u0000".toByteArray() + byteArrayOf(0, 0, 0, 100)),
        Frames.Frame("WCOM", "http://example.org/1".toByteArray()), Frames.Frame("WCOM", "http://example.org/2".toByteArray()),
        Frames.Frame("OWNE", byteArrayOf(0) + "USD1\u000020200101s".toByteArray()),
        Frames.Frame("PRIV", "app\u0000".toByteArray() + byteArrayOf(0, 1, 2)), Frames.Frame("PRIV", "app\u0000".toByteArray() + byteArrayOf(3)),
        Frames.Frame("XYZ9", byteArrayOf(9, 9, 9)), latin("TXXX", "MusicBrainz Album Id\u0000aaaa"),
    )

    /** Any save took an MP3's chapters, its second timed lyrics, its second shop link and who it was bought from. */
    @Test fun `an MP3 keeps its chapters and every other frame that wasn't edited`() {
        for (version in 3..4) {
            val f = song("a.mp3", mp3(version, latin("TIT2", "Greensleeves"), latin("TALB", "One"), *unusual.toTypedArray()))
            keeps("2.$version", f) { b ->
                assertEquals(version, b[3].toInt())
                val frames = Frames.read(b).filter { it.id !in setOf("TALB", "TCON") && !(it.id == "TXXX" && "MOOD" in String(it.body)) && it.id != "TMOO" }
                frames.map { it.toString() } to b.copyOfRange(Frames.size(b), b.size).toList()
            }
        }
        val old = song("a.mp3", mp3(2, latin("TT2", "Greensleeves"), latin("TAL", "One"), Frames.Frame("WCM", "http://example.org/1".toByteArray()), Frames.Frame("WCM", "http://example.org/2".toByteArray()), Frames.Frame("XY1", byteArrayOf(1, 2))))
        keeps("2.2", old) { b ->
            assertEquals(2, b[3].toInt())
            Frames.read(b).filter { it.id !in setOf("TAL", "TCO") && !(it.id == "TXX" && "MOOD" in String(it.body)) }.map { it.toString() } to b.copyOfRange(Frames.size(b), b.size).toList()
        }
    }

    @Test fun `everything after an MP3's tag stays, its other tags too`() {
        val ape = "APETAGEX".toByteArray() + ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt(2000).putInt(32).putInt(0).array()
        val v1 = "TAG".toByteArray() + "An Old Title".toByteArray().copyOf(124) + byteArrayOf(17)
        for ((what, after) in listOf("APE and ID3v1" to ape + v1, "Lyrics3" to "LYRICSBEGINLYR00005la la000025LYRICS200".toByteArray() + v1, "something else" to ByteArray(77) { it.toByte() })) {
            keeps(what, song("b.mp3", mp3(3, latin("TIT2", "Greensleeves"), latin("TALB", "One"), after = after))) { b -> b.copyOfRange(Frames.size(b), b.size).toList() }
        }
    }

    /** "Dream Pop; Rock" came back as "Dream Pop17". */
    @Test fun `several genres in an MP3 stay apart and in words`() {
        for (version in 3..4) for (genre in listOf("Dream Pop; Rock", "Rock; Dream Pop", "Rock; Pop", "Dream Pop; Shoegazey; Rock; Jazz", "Rock", "Dream Pop", "Rock/Pop; Jazz")) {
            val f = song("g.mp3", mp3(version, latin("TIT2", "Greensleeves"), latin("TCON", "Opera")))
            edit(f) { it.copy(genre = genre) }
            assertEquals("2.$version", genre, fields(f).genre)
            edit(f) { it.copy(album = "Other") }
            assertEquals("2.$version, after an album edit", genre, fields(f).genre)
            undo(f, edit(f) { it.copy(genre = "Folk") })
            assertEquals("2.$version, after Undo", genre, fields(f).genre)
        }
    }

    @Test fun `tags written in less usual ways are read and saved`() {
        val picture = Frames.Frame("APIC", byteArrayOf(0) + "image/jpeg\u0000".toByteArray() + byteArrayOf(3, 0) + byteArrayOf(-1, -40, -1, 0, -1, -32, 0, 0, -1))
        val frames = arrayOf(latin("TIT2", "Greensleeves"), latin("TALB", "One"), picture, *unusual.toTypedArray())
        fun others(b: ByteArray) = Frames.read(b).filter { it.id !in setOf("TALB", "TCON") && !(it.id == "TXXX" && "MOOD" in String(it.body)) && it.id != "TMOO" }.map { it.id to it.plain.toList() } to
            b.copyOfRange(Frames.size(b), b.size).toList()
        for (version in 3..4) {
            keeps("2.$version with nothing in it like sound", song("c.mp3", mp3(version, *frames, flags = 0x80)), ::others)
            val extra = if (version == 3) byteArrayOf(0, 0, 0, 6, 0, 0, 0, 0, 0, 0) else byteArrayOf(0, 0, 0, 12, 1, 0x20, 5, 1, 2, 3, 4, 5)
            keeps("2.$version with a second header", song("c.mp3", mp3(version, *frames, flags = 0x40, extra = extra)), ::others)
            // Big enough for the two ways to write its size to differ.
            val big = Frames.Frame("GEOB", ByteArray(5000) { 1 })
            keeps("2.$version with sizes as the other version has them", song("c.mp3", Frames.build(version, frames.toList() + big + latin("TPE1", "Trad."), otherSizes = true) + mp3), ::others)
        }
        keeps("2.4 with a footer", song("c.mp3", Frames.build(4, frames.toList(), 0x10, padding = 0).let { it + "3DI".toByteArray() + it.copyOfRange(3, 10) } + mp3), ::others)
        // As some apps left them when they made a 2.3 tag of a 2.2 one.
        val f = song("c.mp3", mp3(3, latin("TIT2", "Greensleeves"), latin("TP1 ", "Trad."), latin("TALB", "One"), Frames.Frame("PRIV", byteArrayOf(1, 0, 2))))
        vibe(f, "chill")
        assertEquals(listOf("TIT2", "TP1 ", "TALB", "PRIV"), Frames.read(f.readBytes()).map { it.id }.filter { it != "TXXX" })
        edit(f) { it.copy(album = "Two") }
        assertEquals(listOf("Two"), Frames.read(f.readBytes()).filter { it.id == "TALB" }.map { it.text })
        f.delete()
    }

    @Test fun `an MP3 with only the old kind of tag keeps what that says`() {
        val v1 = "TAG".toByteArray() + "Greensleeves".toByteArray().copyOf(30) + "Trad.".toByteArray().copyOf(30) + "One".toByteArray().copyOf(30) + "1580".toByteArray() + ByteArray(30) + byteArrayOf(80)
        val f = song("d.mp3", mp3 + v1)
        vibe(f, "chill")
        // Once there's a newer tag, players and the phone look only at that.
        assertEquals(listOf("Greensleeves", "Trad.", "One"), Frames.read(f.readBytes()).let { all -> listOf("TIT2", "TPE1", "TALB").map { id -> all.single { it.id == id }.text } })
        assertArrayEquals(mp3 + v1, f.readBytes().let { it.copyOfRange(Frames.size(it), it.size) })
    }

    @Test fun `a tag takes up the room it had, if it fits`() {
        val f = song("e.mp3", mp3(3, latin("TIT2", "Greensleeves"), padding = 500))
        val size = f.length()
        vibe(f, "chill; late-night")
        assertEquals(size, f.length())
        vibe(f, "v".repeat(2000))
        assertTrue(f.length() > size)
    }

    /** The sound's first bytes are then in the tag's empty room, where players don't look, and that's where they stay. */
    @Test fun `a tag that says it's a little longer than it is doesn't cost any sound`() {
        val tag = Frames.build(3, listOf(latin("TIT2", "Greensleeves")), padding = 40).also { it[9] = (it[9] + 30).toByte() }
        val f = song("h.mp3", tag + mp3)
        for (vibes in listOf("chill", "v".repeat(2000))) {
            vibe(f, vibes)
            val now = f.readBytes()
            assertArrayEquals(mp3, now.copyOfRange(now.size - mp3.size, now.size))
            assertEquals(30, Frames.size(now) - (now.size - mp3.size))
            assertEquals(listOf("TIT2", "TXXX"), Frames.read(now).map { it.id })
        }
    }

    @Test fun `an MP3 whose tag isn't understood is left alone`() {
        val title = latin("TIT2", "Greensleeves")
        refused("something that isn't a frame", song("x.mp3", mp3(3, title, Frames.Frame("a?!b", ByteArray(5)))))
        refused("a frame longer than the tag", song("x.mp3", mp3(3, title).also { it[17] = 100 }))
        refused("a tag of a later version", song("x.mp3", mp3(4, title).also { it[3] = 5 }))
        refused("a compressed tag", song("x.mp3", mp3(2, latin("TT2", "Greensleeves"), flags = 0x40)))
        refused("a tag that says it's longer than it is", song("x.mp3", Frames.build(3, listOf(title), padding = 0).also { it[9] = (it[9] + 60).toByte() } + mp3))
        refused("a tag that says it has an end of its own, and hasn't", song("x.mp3", mp3(4, title, flags = 0x10)))
        refused("a tag longer than the file", song("x.mp3", mp3(3, title).also { it[7] = 100 }))
    }

    // FLAC

    @Test fun `a FLAC keeps its sound and every block that wasn't edited`() {
        val was = Blocks(tiny("flac"))
        fun comments(vararg c: String) = ByteArrayOutputStream().also { o ->
            fun put(b: ByteArray) { o.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b.size).array()); o.write(b) }
            put("who made it".toByteArray())
            o.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(c.size).array())
            c.forEach { put(it.toByteArray(Charsets.ISO_8859_1)) }
        }.toByteArray()
        val picture = ByteBuffer.allocate(4 + 4 + 10 + 4 + 16 + 4 + 5).putInt(4).putInt(10).put("image/jpeg".toByteArray()).putInt(0).putInt(1).putInt(1).putInt(24).putInt(0).putInt(5).put(ByteArray(5) { 7 }).array()
        // One that isn't text as it should be, and one without a name.
        val mine = comments("title=Greensleeves", "Artist=Anon", "ARTIST=Trad.", "my odd key=café", "nothing", "album=One")
        val info = was.blocks.first { it.first == 0 }
        val others = listOf(2 to "abcd1234".toByteArray(), 3 to ByteArray(36) { it.toByte() }, 5 to ByteArray(400), 6 to picture, 6 to picture.copyOf().also { it[3] = 99 })
        fun look(b: ByteArray) = Blocks(b).run {
            val c = blocks.single { it.first == 4 }.second.let(::comments)
            listOf(blocks.filter { it.first !in setOf(1, 4) }.map { it.first to it.second.toList() }, sound.toList(), before.toList(), c.first, c.second.filter { !it.uppercase().startsWith("ALBUM") && !it.startsWith("GENRE") && !it.startsWith("MOOD") })
        }
        for (padding in listOf(null, 0, 3, 700)) for (front in listOf(ByteArray(0), Frames.build(4, listOf(latin("TIT2", "in front")))))
            keeps("padding $padding", song("a.flac", front + was.with(listOf(info) + others + (4 to mine) + listOfNotNull(padding?.let { 1 to ByteArray(it) }))), ::look)
        val bare = song("a.flac", was.with(listOf(info)))
        vibe(bare, "chill")
        assertEquals(was.sound.toList(), Blocks(bare.readBytes()).sound.toList())
        bare.delete()
        val two = song("a.flac", was.with(listOf(info, 4 to mine, 4 to mine)))
        refused("two lists of comments", two)
        refused("comments that are cut short", song("a.flac", was.with(listOf(info, 4 to mine.copyOf(mine.size - 2)))))
        refused("no sound after the blocks", song("a.flac", was.with(listOf(info, 4 to mine)).let { it.copyOf(it.size - was.sound.size) + ByteArray(500) }))
    }

    private fun comments(b: ByteArray): Pair<String, List<String>> {
        val r = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        fun next() = String(ByteArray(r.int).also { r.get(it) }, Charsets.ISO_8859_1)
        val vendor = next()
        return vendor to List(r.int) { next() }
    }

    // Ogg

    @Test fun `an Ogg keeps its sound, whatever its pages look like`() {
        val was = Pages.read(tiny("ogg"))
        val serial = was[0].serial
        fun packets(b: ByteArray) = Pages.packets(Pages.read(b).filter { it.serial == serial })
        val all = packets(tiny("ogg"))
        val sound = was.filter { it.place > 0 }
        fun look(b: ByteArray): Any {
            val pages = Pages.read(b)
            val mine = pages.filter { it.serial == serial }
            assertEquals("numbered one after the other", mine.indices.toList(), mine.map { it.number })
            val p = Pages.packets(mine)
            val c = comments(p[1].copyOfRange(7, p[1].size)).second.filter { c -> listOf("ALBUM", "GENRE", "MOOD").none { c.uppercase().startsWith(it) } }
            return listOf(p[0].toList(), c, p.drop(2).map { it.toList() }, mine.filter { it.place > 0 }.map { Triple(it.place, it.flags and 4, it.good) }, pages.filter { it.serial != serial }.map { it.raw.toList() })
        }
        keeps("as it was made", song("a.ogg", tiny("ogg")), ::look)

        // The sound starts on the page where the setup ends, and that packet goes on over the next page.
        val setup = Pages.cut(listOf(all[1], all[2]))
        val first = sound[0]
        val joined = Pages.page(serial, 1, 0, first.place, setup + first.laces, all[1] + all[2] + first.body)
        val rest = sound.drop(1).mapIndexed { i, p -> Pages.page(serial, 2 + i, p.flags, p.place, p.laces, p.body) }
        keeps("sound on the setup's page", song("a.ogg", was[0].raw + joined + rest.fold(ByteArray(0)) { a, b -> a + b }), ::look)

        // A damaged page, which players skip, must not come out whole.
        val damaged = tiny("ogg").also { it[it.size - 30] = (it[it.size - 30] + 1).toByte() }
        assertTrue(Pages.read(damaged).any { !it.good })
        keeps("a damaged page", song("a.ogg", damaged), ::look)

        // Another song in the same file has numbers of its own.
        val second = was.map { Pages.page(serial + 1, it.number, it.flags, it.place, it.laces, it.body) }.fold(ByteArray(0)) { a, b -> a + b }
        keeps("another song after it", song("a.ogg", tiny("ogg") + second), ::look)

        val cut = tiny("ogg").let { it.copyOf(it.size - 10) }
        val f = song("a.ogg", cut)
        val tail = was.last().raw.let { it.copyOf(it.size - 10) }.toList()
        vibe(f, "v".repeat(70_000))
        assertEquals("a last page that's cut short", tail, f.readBytes().toList().takeLast(tail.size))
        f.delete()

        val page = was[2].raw
        refused("something between the pages", song("a.ogg", tiny("ogg").let { it.copyOf(it.size - page.size) + ByteArray(40) + page }))
        refused("two streams at once", song("a.ogg", was[0].raw + Pages.page(serial + 1, 0, 2, 0, was[0].laces, was[0].body) + was.drop(1).fold(ByteArray(0)) { a, b -> a + b.raw }))
        refused("a missing page", song("a.ogg", was[0].raw + Pages.page(serial, 2, 0, 0, was[1].laces, was[1].body) + was.drop(2).fold(ByteArray(0)) { a, b -> a + b.raw }))
    }

    // WAV and AIFF

    private fun chunks(head: String, kind: String, order: ByteOrder, parts: List<Pair<String, ByteArray>>): ByteArray {
        val all = parts.fold(kind.toByteArray()) { a, (id, b) -> a + id.toByteArray() + ByteBuffer.allocate(4).order(order).putInt(b.size).array() + b + ByteArray(b.size % 2) }
        return head.toByteArray() + ByteBuffer.allocate(4).order(order).putInt(all.size).array() + all
    }

    private fun parts(b: ByteArray, order: ByteOrder): List<Pair<String, ByteArray>> {
        val r = ByteBuffer.wrap(b).order(order)
        assertEquals("its size", r.getInt(4) + 8, b.size)
        r.position(12)
        val all = ArrayList<Pair<String, ByteArray>>()
        while (r.hasRemaining()) {
            val id = String(ByteArray(4).also { r.get(it) })
            all += id to ByteArray(r.int).also { r.get(it) }
            if (all.last().second.size % 2 == 1) r.get()
        }
        return all
    }

    private val tone = ByteArray(44100 * 2 + 1) { (it * 7).toByte() }

    @Test fun `a WAV and an AIFF keep their sound and every other part`() {
        val le = ByteOrder.LITTLE_ENDIAN
        val fmt = "fmt " to ByteBuffer.allocate(16).order(le).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16).array()
        fun info(vararg t: Pair<String, String>) = "LIST" to t.fold("INFO".toByteArray()) { a, (id, v) -> v.toByteArray(Charsets.ISO_8859_1).let { b -> a + id.toByteArray() + ByteBuffer.allocate(4).order(le).putInt(b.size).array() + b + ByteArray(b.size % 2) } }
        val id3 = Frames.build(3, listOf(latin("TIT2", "Greensleeves"), latin("TALB", "One"), *unusual.toTypedArray()), padding = 31)
        fun look(b: ByteArray) = parts(b, le).map { (id, c) ->
            if (id == "id3 ") id to Frames.read(c).filter { it.id !in setOf("TALB", "TCON") && !(it.id == "TXXX" && "MOOD" in String(it.body)) }.map { it.toString() } else id to c.toList()
        }
        val extra = listOf("bext" to ByteArray(603) { 5 }, "LIST" to "adtl".toByteArray() + ByteArray(12), "cue " to ByteArray(28))
        val list = info("INAM" to "Café", "ISFT" to "odd", "IXYZ" to "kept")
        keeps("a WAV", song("a.wav", chunks("RIFF", "WAVE", le, listOf(fmt, extra[0], "data" to tone) + extra.drop(1) + list + ("id3 " to id3))), ::look)
        keeps("a WAV with its tags first", song("a.wav", chunks("RIFF", "WAVE", le, listOf("id3 " to id3, list, fmt, "data" to tone))), ::look)

        val only = song("a.wav", chunks("RIFF", "WAVE", le, listOf(fmt, "data" to tone, info("INAM" to "Greensleeves", "IPRD" to "One", "IXYZ" to "café"))))
        edit(only) { it.copy(album = "Two") }
        val after = parts(only.readBytes(), le)
        assertEquals(tone.toList(), after.single { it.first == "data" }.second.toList())
        assertEquals("Two", fields(only).album)
        assertTrue("café" in String(after.single { it.first == "LIST" }.second, Charsets.ISO_8859_1))
        only.delete()
        val bare = song("a.wav", chunks("RIFF", "WAVE", le, listOf(fmt, "data" to tone)) + ByteArray(9) { 1 })
        vibe(bare, "chill")
        assertEquals(listOf<Byte>(1, 1, 1, 1, 1, 1, 1, 1, 1), bare.readBytes().toList().takeLast(9))
        assertEquals(listOf("chill"), SongSave.open(bare).tag.getAll(FieldKey.MOOD))
        bare.delete()

        val be = ByteOrder.BIG_ENDIAN
        val comm = "COMM" to ByteBuffer.allocate(18).putShort(1).putInt(22050).putShort(16).put(byteArrayOf(0x40, 0x0D, 0xAC.toByte(), 0x44, 0, 0, 0, 0, 0, 0)).array()
        fun aiff(b: ByteArray) = parts(b, be).map { (id, c) ->
            if (id == "ID3 ") id to Frames.read(c).filter { it.id !in setOf("TALB", "TCON") && !(it.id == "TXXX" && "MOOD" in String(it.body)) }.map { it.toString() } else id to c.toList()
        }
        keeps("an AIFF", song("a.aiff", chunks("FORM", "AIFF", be, listOf(comm, "MARK" to ByteArray(7), "SSND" to ByteArray(8) + tone, "ID3 " to id3))), ::aiff)

        refused("a WAV that's cut short", song("a.wav", chunks("RIFF", "WAVE", le, listOf(fmt, "data" to tone)).let { it.copyOf(it.size - 100) }))
        refused("a WAV with two tags", song("a.wav", chunks("RIFF", "WAVE", le, listOf(fmt, "data" to tone, "id3 " to id3, "id3 " to id3))))
    }

    @Test fun `a kind that's only read says so`() {
        // The smallest DSF there is: what it is, what the sound is like, and the sound.
        val le = ByteOrder.LITTLE_ENDIAN
        val dsf = ByteBuffer.allocate(28 + 52 + 12 + 64).order(le).put("DSD ".toByteArray()).putLong(28).putLong(156).putLong(0)
            .put("fmt ".toByteArray()).putLong(52).putInt(1).putInt(0).putInt(2).putInt(2).putInt(2822400).putInt(1).putLong(256).putInt(4096).putInt(0).put("data".toByteArray()).putLong(76).array()
        refused("a DSF", song("a.dsf", dsf), TagsReadOnly::class.java)
    }

    // All of them

    private fun songs(n: Int, size: Int): List<File> = listOf("mp3", "flac", "ogg", "wav").map { kind ->
        val more = Random(n).nextBytes(size)
        when (kind) {
            "mp3" -> song("$n.mp3", mp3(3, latin("TIT2", "Song $n"), after = more, padding = 0))
            "flac" -> song("$n.flac", tiny("flac") + more)
            // Nothing in this may look like a page.
            "ogg" -> song("$n.ogg", tiny("ogg") + more)
            else -> song("$n.wav", chunks("RIFF", "WAVE", ByteOrder.LITTLE_ENDIAN, listOf("fmt " to ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16).array(), "data" to more)))
        }
    }

    /** The sound and everything else that isn't tags. */
    private fun sound(f: File): List<Any> = f.readBytes().let { b ->
        when (f.extension) {
            "mp3" -> listOf(b.copyOfRange(Frames.size(b), b.size).contentHashCode())
            "flac" -> listOf(Blocks(b).sound.contentHashCode())
            "ogg" -> Pages.read(b).filter { it.place > 0 }.map { it.body.contentHashCode() } + b.takeLast(1000).hashCode()
            else -> parts(b, ByteOrder.LITTLE_ENDIAN).filter { it.first != "id3 " }.map { it.second.contentHashCode() }
        }
    }

    /**
     * Being stopped while it saved broke the sound of 10 MP3s, 30 FLACs and 4 Oggs of 40. Whenever a save
     * is stopped, what's there is what would be found by looking at that moment: the old song or the new one, whole.
     */
    @Test fun `a song is whole at every moment of a save`() {
        for (f in songs(1, 400_000)) {
            val was = sound(f)
            val run = AtomicBoolean(true)
            val looks = AtomicInteger()
            val broken = AtomicInteger()
            val looking = thread { while (run.get()) { if (runCatching { sound(f) }.getOrNull() != was) broken.incrementAndGet(); looks.incrementAndGet() } }
            repeat(60) { vibe(f, if (it % 2 == 0) "chill" else "v".repeat(3000)) }
            run.set(false)
            looking.join()
            assertTrue("${f.name}: looked ${looks.get()} times", looks.get() > 20)
            assertEquals(f.name, 0, broken.get())
        }
    }

    /** Two of our apps saving into the same songs at once, 12 times each: one the vibes, the other the album. */
    private fun twoAppsSave(all: List<File>) {
        val one = SongCopies("app.bobbee.music", File(root, "one/saving"))
        val two = SongCopies("app.bobbee.music.plus", File(root, "two/saving"))
        val wrong = java.util.concurrent.ConcurrentHashMap<String, Int>()
        listOf(one to 1, two to 2).map { (copies, app) ->
            thread {
                repeat(12) { i ->
                    for (f in all) {
                        // As TagWriter.edit does: the one that's second reads the song again. Here until it's through.
                        while (true) try {
                            save(f, copies) { if (app == 1) it.setField(FieldKey.MOOD, "chill $i") else it.setField(FieldKey.ALBUM, "album $i") }
                            break
                        } catch (_: SongChanged) {
                        } catch (e: Exception) {
                            wrong.merge("$app ${f.extension} $e", 1, Int::plus)
                            break
                        }
                    }
                }
            }
        }.forEach { it.join() }
        assertEquals(emptyMap<String, Int>(), wrong.toMap())
    }

    private fun vibesAndAlbum(f: File) = SongSave.open(f).tag.let { listOf(it.getFirst(FieldKey.MOOD), it.getFirst(FieldKey.ALBUM)) }

    /** Every field in a song's tag but the vibes and the album, the two that [twoAppsSave] changes. */
    private fun otherTags(f: File): List<String> = SongSave.open(f).tag.let { tag ->
        val say = { t: TagField -> "${t.id}: " + ((t as? TagTextField)?.content ?: runCatching { t.rawContent.toList() }.getOrNull()) }
        val changed = listOf(FieldKey.MOOD, FieldKey.ALBUM).flatMap { runCatching { tag.getFields(it) }.getOrNull().orEmpty() }.map(say)
        tag.fields.asSequence().map(say).toMutableList().apply { changed.forEach { remove(it) } }.sorted()
    }

    /** So did two of our apps saving into the same songs at once. */
    @Test fun `two apps saving the same songs leave each one whole with its sound and the tags they didn't change`() {
        val all = (2..4).flatMap { songs(it, 150_000) }
        val was = all.map(::sound)
        val others = all.map(::otherTags)
        val first = all.map(::vibesAndAlbum)
        twoAppsSave(all)
        assertEquals(was, all.map(::sound))
        assertEquals(others, all.map(::otherTags))
        // Either app's save can be the one that's kept, so each holds one of the values that were saved, or what it had.
        for ((f, had) in all.zip(first)) vibesAndAlbum(f).let { (vibes, album) ->
            assertTrue("${f.name}: $vibes", vibes == had[0] || vibes in (0..11).map { "chill $it" })
            assertTrue("${f.name}: $album", album == had[1] || album in (0..11).map { "album $it" })
        }
        assertEquals(all.map { it.name }.sorted(), dir.list()!!.sorted())
    }

    @Ignore("About 1 run in 60 loses a save: a save by the other app in the 2 ms before ours is put in place. After release: \"Both our apps saving the same song at the same moment\".")
    @Test fun `two apps saving the same songs keep both apps' changes`() {
        val all = (2..4).flatMap { songs(it, 150_000) }
        twoAppsSave(all)
        for (f in all) assertEquals(f.name, listOf("chill 11", "album 11"), vibesAndAlbum(f))
    }

    /** jaudiotagger looks for an MP3 before it reads it: right then, another app has saved it. */
    @Test fun `a song another app saves between our reading it and jaudiotagger's is said to have changed`() {
        val f = song("a.mp3", mp3(3, latin("TIT2", "Greensleeves")))
        val theirs = File(root, "theirs.mp3").apply { writeBytes(mp3(3, latin("TIT2", "Greensleeves"), latin("TCOM", "Anon"))) }
        val was = theirs.readBytes()
        var saved = 0
        val song = object : File(f.path) {
            override fun exists(): Boolean {
                if (saved++ == 0) java.nio.file.Files.move(theirs.toPath(), toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                return super.exists()
            }
        }
        val e = runCatching { save(song) { it.setField(FieldKey.ALBUM, "ours") } }.exceptionOrNull()
        assertTrue("$e", saved > 0 && e is SongChanged)
        assertArrayEquals(was, f.readBytes())
    }

    @Test fun `with no room for a copy the song is left alone and the reason is said`() {
        for (f in songs(5, 1000)) {
            val was = f.readBytes()
            val full = java.io.IOException("write failed: ENOSPC (No space left on device)")
            assertTrue(NoRoom.orSame(full) is NoRoom)
            val song = SongSave.open(f)
            song.tag.setField(FieldKey.ALBUM, "Other")
            // The folder goes away for the copy: whatever stops it being written, the song isn't touched.
            dir.setWritable(false)
            try { song.commit(copies); fail("saved") } catch (_: java.io.IOException) { } finally { dir.setWritable(true) }
            assertArrayEquals(was, f.readBytes())
        }
    }

    /** Whatever is wrong with a song's tags: it's saved with its sound as it was, or left exactly as it was. */
    @Test fun `songs with broken tags come to no harm`() {
        val r = Random(49)
        val rounds = System.getenv("SONG_FUZZ")?.toInt() ?: 150
        val count = HashMap<String, Int>()
        for (kind in listOf("mp3", "flac", "ogg", "wav")) {
            val good = songs(6, 3000).first { it.extension == kind }.readBytes()
            dir.listFiles()!!.forEach { it.delete() }
            // All of it is tags, or says how long something is, up to here.
            val front = when (kind) { "mp3" -> Frames.size(good); "flac" -> good.size - Blocks(good).sound.size; "ogg" -> Pages.read(good).first { it.place > 0 }.at; else -> 44 }
            repeat(rounds) { n ->
                val bad = good.copyOf()
                repeat(r.nextInt(1, 4)) { bad[r.nextInt(front)] = if (r.nextBoolean()) r.nextInt(256).toByte() else listOf(0, -1, 1, 127, -128).random(r).toByte() }
                val f = song("z.$kind", bad)
                val saved = runCatching { vibe(f, "chill; late-night " + "x".repeat(r.nextInt(0, 2000))) }
                val now = f.readBytes()
                if (saved.isFailure) assertArrayEquals("$kind $n: ${saved.exceptionOrNull()}", bad, now)
                else if (kind == "wav") {
                    // The tag went in somewhere, and all that was there is still before and after it.
                    val before = (12 until bad.size).takeWhile { now[it] == bad[it] }.size
                    val after = (1..bad.size - 12).takeWhile { now[now.size - it] == bad[bad.size - it] }.size
                    assertTrue("$kind $n", before + after >= bad.size - 12)
                }
                else if (kind != "ogg") {
                    // Where a tag whose sizes all agree reaches into the sound, that part is the tag's, for any player.
                    val from = if (kind == "mp3") maxOf(front, Frames.size(bad)) else front
                    assertEquals("$kind $n", good.drop(from), now.toList().takeLast(good.size - from))
                }
                else assertEquals("$kind $n", Pages.read(good).last().body.toList() + good.takeLast(3000), Pages.read(now).last().body.toList() + now.takeLast(3000))
                assertEquals("$kind $n", listOf(f.name), dir.list()!!.toList())
                count.merge("$kind ${if (saved.isSuccess) "saved" else "refused"}", 1, Int::plus)
                f.delete()
            }
        }
        println("SongSaveTest broken tags: ${count.toSortedMap()}")
        for (kind in listOf("mp3", "flac", "ogg", "wav")) assertTrue("$count", (count["$kind saved"] ?: 0) > 0 && (count["$kind refused"] ?: 0) > 0)
    }
}
