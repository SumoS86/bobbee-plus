package app.bobbee.music.download

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A record in downloads.db makes a file Bobbee+'s only while it still names that very file. */
class OwnedTest {
    private val music = "/storage/emulated/0/Music/"
    private fun saved(path: String, id: Int) = SavedEntity("dQw4w9WgXcQ", "M4A", music + path, "content://media/external_primary/audio/media/$id", 0)

    @Test fun aRecordWhoseIdNowBelongsToAnotherFileIsForgotten() {
        // Bobbee+ saved the song as id 41. downloads.db came along to a new phone (or back from a backup), where the
        // media index gave id 41 to one of the user's own songs: "Download again" must not delete it, a folder
        // download must not copy it in, and the song must not be skipped as Bobbee+'s.
        val record = saved("Scott Joplin/Piano Rags/Maple Leaf Rag.m4a", 41)
        val index = mapOf(record.uri to music + "Old phone/song05.mp3")
        assertFalse(Owned.still(record, index[record.uri]))
    }

    @Test fun aRecordWhoseFileIsGoneIsForgotten() {
        val record = saved("Scott Joplin/Piano Rags/Maple Leaf Rag.m4a", 41)
        assertFalse(Owned.still(record, null))
    }

    @Test fun theSameFileStaysBobbeePlussWhateverTheCase() {
        val record = saved("Scott Joplin/Piano Rags/Maple Leaf Rag.m4a", 41)
        assertTrue(Owned.still(record, record.path))
        // The phone's storage ignores case, so a folder spelt differently since is still the same file.
        assertTrue(Owned.still(record, music + "scott joplin/Piano Rags/maple leaf rag.M4A"))
        // A file of the same name in another folder isn't.
        assertFalse(Owned.still(record, music + "Gym mix/Maple Leaf Rag.m4a"))
    }
}
