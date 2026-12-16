package app.bobbee.music.online

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * A song's source that, when it [applies], reports a failure to open on its first read instead: the same exception, a
 * moment later, so how the load is tried again doesn't change.
 *
 * The player (media3 1.11) keeps where a song's load got to from what it has read. After a seek that has to load again,
 * a load whose first connection fails would take on where the connection before the seek broke off, so the next try
 * starts in the middle of the song's data: it then plays from the wrong place, or fails as a broken file. Seen with a
 * seek or Retry while offline, then the network back. Opened as if it worked, the load starts reading at the place it
 * asked for before the failure comes out, so that place is kept.
 */
@UnstableApi
internal class FailOnRead(private val upstream: DataSource, private val applies: (DataSpec) -> Boolean) : DataSource {
    private var failed: IOException? = null
    private var spec: DataSpec? = null

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        failed = null
        spec = dataSpec
        return try {
            upstream.open(dataSpec)
        } catch (e: IOException) {
            if (!applies(dataSpec)) throw e
            failed = e
            C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        failed?.let { throw it }
        return upstream.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = if (failed != null) spec?.uri else upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = if (failed != null) emptyMap() else upstream.responseHeaders

    override fun close() {
        failed = null
        upstream.close()
    }
}
