package app.bobbee.music.online

import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.HttpResponseException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.exceptions.UnsupportedContentInCountryException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException

/**
 * What went wrong searching or playing on the YouTube page, in one short line (it shows in a snackbar), and whether
 * trying again can help (being
 * offline or asked to slow down can pass; an age limit or a region block won't).
 */
enum class OnlineProblem(val message: String, val retry: Boolean) {
    Offline("No connection. Check it and try again", true),
    Busy("YouTube asked Bobbee+ to slow down", true),
    AgeRestricted("This song is age-restricted on YouTube", false),
    Region("Not available in your country", false),
    Paid("This song needs a YouTube subscription", false),
    Private("This video is private", false),
    // Videos made for kids, for one, come back like this.
    Unavailable("YouTube won't let this song play here", false),
    Changed("YouTube changed something; update Bobbee+", false),
    Other("Something went wrong with YouTube", true),
    // Importing a playlist from a link.
    NotAPlaylist("That isn't a link to a YouTube playlist", false),
    PrivatePlaylist("That playlist is private or doesn't exist", false),
    Mix("Mixes are made as you listen, so they can't be imported", false),
    ;

    companion object {
        /** The problem behind [error], from the most specific cause in its chain. */
        fun of(error: Throwable): OnlineProblem {
            val chain = generateSequence(error) { it.cause }.take(12).toList()
            fun has(vararg types: Class<*>) = chain.any { e -> types.any { it.isInstance(e) } }
            return when {
                has(AgeRestrictedContentException::class.java) -> AgeRestricted
                has(GeographicRestrictionException::class.java, UnsupportedContentInCountryException::class.java) -> Region
                has(PaidContentException::class.java, YoutubeMusicPremiumContentException::class.java) -> Paid
                has(PrivateContentException::class.java) -> Private
                has(ReCaptchaException::class.java, SignInConfirmNotBotException::class.java) -> Busy
                chain.any { it is HttpResponseException && it.message.orEmpty().contains("429") } -> Busy
                streamStatus(chain) == 429 -> Busy
                has(ContentNotAvailableException::class.java) -> Unavailable
                // Before the extractor's own errors, which can wrap a lost connection.
                has(
                    java.net.UnknownHostException::class.java, java.net.ConnectException::class.java,
                    java.net.SocketTimeoutException::class.java, java.net.NoRouteToHostException::class.java,
                ) -> Offline
                // Another refusal from YouTube's servers: worth another try.
                has(HttpResponseException::class.java) -> Other
                // The extractor couldn't read what YouTube sent: its pages or player changed.
                has(ExtractionException::class.java) -> Changed
                // The stream itself refused: YouTube changed how streams are fetched.
                streamStatus(chain) == 403 -> Changed
                else -> Other
            }
        }

        /** The problem behind [error] while importing a playlist: one YouTube won't show is private or gone. */
        fun ofImport(error: Throwable): OnlineProblem = when (val p = of(error)) {
            Unavailable, Private -> PrivatePlaylist
            else -> p
        }

        /** The HTTP status the stream answered with, if the player's download was refused. */
        private fun streamStatus(chain: List<Throwable>): Int? = chain.firstNotNullOfOrNull {
            (it as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
        }
    }
}
