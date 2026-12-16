package app.bobbee.music.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The name of the app this one grew out of, which its backups carry (see BackupJson.APPS). */
internal const val OLD_APP = "Lantern" // rename:keep

/**
 * A backup exactly as the old app's 0.9.5 wrote it (no hidden list, settings by their DataStore key names) still
 * restores in full: its listens, likes, playlists, vibes, saved queues, lyrics, smart playlists and settings. It carries
 * the old app's name ([OLD_APP]).
 */
class OldBackupTest {
    private val old = """
        {"app":"$OLD_APP","format":1,"exportedAt":1763900000000,
         "listens":[["/storage/emulated/0/Music/a.flac",1763800000000],["/storage/emulated/0/Music/b.mp3",1763800300000]],
         "meta":[{"path":"/storage/emulated/0/Music/a.flac","liked":true,"rating":5,"lyricsOffsetMs":-250}],
         "playlists":[{"name":"Road trip","created":1763000000000,"paths":["/storage/emulated/0/Music/b.mp3","/storage/emulated/0/Music/a.flac"]}],
         "vibes":[["/storage/emulated/0/Music/a.flac","late night",1763100000000]],
         "savedQueues":[{"name":"Morning","created":1763200000000,"paths":["/storage/emulated/0/Music/a.flac"],"index":0}],
         "lyrics":[{"path":"/storage/emulated/0/Music/a.flac","kind":"synced","text":"[00:01.00]Hello","source":"Yours","fetchedAt":1763300000000}],
         "smartPlaylists":[{"name":"Loved","created":1763400000000,"rules":{"matchAll":true,"rules":[],"sort":"MostPlayed","limit":0}}],
         "settings":{"theme_mode":{"t":"s","v":"Dark"},"pure_black":{"t":"b","v":false},"listen_percent":{"t":"i","v":60},
                     "crossfade":{"t":"b","v":true},"fade_between_seconds":{"t":"i","v":6},"lyrics_online":{"t":"b","v":true},
                     "page_youtube":{"t":"b","v":true},"queue_paths":{"t":"s","v":"/should/stay/out"}}}
    """.trimIndent()

    @Test fun `a 0_9_5 backup reads in full`() {
        val d = BackupJson.read(JSONObject(old))
        assertEquals(2, d.listens.size)
        assertTrue(d.meta.single().liked)
        assertEquals(-250L, d.meta.single().lyricsOffsetMs)
        assertEquals("Road trip" to listOf("/storage/emulated/0/Music/b.mp3", "/storage/emulated/0/Music/a.flac"), d.playlists.single().let { it.first.name to it.second })
        assertEquals("late night", d.vibes.single().vibe)
        assertEquals("Morning", d.savedQueues.single().name)
        assertEquals("[00:01.00]Hello", d.ownLyrics.single().text)
        assertEquals("Loved", d.smartPlaylists.single().name)
        assertTrue(d.hidden.isEmpty())
        // From before 0.12.1, when backups left out the YouTube page.
        assertTrue(d.onlineTracks.isEmpty() && d.onlinePlays.isEmpty() && d.onlinePlaylists.isEmpty())
    }

    @Test fun `its settings come across`() {
        val p = mutablePreferencesOf()
        settingsFromJson(p, BackupJson.read(JSONObject(old)).settings!!)
        val s = parseSettings(p)
        assertEquals(ThemeMode.Dark, s.themeMode)
        assertEquals(false, s.pureBlack)
        assertEquals(60, s.listenPercent)
        assertTrue(s.crossfade)
        assertEquals(6, s.fadeBetweenSeconds)
        assertTrue(s.lyricsOnline)
        assertTrue(s.pageYoutube)
        // The saved queue never comes from a backup.
        assertTrue(p.asMap().keys.none { it.name.startsWith("queue_") })
    }
}
