package app.bobbee.music.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "One folder for this playlist": a safe folder name, and file names that keep the playlist's order. */
class PlaylistFolderTest {
    private fun tags(title: String, artist: String = "Artist") = Tags(title, listOf(artist), "Album", artist, null, null, 3, 12)

    @Test fun typedNamesAreMadeSafe() {
        assertEquals("Gym mix", Meta.folderName("Gym mix"))
        // Slashes go, so it's always one folder straight under Music; emoji and accents stay.
        assertEquals("ACDC 🔥 Caféhits", Meta.folderName("AC/DC 🔥 Café\\hits"))
        assertEquals("What", Meta.folderName("Wh:a*t?\"<>|"))
        // Dots and spaces at the ends (a leading dot would hide the folder), and ".." on its own.
        assertEquals("hidden", Meta.folderName("  ..hidden.. "))
        assertNull(Meta.folderName(".."))
        assertNull(Meta.folderName("/ / /"))
        assertNull(Meta.folderName("   "))
        // A name a memory card won't take.
        assertEquals("CON_", Meta.folderName("CON"))
        assertEquals("nul.txt_", Meta.folderName("nul.txt"))
        assertEquals("Console", Meta.folderName("Console"))
        // Tabs and runs of spaces.
        assertEquals("a b", Meta.folderName("a\t \tb"))
    }

    @Test fun longNamesAreCutWithoutBreakingACharacter() {
        val long = Meta.folderName("x".repeat(300))!!
        assertEquals(100, long.length)
        // Emoji are four bytes each: the byte limit (180) comes first, and no emoji is cut in half.
        val emoji = Meta.folderName("🎵".repeat(80))!!
        assertEquals(45, emoji.codePointCount(0, emoji.length))
        assertTrue(emoji.toByteArray().size <= 180)
        assertFalse(Character.isHighSurrogate(emoji.last()))
    }

    @Test fun theFolderIsAlwaysUnderMusic() {
        assertEquals("Music/Gym mix/", Meta.playlistFolder("Gym mix"))
        assertTrue(Meta.underMusic("Music/Gym mix/"))
        assertTrue(Meta.underMusic("Music/A/B/"))
        assertFalse(Meta.underMusic("Music/../Download/"))
        assertFalse(Meta.underMusic("Download/x/"))
        assertFalse(Meta.underMusic("Music/x"))
        for (bad in listOf("a/b", "..", ".", "")) {
            assertTrue(bad, runCatching { Meta.playlistFolder(bad) }.isFailure)
        }
    }

    @Test fun filesAreNumberedInThePlaylistsOrder() {
        assertEquals("01 - Artist - Song.m4a", Meta.playlistFileName(1, tags("Song"), "m4a"))
        assertEquals("12 - A, B - Song.opus", Meta.playlistFileName(12, Tags("Song", listOf("A", "B"), null, "A", null, null, null, null), "opus"))
        assertEquals("100 - Artist - Song.mp3", Meta.playlistFileName(100, tags("Song"), "mp3"))
        // Characters a file can't have become underscores.
        assertEquals("02 - AC_DC - What_.flac", Meta.playlistFileName(2, tags("What?", "AC/DC"), "flac"))
        // A clash: the YouTube title's telling words, then (2) on.
        val names = Meta.playlistFileNames(3, tags("Song"), "Artist - Song (Dance Practice Video)", "m4a")
        assertEquals(listOf("03 - Artist - Song.m4a", "03 - Artist - Song (Dance Practice).m4a", "03 - Artist - Song (2).m4a"), names.take(3))
        // vc9: "(Live Video)" keeps "(Live)" in the title itself, so there's nothing more to tell.
        val live = Meta.playlistFileNames(3, tags("Song (Live)"), "Artist - Song (Live Video)", "m4a")
        assertEquals(listOf("03 - Artist - Song (Live).m4a", "03 - Artist - Song (Live) (2).m4a"), live.take(2))
    }

    @Test fun veryLongFileNamesFit() {
        val name = Meta.playlistFileName(7, tags("🎶".repeat(200), "Someone with a long name ".repeat(10)), "m4a")
        assertTrue(name, name.toByteArray().size <= 240)
        assertTrue(name.startsWith("07 - Someone"))
        assertTrue(name.endsWith(".m4a"))
        Meta.playlistFileNames(7, tags("🎶".repeat(200)), "x (Live)", "m4a").forEach { assertTrue(it, it.toByteArray().size <= 240) }
    }

    @Test fun aSongOnItsOwnGoesAfterTheLastNumber() {
        assertEquals(1, Meta.nextNumber(emptyList()))
        assertEquals(31, Meta.nextNumber(listOf("01 - a - b.m4a", "30 - c - d.opus", "cover.jpg", "7 days.mp3")))
        assertEquals(101, Meta.nextNumber(listOf("100 - a - b.m4a", "99 - a - b.m4a")))
    }

    @Test fun relativeFolders() {
        assertEquals("Music/Gym mix/", relativeFolder("/storage/emulated/0/Music/Gym mix/01 - A - B.m4a"))
        assertEquals("Music/A/B/", relativeFolder("/storage/emulated/0/Music/A/B/x.m4a"))
        assertEquals("Music/", relativeFolder("/storage/emulated/0/Music/x.m4a"))
    }
}
