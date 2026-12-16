package app.bobbee.music

import app.bobbee.music.online.OnlineProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.HttpResponseException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.IOException
import java.net.UnknownHostException

/** Each failure on the YouTube page gets the right one-line explanation, however deeply it's wrapped. */
class OnlineProblemTest {
    // The player sees the extractor's errors wrapped in an IOException (see Online.stream), inside its own.
    private fun asThePlayerSeesIt(e: Throwable) = RuntimeException("Source error", IOException(e.message, e))

    @Test fun contentLimitsAreNamed() {
        assertEquals(OnlineProblem.AgeRestricted, OnlineProblem.of(asThePlayerSeesIt(AgeRestrictedContentException("age"))))
        assertEquals(OnlineProblem.Region, OnlineProblem.of(asThePlayerSeesIt(GeographicRestrictionException("region"))))
        // "Made for kids" videos come back as plainly unavailable.
        assertEquals(OnlineProblem.Unavailable, OnlineProblem.of(asThePlayerSeesIt(ContentNotAvailableException("Got error UNPLAYABLE: \"This video is not available\""))))
    }

    @Test fun beingBlockedOrRateLimitedSaysToWait() {
        assertEquals(OnlineProblem.Busy, OnlineProblem.of(ReCaptchaException("reCaptcha challenge requested", "https://www.youtube.com")))
        assertEquals(OnlineProblem.Busy, OnlineProblem.of(SignInConfirmNotBotException("Sign in to confirm you're not a bot")))
        assertEquals(OnlineProblem.Busy, OnlineProblem.of(HttpResponseException("HTTP error 429")))
        assertEquals(OnlineProblem.Other, OnlineProblem.of(HttpResponseException("HTTP error 500")))
    }

    @Test fun noConnectionIsOfflineEvenWhenWrapped() {
        assertEquals(OnlineProblem.Offline, OnlineProblem.of(UnknownHostException("www.youtube.com")))
        assertEquals(OnlineProblem.Offline, OnlineProblem.of(ParsingException("Could not get page", UnknownHostException("www.youtube.com"))))
    }

    @Test fun anythingTheExtractorCantReadMeansYouTubeChanged() {
        val p = OnlineProblem.of(asThePlayerSeesIt(ParsingException("Could not get video id")))
        assertEquals(OnlineProblem.Changed, p)
        assertEquals("YouTube changed something; update Bobbee+", p.message)
    }

    @Test fun onlyPassingProblemsOfferARetry() {
        assertTrue(OnlineProblem.Offline.retry)
        assertTrue(OnlineProblem.Busy.retry)
        assertFalse(OnlineProblem.AgeRestricted.retry)
        assertFalse(OnlineProblem.Region.retry)
        assertFalse(OnlineProblem.Unavailable.retry)
    }
}
