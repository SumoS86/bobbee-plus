package app.bobbee.music.online

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A song found on YouTube: enough to list it, queue it and show it in the player. */
data class OnlineItem(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val thumbUrl: String?,
)

/**
 * Searching YouTube and finding a song's audio, through the extractor. Nothing here runs, and the extractor isn't even
 * set up, until the YouTube page is used: [start] happens on the first search or stream lookup.
 */
internal object YouTube {
    @Volatile private var started = false

    private fun start() {
        if (started) return
        synchronized(this) {
            if (started) return
            val locale = Locale.getDefault()
            NewPipe.init(OnlineDownloader(), Localization.fromLocale(locale), ContentCountry(locale.country.ifEmpty { "US" }))
            started = true
        }
    }

    /** Songs matching [query], from YouTube Music's song results (clean titles and artists). */
    suspend fun search(query: String): List<OnlineItem> = withContext(Dispatchers.IO) {
        start()
        val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "")
        extractor.fetchPage()
        extractor.initialPage.items.filterIsInstance<StreamInfoItem>().mapNotNull { it.toOnline() }
    }

    /** A YouTube playlist read for importing: its name, its songs, and [cut] when it had more than the number asked for. */
    class Playlist(val name: String, val items: List<OnlineItem>, val cut: Boolean)

    /**
     * The playlist [id] (public or unlisted), read page by page until [limit] songs, telling [progress] how many so far.
     * Songs that can't be played there (private or deleted ones, which have no channel or length) are left out.
     * Cancelling stops it between pages.
     */
    suspend fun playlist(id: String, limit: Int, progress: (Int) -> Unit): Playlist = withContext(Dispatchers.IO) {
        start()
        val extractor = ServiceList.YouTube.getPlaylistExtractor(PlaylistLink.url(id))
        extractor.fetchPage()
        val found = LinkedHashMap<String, OnlineItem>()
        var cut = false
        var page = extractor.initialPage
        while (true) {
            page.items.filterIsInstance<StreamInfoItem>()
                .filterNot { it.uploaderName.isNullOrBlank() && it.duration <= 0 }
                .mapNotNull { it.toOnline() }
                .forEach {
                    when {
                        it.videoId in found -> {}
                        found.size < limit -> found[it.videoId] = it
                        else -> cut = true
                    }
                }
            progress(found.size)
            if (found.size >= limit && page.hasNextPage()) cut = true
            if (found.size >= limit || !page.hasNextPage()) break
            ensureActive()
            page = extractor.getPage(page.nextPage)
        }
        Playlist(extractor.name.orEmpty().ifBlank { "YouTube playlist" }, found.values.toList(), cut)
    }

    private fun StreamInfoItem.toOnline(): OnlineItem? {
        val id = runCatching { ServiceList.YouTube.streamLHFactory.getId(url) }.getOrNull() ?: return null
        return OnlineItem(
            videoId = id,
            title = name,
            // Auto-generated artist channels are called "Artist - Topic".
            artist = uploaderName.orEmpty().removeSuffix(" - Topic"),
            durationMs = duration.coerceAtLeast(0) * 1000,
            thumbUrl = thumbnails.maxByOrNull { it.width }?.url,
        )
    }

    // Stream addresses last a few hours and belong to this phone's session, so they're only ever kept in memory.
    private val streams = ConcurrentHashMap<String, Pair<String, Long>>()

    /**
     * Drops [videoId]'s stream address, so the next look finds a fresh one: YouTube refused the one it had (it expired
     * early, or the phone's address changed, as it does between Wi-Fi and mobile data).
     */
    fun forgetStream(videoId: String) {
        streams.keys.removeAll { it.startsWith("$videoId/") }
    }

    /**
     * Where [videoId]'s audio is right now: the best audio-only stream that can be read straight through. Blocking
     * (network); the player calls it from its loading thread, as it opens the song.
     */
    fun streamUrl(videoId: String, quality: app.bobbee.music.data.OnlineQuality): String {
        val key = "$videoId/${quality.name}"
        val now = System.currentTimeMillis()
        streams[key]?.let { (url, until) -> if (now < until) return url }
        start()
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        val audio = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl }
            .sortedBy { if (it.averageBitrate > 0) it.averageBitrate else it.bitrate }
            .let { s ->
                when (quality) {
                    app.bobbee.music.data.OnlineQuality.Best -> s.lastOrNull()
                    app.bobbee.music.data.OnlineQuality.Standard -> s.getOrNull(s.size / 2)
                    app.bobbee.music.data.OnlineQuality.DataSaver -> s.firstOrNull()
                }
            }
            ?: throw java.io.IOException("No audio stream for $videoId")
        val url = audio.content
        // The address says when it expires; stop using it ten minutes before.
        val expires = Uri.parse(url).getQueryParameter("expire")?.toLongOrNull()?.times(1000)
        streams[key] = url to ((expires ?: (now + 3_600_000)) - 600_000)
        return url
    }
}
