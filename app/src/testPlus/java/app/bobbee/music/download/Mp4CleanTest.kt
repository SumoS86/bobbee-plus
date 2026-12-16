package app.bobbee.music.download

import app.bobbee.music.data.M4aFiles
import app.bobbee.music.data.SongCopies
import app.bobbee.music.data.SongSave
import org.jaudiotagger.tag.FieldKey
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.logging.Level
import java.util.logging.Logger

/** What a phone's MP4 writer says about itself is padding before the tags go in, and the sound stays where it was. */
class Mp4CleanTest {
    private val dir = File(System.getProperty("java.io.tmpdir"), "clean-${System.nanoTime()}").apply { mkdirs() }

    init { Logger.getLogger("org.jaudiotagger").level = Level.OFF }

    @After fun tidy() { dir.deleteRecursively() }

    private val samsung = M4aFiles.box("smta", ByteArray(12) { 7 })

    private fun index(file: ByteArray) = M4aFiles.boxes(M4aFiles.find(file, "moov")!!).map { it.type to it.bytes.size }

    @Test fun `the writer's own boxes become padding of the same size`() {
        for (wide in listOf(false, true)) {
            val song = File(dir, "a.m4a")
            song.writeBytes(M4aFiles.build(M4aFiles.Plan(items = null, userData = listOf(samsung), inIndex = listOf(M4aFiles.androidVersion), indexFirst = wide, wideOffsets = wide)))
            val before = song.readBytes()
            assertEquals(1, index(before).count { it.first == "meta" })
            assertEquals(1, index(before).count { it.first == "udta" })
            Mp4Clean.blank(song)
            val after = song.readBytes()
            assertEquals(index(before).map { (t, n) -> (if (t == "meta" || t == "udta") "free" else t) to n }, index(after))
            assertEquals(before.size, after.size)
            assertEquals(M4aFiles.chunks(before), M4aFiles.chunks(after))
            assertEquals(8, before.indices.count { before[it] != after[it] })
            // Nothing left to do: not touched again.
            Mp4Clean.blank(song)
            assertArrayEquals(after, song.readBytes())
        }
    }

    @Test fun `several songs in one folder can be tagged at the same time`() {
        val pool = Executors.newFixedThreadPool(4)
        val songs = List(24) { i -> File(dir, "$i.m4a").apply { writeBytes(M4aFiles.build(M4aFiles.Plan(items = null, indexFirst = i % 2 == 0, wideOffsets = i % 2 == 0))) } }
        val before = songs.map { it.readBytes() }
        pool.invokeAll(
            songs.mapIndexed { i, f ->
                Callable {
                    val song = SongSave.open(f)
                    song.tag.setField(FieldKey.TITLE, "Song $i")
                    song.tag.setField(FieldKey.LYRICS, "la ".repeat(i * 400 + 1))
                    song.commit(SongCopies("app.test", null))
                }
            },
        ).forEach { it.get() }
        pool.shutdown()
        songs.forEachIndexed { i, f ->
            assertEquals(listOf("Song $i"), M4aFiles.values(f.readBytes(), "©nam"))
            assertEquals(M4aFiles.chunks(before[i]), M4aFiles.chunks(f.readBytes()))
        }
        assertEquals(24, dir.list()!!.size)
    }
}
