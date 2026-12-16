package app.bobbee.music

import app.bobbee.music.online.OnlineProblem
import app.bobbee.music.online.PlaylistLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import java.net.UnknownHostException

/** Pasted YouTube playlist links, in the shapes people copy them. */
class PlaylistLinkTest {
    private val id = "PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI"

    @Test fun everyYouTubeHostWorks() {
        assertEquals(id, PlaylistLink.id("https://www.youtube.com/playlist?list=$id"))
        assertEquals(id, PlaylistLink.id("https://youtube.com/playlist?list=$id&si=abc123"))
        assertEquals(id, PlaylistLink.id("https://m.youtube.com/playlist?list=$id"))
        assertEquals(id, PlaylistLink.id("https://music.youtube.com/playlist?list=$id&feature=share"))
        // A song played inside a playlist, and the short links the share sheet gives.
        assertEquals(id, PlaylistLink.id("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=$id&index=3"))
        assertEquals(id, PlaylistLink.id("https://youtu.be/dQw4w9WgXcQ?list=$id"))
        // Pasted without https://, with spaces round it, or with text after it.
        assertEquals(id, PlaylistLink.id("  youtube.com/playlist?list=$id  "))
        assertEquals(id, PlaylistLink.id("music.youtube.com/playlist?list=$id Check this out"))
        // YouTube Music's album playlists.
        assertEquals("OLAK5uy_kx9iu2Gw9jRVVJ06KpE3SNnyDN3Yw0tzk", PlaylistLink.id("https://music.youtube.com/playlist?list=OLAK5uy_kx9iu2Gw9jRVVJ06KpE3SNnyDN3Yw0tzk"))
    }

    @Test fun otherLinksAreNotPlaylists() {
        assertNull(PlaylistLink.id("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(PlaylistLink.id("https://example.com/playlist?list=$id"))
        assertNull(PlaylistLink.id("https://youtube.com.evil.example/playlist?list=$id"))
        assertNull(PlaylistLink.id("ftp://youtube.com/playlist?list=$id"))
        assertNull(PlaylistLink.id("https://www.youtube.com/playlist?list=<script>"))
        assertNull(PlaylistLink.id(""))
        assertNull(PlaylistLink.id("not a link"))
    }

    @Test fun mixesAreToldApart() {
        assertTrue(PlaylistLink.isMix("RDdQw4w9WgXcQ"))
        assertTrue(PlaylistLink.isMix("RDCLAK5uy_lBNUteBRencHzKelu5iDHwLF6mYqjL-JU"))
        assertTrue(PlaylistLink.isMix("RDAMVMdQw4w9WgXcQ"))
        assertFalse(PlaylistLink.isMix(id))
    }

    @Test fun watchLaterAndLikesArePrivate() {
        assertEquals("WL", PlaylistLink.id("https://www.youtube.com/playlist?list=WL"))
        assertTrue(PlaylistLink.isPersonal("WL"))
        assertTrue(PlaylistLink.isPersonal("LL"))
        assertTrue(PlaylistLink.isPersonal("LM"))
        assertFalse(PlaylistLink.isPersonal(id))
    }

    @Test fun importProblemsSayWhatHappened() {
        // A private or missing playlist comes back from YouTube as unavailable content.
        assertEquals(OnlineProblem.PrivatePlaylist, OnlineProblem.ofImport(ContentNotAvailableException("Got error: \"This playlist is private\"")))
        assertEquals(OnlineProblem.Offline, OnlineProblem.ofImport(UnknownHostException("www.youtube.com")))
        assertFalse(OnlineProblem.PrivatePlaylist.retry)
        assertTrue(OnlineProblem.Offline.retry)
    }
}
