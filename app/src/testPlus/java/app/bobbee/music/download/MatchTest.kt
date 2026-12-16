package app.bobbee.music.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A song already in the library from elsewhere: the same title once cleaned, first artist and length (±2 s). */
class MatchTest {
    private val ownFile = Match.File("/Music/Franz Schubert/Songs/08 - Ave Maria.m4a", "Ave Maria (feat. Clara Schumann and Franz Liszt)", "Franz Schubert, Clara Schumann, Franz Liszt", 248_000)
    private val faure = Match.File("/Music/Fauré/x/Pavane.opus", "Pavane", "Fauré", 261_000)

    @Test fun theSameSongMatches() {
        assertEquals(ownFile, Match.find(listOf(faure, ownFile), "Ave Maria (feat. Clara Schumann and Franz Liszt)", "Franz Schubert, Clara Schumann", 249_500))
        // Case and accents don't count, and nor does the video title's noise.
        assertEquals(faure, Match.find(listOf(ownFile, faure), "PAVANE (Official Music Video)", "faure", 262_000))
        assertEquals(faure, Match.find(listOf(faure), "Pavane", "Faure feat. Someone", 261_000))
    }

    @Test fun twoSecondsEitherWay() {
        assertEquals(faure, Match.find(listOf(faure), "Pavane", "Fauré", 263_000))
        assertEquals(faure, Match.find(listOf(faure), "Pavane", "Fauré", 259_000))
        assertNull(Match.find(listOf(faure), "Pavane", "Fauré", 263_001))
        assertNull(Match.find(listOf(faure), "Pavane", "Fauré", 258_999))
    }

    @Test fun anotherTitleOrArtistDoesnt() {
        assertNull(Match.find(listOf(faure), "Pavane (Live)", "Fauré", 261_000))
        assertNull(Match.find(listOf(faure), "Pavane", "Pavlova", 261_000))
        // The first artist counts: the same song credited to its second artist first isn't taken as it.
        assertNull(Match.find(listOf(ownFile), "Ave Maria (feat. Clara Schumann and Franz Liszt)", "Clara Schumann", 248_000))
    }

    @Test fun withoutALengthNothingMatches() {
        assertNull(Match.find(listOf(faure), "Pavane", "Fauré", 0))
        assertNull(Match.find(listOf(faure.copy(durationMs = 0)), "Pavane", "Fauré", 261_000))
    }

    @Test fun firstArtists() {
        assertEquals("A", Match.firstArtist("A, B"))
        assertEquals("A", Match.firstArtist("A feat. B"))
        assertEquals("A", Match.firstArtist("A & B"))
        assertEquals("A", Match.firstArtist("A ft B"))
        assertEquals("Old Mister X", Match.firstArtist("Old Mister X"))
        assertEquals("Nora xix", Match.firstArtist("Nora xix"))
    }

    @Test fun thePreferredCopyGoesFirst() {
        val copy = faure.copy(path = "/Music/Gym mix/01 - Fauré - Pavane.opus")
        assertEquals(copy, Match.find(listOf(faure, copy), "Pavane", "Fauré", 261_000) { it.path.contains("Gym mix") })
    }
}
