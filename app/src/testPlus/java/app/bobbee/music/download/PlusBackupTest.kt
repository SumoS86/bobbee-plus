package app.bobbee.music.download

import app.bobbee.music.data.BackupJson
import app.bobbee.music.data.OLD_APP
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bobbee+ restores the backups of the app it grew out of, which carry that app's name ([OLD_APP]), and Bobbee's, and
 * writes Bobbee's name itself, which Bobbee restores too, so data moves either way.
 */
class PlusBackupTest {
    /** A backup from [app] with the YouTube page's songs, history and playlists in it. */
    private fun backup(app: String) = JSONObject(
        """
        {"app":"$app","format":1,"exportedAt":1765000000000,
         "listens":[["/storage/emulated/0/Music/A/R/A - Song.m4a",1765000000001],["yt:dQw4w9WgXcQ",1765000000002]],
         "meta":[{"path":"/storage/emulated/0/Music/A/R/A - Song.m4a","liked":true,"rating":4,"lyricsOffsetMs":0}],
         "playlists":[{"name":"gym","created":9,"paths":["/storage/emulated/0/Music/A/R/A - Song.m4a","/storage/emulated/0/Music/gone.m4a"]}],
         "vibes":[],"savedQueues":[],"lyrics":[],"smartPlaylists":[],"hidden":[],
         "youtubeSongs":[{"path":"yt:dQw4w9WgXcQ","title":"Maple Leaf Rag","artist":"Scott Joplin","album":"","durationMs":213000,"thumbUrl":null,"savedAt":1765000000003}],
         "youtubePlays":[["yt:dQw4w9WgXcQ",1765000000002]],
         "youtubePlaylists":[{"name":"Runs","created":10,"source":null,"paths":["yt:dQw4w9WgXcQ"]}],
         "settings":{"player_seek_preview":true}}
        """.trimIndent(),
    )

    private fun restoresInFull(app: String) {
        val d = BackupJson.read(backup(app))
        assertEquals(2, d.listens.size)
        assertTrue(d.meta.single().liked)
        assertEquals("gym" to 2, d.playlists.single().let { it.first.name to it.second.size })
        assertEquals("Maple Leaf Rag", d.onlineTracks.single().title)
        assertEquals(1, d.onlinePlays.size)
        assertEquals("Runs" to listOf("yt:dQw4w9WgXcQ"), d.onlinePlaylists.single().let { it.first.name to it.second })
    }

    @Test fun aBackupFromTheOldAppRestores() = restoresInFull(OLD_APP)

    @Test fun aBobbeeBackupRestores() = restoresInFull("Bobbee")

    /** What Bobbee+ writes says Bobbee, which Bobbee itself (the same check) restores, and so does Bobbee+. */
    @Test fun itsOwnBackupsRestoreHereAndInBobbee() {
        val d = BackupJson.read(backup(OLD_APP))
        val written = BackupJson.write(d, 1765000000009)
        assertEquals("Bobbee", written.getString("app"))
        assertTrue(written.getString("app") in BackupJson.APPS)
        restoresInFull(written.getString("app"))
        assertEquals(d.copy(settings = null), BackupJson.read(written).copy(settings = null))
    }

    @Test(expected = IllegalArgumentException::class)
    fun otherFilesAreRefused() { BackupJson.read(backup("Something else")) }
}
