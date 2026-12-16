package app.bobbee.music.download

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Plain HttpURLConnection helpers for downloads, cover art and lyrics. */
object Net {
    /** A desktop browser, which is what YouTube's stream servers expect. */
    const val BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    /**
     * The network downloads go over (set by [Downloads]): null for the phone's default one. With "Only on Wi-Fi" it's
     * the Wi-Fi network itself, so a download can't slip onto mobile data when Wi-Fi goes: its connection fails instead,
     * and the song waits for Wi-Fi. It throws [NoWifi] when there's no Wi-Fi to use.
     */
    @Volatile var network: () -> android.net.Network? = { null }

    fun open(url: String, ua: String = BROWSER_UA, headers: Map<String, String> = emptyMap()): HttpURLConnection =
        (network()?.openConnection(URL(url)) ?: URL(url).openConnection()).let { it as HttpURLConnection }.apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", ua)
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }

    /** The body of [url], or null on 404. Other failures throw. */
    fun getText(url: String, ua: String): String? {
        val conn = open(url, ua)
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IOException("HTTP $code from ${URL(url).host}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    fun getBytes(url: String): ByteArray {
        val conn = open(url)
        try {
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode} from ${URL(url).host}")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}

/** "Only on Wi-Fi" is on and there's no Wi-Fi: nothing is sent, and the download waits. */
class NoWifi : IOException("Waiting for Wi-Fi")
