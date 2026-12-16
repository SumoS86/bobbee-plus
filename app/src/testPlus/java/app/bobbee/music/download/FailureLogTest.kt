package app.bobbee.music.download

import app.bobbee.music.online.OnlineProblem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.HttpResponseException

/** What the log says when a download fails: the error's class and message, and its causes'. */
class FailureLogTest {
    @Test fun aRefusalFromYouTubeLogsWhatItSaid() {
        // The kind behind the generic row: YouTube's servers refused, and the row shows only "Something went wrong".
        val e = HttpResponseException("HTTP error code: 403")
        assertEquals(OnlineProblem.Other, OnlineProblem.of(e))
        assertEquals("org.schabi.newpipe.extractor.exceptions.HttpResponseException: HTTP error code: 403", Downloads.failureLog(e))
    }

    @Test fun causesFollowInOrder() {
        val e = java.io.IOException("Couldn't fetch the stream", HttpResponseException("HTTP error code: 403"))
        assertEquals(
            "java.io.IOException: Couldn't fetch the stream / caused by " +
                "org.schabi.newpipe.extractor.exceptions.HttpResponseException: HTTP error code: 403",
            Downloads.failureLog(e),
        )
    }

    @Test fun oneWithoutAMessageSaysSo() {
        assertEquals("java.lang.IllegalStateException: (no message)", Downloads.failureLog(IllegalStateException()))
    }

    @Test fun causesThatLoopStop() {
        val a = ExtractionException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        assertEquals(8, Downloads.failureLog(a).split(" / caused by ").size)
    }
}
