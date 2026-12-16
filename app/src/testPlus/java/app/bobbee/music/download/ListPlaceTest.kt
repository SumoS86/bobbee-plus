package app.bobbee.music.download

import org.junit.Assert.assertEquals
import org.junit.Test

/** "Add to a playlist": songs go in the set's order whatever order they finish in, and a retried one slots back in. */
class ListPlaceTest {
    /** Adds songs at [places] in that order to [start] (null: not this set's), as the downloads finish. */
    private fun fill(start: List<Int?>, places: List<Int>): List<Int?> {
        val list = start.toMutableList()
        for (p in places) list.add(ListPlace.index(list, p), p)
        return list
    }

    @Test fun theSetsOrderWhateverOrderTheyFinishIn() {
        assertEquals(listOf(0, 1, 2, 3, 4), fill(emptyList(), listOf(1, 0, 3, 2, 4)))
        assertEquals(listOf(0, 1, 2, 3, 4), fill(emptyList(), listOf(4, 3, 2, 1, 0)))
    }

    @Test fun anExistingPlaylistKeepsItsSongsAndTheSetGoesAtTheEnd() {
        assertEquals(listOf(null, null, 0, 1, 2), fill(listOf(null, null), listOf(2, 0, 1)))
    }

    /** Song 2 failed: the rest close up; tried again, it goes between 1 and 3. */
    @Test fun aRetriedSongGoesWhereItBelongs() {
        val without = fill(emptyList(), listOf(0, 1, 3, 4))
        assertEquals(listOf(0, 1, 3, 4), without)
        assertEquals(listOf(0, 1, 2, 3, 4), fill(without, listOf(2)))
        // The first one failing and coming back later goes first.
        assertEquals(listOf(0, 1, 2), fill(fill(emptyList(), listOf(1, 2)), listOf(0)))
    }

    /** A song the user adds while the set downloads isn't split from or mixed into the set: the set stays together. */
    @Test fun otherSongsAddedMeanwhile() {
        val list = fill(emptyList(), listOf(0, 1)).toMutableList()
        list += null // the user adds a song at the end while the set downloads
        assertEquals(listOf(0, 1, 2, 5, null), fill(list, listOf(5, 2)))
    }
}
