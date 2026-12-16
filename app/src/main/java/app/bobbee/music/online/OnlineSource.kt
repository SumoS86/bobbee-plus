package app.bobbee.music.online

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.MediaSource
import app.bobbee.music.data.Track
import app.bobbee.music.playback.songSources
import coil3.request.allowHardware

/**
 * How songs from the YouTube page fit Bobbee's player. They're queued like any song, under a path of their own
 * (`yt:<videoId>`), and the player is given a stable address (`bobbee-online://youtube/<videoId>`) that's only turned
 * into the real stream address as the song loads; stream addresses expire, so they're never saved.
 */
object Online {
    const val SCHEME = "bobbee-online"
    private const val PREFIX = "yt:"

    /** Whether the YouTube page is switched on. While it's off, no song is looked up (see [mediaSourceFactory]). */
    @Volatile var enabled = false

    /** Which stream to play, from Settings › YouTube › Audio quality. */
    @Volatile var quality = app.bobbee.music.data.OnlineQuality.Best

    fun isOnline(path: String) = path.startsWith(PREFIX)
    fun pathFor(videoId: String) = PREFIX + videoId
    fun videoId(path: String): String? = path.takeIf { isOnline(it) }?.removePrefix(PREFIX)?.takeIf { it.isNotEmpty() }
    fun uriFor(videoId: String): Uri = Uri.parse("$SCHEME://youtube/$videoId")

    /**
     * The stream address for [videoId], found by [lookup]. While the page is off it refuses without calling [lookup],
     * so nothing goes online. The extractor's own errors (unavailable, age-restricted and so on) come out as I/O errors,
     * which the player treats as a source error like any other.
     */
    internal fun stream(videoId: String, lookup: (String) -> String): String {
        if (!enabled) throw java.io.IOException("The YouTube page is off")
        return try {
            lookup(videoId)
        } catch (e: java.io.IOException) {
            throw e
        } catch (e: Exception) {
            throw java.io.IOException(e.message ?: "Couldn't find the song's audio", e)
        }
    }

    /**
     * A key for [track]'s artwork in caches that go by album: the album for songs in the library, and a key of its own
     * for each song from the YouTube page (they have no album, so would otherwise all share one).
     */
    fun artKeyId(track: Track): Long =
        if (track.albumId >= 0 || !isOnline(track.path)) track.albumId else -2L - (track.path.hashCode().toLong() and 0xffffffffL)

    /**
     * [url] asking for a [px]-pixel square. YouTube Music's image addresses carry their size (`=w120-h120-…`), and
     * search only offers small ones, so lists ask for a little more and the player for much more. Other addresses
     * are left as they are.
     */
    fun sized(url: String, px: Int): String = SIZE.replace(url) { "=w$px-h$px" }
    private val SIZE = Regex("""=w\d+-h\d+""")

    /** Thumbnail sizes: rows in lists (and colours and glows), and the player's artwork (and the notification). */
    const val LIST_PX = 226
    const val PLAYER_PX = 544

    /** Whether [track] has artwork to load: an album in the library, or a thumbnail from the YouTube page. */
    fun hasArt(track: Track): Boolean = track.albumId >= 0 || OnlineCatalog[track.path]?.thumbUrl != null

    /**
     * [track]'s thumbnail as a bitmap whose pixels can be read, about [px] across, for colours and glows. Null for songs
     * not from the YouTube page, without a thumbnail, or while the page is off.
     */
    suspend fun thumbBitmap(context: Context, track: Track, px: Int): android.graphics.Bitmap? {
        val url = OnlineCatalog[track.path]?.thumbUrl ?: return null
        val request = coil3.request.ImageRequest.Builder(context).data(OnlineThumb(sized(url, LIST_PX))).size(px).allowHardware(false).build()
        val result = coil3.SingletonImageLoader.get(context).execute(request)
        return ((result as? coil3.request.SuccessResult)?.image as? coil3.BitmapImage)?.bitmap
    }

    /**
     * Which entries of a saved queue can come back after a restart, with their positions in [paths]: songs still in
     * the library, and songs from the YouTube page that Bobbee kept, but only while the page is on.
     */
    fun restorable(paths: List<String>, library: (String) -> Track?, online: (String) -> Track?, onlineOn: Boolean): List<Pair<Int, Track>> =
        paths.mapIndexedNotNull { i, p -> (if (isOnline(p)) online(p)?.takeIf { onlineOn } else library(p))?.let { i to it } }

    /** A queue entry for [item]. It isn't in the library, so it has no album (id -1) and no file. */
    fun track(item: OnlineItem) = Track(
        id = -1, title = item.title, artist = item.artist, album = "", albumId = -1, albumArtist = "",
        durationMs = item.durationMs, trackNumber = 0, discNumber = 1, year = 0, genre = "",
        path = pathFor(item.videoId), folder = "", fileName = "", mimeType = "audio/YouTube",
        sizeBytes = 0, bitrateKbps = 0, dateAdded = 0, dateModified = 0,
    )

    /**
     * What the players read songs through: files as before, and online songs resolved to their stream as they open.
     * The YouTube lookup only happens for the online address, so with nothing online queued it never runs.
     */
    @UnstableApi
    fun mediaSourceFactory(context: Context): MediaSource.Factory {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(OnlineDownloader.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        val files: DataSource.Factory = DefaultDataSource.Factory(context, http)
        val resolving = ResolvingDataSource.Factory(files) { spec ->
            val uri = spec.uri
            if (uri.scheme != SCHEME) spec else {
                val id = uri.lastPathSegment ?: throw java.io.IOException("No video in $uri")
                spec.withUri(Uri.parse(stream(id) { YouTube.streamUrl(it, quality) }))
            }
        }
        // A song from the YouTube page that can't connect says so as it reads, so a seek offline keeps its place.
        val reading = DataSource.Factory { FailOnRead(resolving.createDataSource()) { it.uri.scheme == SCHEME } }
        // A song that lost the network waits for it to come back rather than failing (see StreamRetry).
        return songSources(context, reading).apply { setLoadErrorHandlingPolicy(StreamRetry) }
    }
}
