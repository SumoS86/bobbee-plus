package app.bobbee.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupMergeTest {
    @Test fun aPlaylistRenamedHereIsStillTheSameOne() {
        assertTrue(BackupMerge.alreadyHere(listOf("Road trip 2026" to 42L), "Road trip", 42))
        assertFalse(BackupMerge.alreadyHere(listOf("Road trip" to 41L), "Road trip", 42))
    }

    @Test fun twoMadeAtTheSameMomentAreToldApartByName() {
        val here = listOf("A" to 7L, "B" to 7L)
        assertTrue(BackupMerge.alreadyHere(here, "B", 7))
        assertFalse(BackupMerge.alreadyHere(here, "C", 7))
    }

    @Test fun theMessageNamesWhatCameAcross() {
        assertEquals("Restored 1,234 listens, 5 playlists and 3 YouTube playlists", BackupMerge.message(Keeping.Restored(1234, 5, 0, youtubePlaylists = 3)))
        assertEquals("Restored 1 YouTube playlist and 2 YouTube plays", BackupMerge.message(Keeping.Restored(0, 0, 0, youtubePlaylists = 1, youtubePlays = 2)))
        assertEquals("Restored 4 saved YouTube songs", BackupMerge.message(Keeping.Restored(0, 0, 9, youtubeSaved = 4)))
        assertEquals("Nothing new in that backup: it's all here already", BackupMerge.message(Keeping.Restored(0, 0, 0)))
        assertEquals("Restored 2 listens (1 setting couldn't be read)", BackupMerge.message(Keeping.Restored(2, 0, 0, settingsUnread = 1)))
        assertEquals("Restored 2 listens (3 settings couldn't be read)", BackupMerge.message(Keeping.Restored(2, 0, 0, settingsUnread = 3)))
        assertEquals("Restored 2 listens (its settings couldn't be read)", BackupMerge.message(Keeping.Restored(2, 0, 0, settingsUnread = Keeping.ALL_SETTINGS)))
    }
}
