package app.bobbee.music.download

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService.LinkType
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.Locale

/** A song to download: what's known before its own page is read (the rest is worked out then, see [Meta]). */
data class Song(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val thumbUrl: String?,
    /** Set when it came from an album: the album as YouTube Music lists it, and its place on it. */
    val album: AlbumRef? = null,
)

data class AlbumRef(val name: String, val artist: String?, val number: Int, val total: Int)

/** An album or playlist's songs. [isAlbum] for YouTube Music albums, whose order is the track order. */
data class SongList(val name: String, val artist: String, val isAlbum: Boolean, val songs: List<Song>, val cut: Boolean)

/** What a pasted or shared link points at. */
sealed interface DownloadLink {
    data class One(val url: String) : DownloadLink
    data class Many(val url: String) : DownloadLink
}

/**
 * YouTube for downloads, through the same extractor as Bobbee's YouTube page (it sets it up here too if the page
 * hasn't yet). Only used when a download is asked for.
 */
internal object Sources {
    private fun start() {
        if (NewPipe.getDownloader() != null) return
        synchronized(this) {
            if (NewPipe.getDownloader() != null) return
            val locale = Locale.getDefault()
            NewPipe.init(app.bobbee.music.online.OnlineDownloader(), Localization.fromLocale(locale), ContentCountry(locale.country.ifEmpty { "US" }))
        }
    }

    private val yt get() = ServiceList.YouTube

    /** Which kind of link [text] holds, if any. A song link with `&list=` means the song. */
    fun link(text: String): DownloadLink? {
        val url = Meta.findUrl(text) ?: return null
        start()
        return when (runCatching { yt.getLinkTypeByUrl(url) }.getOrNull()) {
            LinkType.STREAM -> DownloadLink.One(url)
            LinkType.PLAYLIST -> DownloadLink.Many(url)
            else -> null
        }
    }

    suspend fun song(url: String): Song = withContext(Dispatchers.IO) {
        start()
        val info = StreamInfo.getInfo(yt, url)
        Song(info.id, info.name, Meta.cleanUploader(info.uploaderName.orEmpty()), info.duration * 1000, info.thumbnails.best())
    }

    /** Every song of the album or playlist at [url], up to [limit], reporting how many so far. */
    suspend fun songs(url: String, limit: Int = 500, progress: (Int) -> Unit = {}): SongList = withContext(Dispatchers.IO) {
        start()
        val ex = yt.getPlaylistExtractor(url)
        ex.fetchPage()
        val id = ex.id.orEmpty()
        val items = ArrayList<StreamInfoItem>()
        var page = ex.initialPage
        var cut = false
        while (true) {
            items += page.items.filterIsInstance<StreamInfoItem>()
                // Private and deleted videos have no channel and no length.
                .filterNot { it.uploaderName.isNullOrBlank() && it.duration <= 0 }
            progress(items.size.coerceAtMost(limit))
            if (items.size >= limit) { cut = items.size > limit || page.hasNextPage(); break }
            if (!page.hasNextPage()) break
            currentCoroutineContext().ensureActive()
            page = ex.getPage(page.nextPage)
        }
        val isAlbum = id.startsWith("OLAK5uy_")
        val name = Meta.albumName(ex.name.orEmpty()).ifBlank { "Playlist" }
        val songs = items.take(limit).mapNotNull { it.toSong() }.distinctBy { it.videoId }
        val artist = Meta.cleanUploader(runCatching { ex.uploaderName }.getOrNull().orEmpty()).ifBlank { songs.firstOrNull()?.artist.orEmpty() }
        val withAlbum = if (!isAlbum) songs else songs.mapIndexed { i, s -> s.copy(album = AlbumRef(name, artist, i + 1, songs.size)) }
        SongList(name, artist, isAlbum, withAlbum, cut)
    }

    /**
     * The video's own page, for a download: its streams, description and details. Asked over the network downloads may
     * use (Wi-Fi itself with "Only on Wi-Fi", see [Net.network], which throws [NoWifi] when there's none), so not even
     * the lookup goes over mobile data. Browsing and the download dialog's lookups stay on the phone's network. Blocking.
     */
    fun info(videoId: String): StreamInfo {
        start()
        val bound = app.bobbee.music.online.OnlineDownloader.network
        val before = bound.get()
        bound.set(Net.network())
        try {
            return StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$videoId")
        } finally {
            bound.set(before)
        }
    }

    private fun StreamInfoItem.toSong(): Song? {
        val id = runCatching { yt.streamLHFactory.getId(url) }.getOrNull() ?: return null
        return Song(id, name, Meta.cleanUploader(uploaderName.orEmpty()), duration.coerceAtLeast(0) * 1000, thumbnails.best())
    }

    private fun List<Image>.best(): String? = maxByOrNull { it.width }?.url
}
