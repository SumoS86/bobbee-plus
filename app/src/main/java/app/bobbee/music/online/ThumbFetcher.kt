package app.bobbee.music.online

import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import java.net.HttpURLConnection
import java.net.URL

/** A song's thumbnail from the YouTube page, for Coil. */
data class OnlineThumb(val url: String)

/**
 * Loads [OnlineThumb]s over plain HttpURLConnection (Bobbee has no image-downloading library), keeping them in the
 * artwork disk cache so a list seen before doesn't download them again. It only ever runs for songs from the YouTube
 * page, and refuses while the page is switched off, so nothing goes online then.
 */
class ThumbFetcher(private val data: OnlineThumb, private val disk: DiskCache? = null) : Fetcher {
    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        if (!Online.enabled) return@withContext null
        disk?.let { d -> runCatching { d.openSnapshot(data.url) }.getOrNull() }?.use { kept ->
            val bytes = runCatching { kept.data.toFile().readBytes() }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                return@withContext SourceFetchResult(ImageSource(Buffer().write(bytes), FileSystem.SYSTEM), mimeType = null, dataSource = DataSource.DISK)
            }
        }
        val conn = URL(data.url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", OnlineDownloader.USER_AGENT)
            if (conn.responseCode != 200) return@withContext null
            val bytes = conn.inputStream.use { it.readBytes() }
            disk?.let { d -> runCatching { d.openEditor(data.url) }.getOrNull() }?.let { editor ->
                runCatching {
                    editor.data.toFile().writeBytes(bytes)
                    editor.commit()
                }.onFailure { runCatching { editor.abort() } }
            }
            SourceFetchResult(
                source = ImageSource(Buffer().write(bytes), FileSystem.SYSTEM),
                mimeType = conn.contentType,
                dataSource = DataSource.NETWORK,
            )
        } finally {
            conn.disconnect()
        }
    }

    class Factory : Fetcher.Factory<OnlineThumb> {
        override fun create(data: OnlineThumb, options: Options, imageLoader: ImageLoader): Fetcher = ThumbFetcher(data, imageLoader.diskCache)
    }
}

/** Thumbnails are kept in Coil's memory cache by address. */
class ThumbKeyer : Keyer<OnlineThumb> {
    override fun key(data: OnlineThumb, options: Options): String = data.url
}
