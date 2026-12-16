package app.bobbee.music.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The download service's start-or-stop decisions, including starts that come while the workers wind down. */
class RunGateTest {
    @Test fun aStartLaunchesWorkersAndTheyStopWithItsId() {
        val g = RunGate()
        assertTrue(g.start(1))
        g.round()
        assertEquals(1, g.idle())
        assertFalse(g.isRunning)
    }

    /** The bug: a start while the workers were finishing their last round found them "running" and was lost. */
    @Test fun aStartDuringTheLastRoundSendsTheWorkersRoundAgain() {
        val g = RunGate()
        assertTrue(g.start(1))
        g.round()
        // The workers have found nothing more to do; before they stop, a song is queued.
        assertFalse("the running workers take it", g.start(2))
        assertNull("so they go round again instead of stopping", g.idle())
        g.round()
        assertEquals(2, g.idle())
    }

    @Test fun aStartAfterTheyStoppedLaunchesNewWorkers() {
        val g = RunGate()
        g.start(1); g.round()
        assertEquals(1, g.idle())
        assertTrue(g.start(2))
        g.round()
        assertEquals(2, g.idle())
    }

    @Test fun startsDuringARoundAreAllCoveredByTheNextOne() {
        val g = RunGate()
        g.start(1); g.round()
        repeat(5) { assertFalse(g.start(2 + it)) }
        assertNull(g.idle())
        g.round()
        assertEquals("stops with the latest start's id", 6, g.idle())
    }
}
