package app.bobbee.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySourcesTest {
    @Test fun tappingATagTurnsItOffOrOn() {
        assertEquals(HistorySources.YouTube, HistorySources.Both.toggleYourMusic())
        assertEquals(HistorySources.YourMusic, HistorySources.Both.toggleYoutube())
        assertEquals(HistorySources.Both, HistorySources.YouTube.toggleYourMusic())
        assertEquals(HistorySources.Both, HistorySources.YourMusic.toggleYoutube())
    }

    /** One stays on: turning off the last one turns the other on. */
    @Test fun turningOffTheLastOneTurnsTheOtherOn() {
        assertEquals(HistorySources.YouTube, HistorySources.YourMusic.toggleYourMusic())
        assertEquals(HistorySources.YourMusic, HistorySources.YouTube.toggleYoutube())
        HistorySources.entries.forEach { s ->
            listOf(s.toggleYourMusic(), s.toggleYoutube()).forEach { t -> assertTrue("$s → $t", t.yourMusic || t.youtube) }
        }
    }

    @Test fun eachShowsItsOwnListens() {
        assertTrue(HistorySources.YourMusic.shows("/music/a.flac"))
        assertFalse(HistorySources.YourMusic.shows("yt:abc"))
        assertTrue(HistorySources.YouTube.shows("yt:abc"))
        assertFalse(HistorySources.YouTube.shows("/music/a.flac"))
        assertTrue(HistorySources.Both.shows("yt:abc") && HistorySources.Both.shows("/music/a.flac"))
    }
}
