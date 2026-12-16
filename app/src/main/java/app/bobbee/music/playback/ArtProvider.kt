package app.bobbee.music.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.bobbee.music.data.ArtCache
import app.bobbee.music.data.ArtKey
import app.bobbee.music.data.ArtSizes
import app.bobbee.music.data.Track
import java.io.FileNotFoundException
import kotlin.concurrent.thread

/**
 * Album artwork for media browsers such as Android Auto, which draw their own lists and can only read content URIs.
 * It isn't exported: each browser is granted read access to the URIs it's handed (see [PlaybackService]).
 */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException("No context")
        val key = ArtKey(
            trackUri = Uri.parse(uri.getQueryParameter("track") ?: ""),
            albumId = uri.getQueryParameter("album")?.toLongOrNull() ?: -1,
            path = uri.getQueryParameter("path") ?: "",
        )
        val bitmap = kotlinx.coroutines.runBlocking { ArtCache.pixels(context, key, ArtSizes.MEDIUM) }
            ?: throw FileNotFoundException("No artwork")
        val (read, write) = ParcelFileDescriptor.createPipe()
        thread(name = "art-pipe") {
            runCatching { ParcelFileDescriptor.AutoCloseOutputStream(write).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        }
        return read
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        /** The artwork of [track]'s album, or null for songs without any (those from the YouTube page use their own). */
        fun uri(context: Context, track: Track): Uri? {
            if (track.albumId < 0) return null
            return Uri.Builder().scheme("content").authority("${context.packageName}.art").path("album")
                .appendQueryParameter("album", track.albumId.toString())
                .appendQueryParameter("track", track.uri.toString())
                .appendQueryParameter("path", track.path)
                .build()
        }
    }
}
