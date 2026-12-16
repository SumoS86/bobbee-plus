package app.bobbee.music

import app.bobbee.music.data.Settings
import app.bobbee.music.online.Online
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The YouTube page's paths, and that nothing is looked up while the page is off. */
class OnlineTest {
    @Test fun thePageIsOffUnlessTurnedOn() {
        assertFalse(Settings().pageYoutube)
    }

    @Test fun whileOffNothingIsLookedUp() {
        Online.enabled = false
        var asked = 0
        try {
            Online.stream("dQw4w9WgXcQ") { asked++; "https://example.invalid/" }
            fail("expected the lookup to be refused")
        } catch (_: IOException) {
        }
        assertEquals(0, asked)
    }

    @Test fun whileOnTheLookupRunsAndItsErrorsBecomeIoErrors() {
        Online.enabled = true
        try {
            assertEquals("https://stream", Online.stream("abc") { "https://stream" })
            try {
                Online.stream("abc") { throw IllegalStateException("This video is not available") }
                fail("expected an IOException")
            } catch (e: IOException) {
                assertEquals("This video is not available", e.message)
            }
        } finally {
            Online.enabled = false
        }
    }

    @Test fun pathsCarryTheVideoId() {
        val path = Online.pathFor("dQw4w9WgXcQ")
        assertEquals("yt:dQw4w9WgXcQ", path)
        assertTrue(Online.isOnline(path))
        assertEquals("dQw4w9WgXcQ", Online.videoId(path))
        assertFalse(Online.isOnline("/storage/emulated/0/Music/song.flac"))
        assertNull(Online.videoId("/storage/emulated/0/Music/song.flac"))
        assertNull(Online.videoId("yt:"))
    }

    @Test fun thumbnailsAskForTheSizeTheyNeed() {
        val small = "https://yt3.googleusercontent.com/abc=w120-h120-l90-rj"
        assertEquals("https://yt3.googleusercontent.com/abc=w544-h544-l90-rj", Online.sized(small, 544))
        // Addresses without a size are left alone.
        assertEquals("https://i.ytimg.com/vi/x/hqdefault.jpg", Online.sized("https://i.ytimg.com/vi/x/hqdefault.jpg", 544))
    }

    private fun song(path: String) = app.bobbee.music.data.Track(
        id = 1, title = path, artist = "", album = "", albumId = 1, albumArtist = "", durationMs = 1000, trackNumber = 0,
        discNumber = 1, year = 0, genre = "", path = path, folder = "", fileName = "a.mp3", mimeType = "audio/mpeg",
        sizeBytes = 0, bitrateKbps = 0, dateAdded = 0, dateModified = 0,
    )

    @Test fun aRestoredQueueKeepsOnlineSongsOnlyWhileThePageIsOn() {
        val paths = listOf("/m/a.mp3", "yt:known", "/m/gone.mp3", "yt:forgotten", "/m/b.mp3")
        val library = mapOf("/m/a.mp3" to song("/m/a.mp3"), "/m/b.mp3" to song("/m/b.mp3"))
        val kept = mapOf("yt:known" to song("yt:known"))
        val on = Online.restorable(paths, { library[it] }, { kept[it] }, onlineOn = true)
        assertEquals(listOf(0 to "/m/a.mp3", 1 to "yt:known", 4 to "/m/b.mp3"), on.map { (i, t) -> i to t.path })
        val off = Online.restorable(paths, { library[it] }, { kept[it] }, onlineOn = false)
        assertEquals(listOf(0 to "/m/a.mp3", 4 to "/m/b.mp3"), off.map { (i, t) -> i to t.path })
    }

    @Test fun thumbnailsAreNotFetchedWhileThePageIsOff() = kotlinx.coroutines.runBlocking {
        Online.enabled = false
        // An address nothing listens on: if it were tried, this would fail rather than return null.
        assertNull(app.bobbee.music.online.ThumbFetcher(app.bobbee.music.online.OnlineThumb("http://127.0.0.1:9/x.jpg")).fetch())
    }
}
