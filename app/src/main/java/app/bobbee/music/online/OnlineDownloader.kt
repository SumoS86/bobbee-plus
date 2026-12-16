package app.bobbee.music.online

import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The extractor's HTTP layer, on the platform's own HttpURLConnection (as the lyrics lookup does), so the YouTube page
 * needs no HTTP library of its own. Only ever called while the page is switched on.
 */
internal class OnlineDownloader : Downloader() {
    override fun execute(request: Request): Response {
        val url = request.url()
        val conn = (network.get()?.openConnection(URL(url)) ?: URL(url).openConnection()) as HttpURLConnection // Bobbee+
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = true
            conn.requestMethod = request.httpMethod()
            // A plain desktop browser, which is what the extractor's requests are shaped for; it sets its own where it needs one.
            conn.setRequestProperty("User-Agent", USER_AGENT)
            request.localization()?.let { conn.setRequestProperty("Accept-Language", it.localizationCode) }
            request.headers().forEach { (name, values) ->
                if (values.isNotEmpty()) conn.setRequestProperty(name, values.joinToString(", "))
            }
            request.dataToSend()?.let { body ->
                conn.doOutput = true
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            // YouTube answers a client it thinks is a robot with "Too Many Requests" and a captcha page.
            if (code == 429) throw ReCaptchaException("reCaptcha challenge requested", url)
            val body = (if (code >= 400) conn.errorStream else conn.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val headers = conn.headerFields.filterKeys { it != null }
            return Response(code, conn.responseMessage, headers, body, conn.url.toString())
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /**
         * The network this thread's lookups go over; null (as it always is in Bobbee) for the phone's default one. The
         * extractor asks on the calling thread, so one lookup can be bound to a network without touching any other.
         */
        internal val network = ThreadLocal<android.net.Network?>() // Bobbee+

        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    }
}
