package app.bobbee.music.download

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsTest {
    private fun rec(artist: String, track: String, dur: Double, synced: String?, plain: String?) = JSONObject()
        .put("artistName", artist).put("trackName", track).put("duration", dur)
        .put("syncedLyrics", synced ?: JSONObject.NULL).put("plainLyrics", plain ?: JSONObject.NULL)

    @Test fun picksCloseSynced() {
        val l = LyricsClient.pick(listOf(
            rec("Franz Schubert", "Ave Maria (Radio Edit)", 248.0, "[00:01.00] a", "a"),
            rec("Franz Schubert", "Ave Maria", 369.0, "[00:01.00] b", "b"),
        ), "Franz Schubert", "Ave Maria", 369)!!
        assertEquals("[00:01.00] b", l.synced)
    }

    @Test fun differentEditDropsTimings() {
        val l = LyricsClient.pick(listOf(rec("Franz Schubert", "Ave Maria", 248.0, "[00:01.00] words", null)), "Franz Schubert", "Ave Maria", 369)!!
        assertNull(l.synced)
        assertEquals("words", l.plain)
    }

    @Test fun wrongArtistIgnored() {
        assertNull(LyricsClient.pick(listOf(rec("Someone", "Ave Maria", 369.0, null, "x")), "Franz Schubert", "Ave Maria", 369))
    }

    @Test fun simplify() {
        assertEquals("Greensleeves", LyricsClient.simplifyTitle("Greensleeves - Remastered 2009"))
        assertEquals("Ave Maria", LyricsClient.simplifyTitle("Ave Maria (feat. Clara Schumann)"))
    }

    @Test fun exactLookupThenSearch() {
        val asked = mutableListOf<String>()
        val client = LyricsClient("test") { url ->
            asked += url
            if ("/get?" in url) null else "[" + rec("Band", "Song", 200.0, "[00:01.00] hi", "hi") + "]"
        }
        assertEquals("synced", client.find("Band", "Song", "Album", 200)!!.kind)
        assertEquals(2, asked.size)
    }
}
