package app.bobbee.music.download

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/** Square album art: YouTube thumbnails are 16:9 with the square cover in the middle. */
object Cover {
    class Art(val jpeg: ByteArray, val size: Int)

    private const val GOOD = 500
    private val SIZED = Regex("""=w\d+-h\d+""")

    /**
     * The art for a song: YouTube Music's own square image when search gave one (its address carries its size, so
     * ask for a big one), else the video's largest thumbnail, centre-cropped.
     */
    fun fetch(candidates: List<String>): Art? {
        var best: Art? = null
        // YouTube Music's own square images first (resizable), then the rest largest first; stop at a good size.
        val ordered = candidates.distinct().sortedBy { if (it.contains("googleusercontent.com")) 0 else 1 }
        for (url in ordered) {
            val big = if (url.contains("googleusercontent.com") && SIZED.containsMatchIn(url)) SIZED.replace(url, "=w1200-h1200") else url
            val art = runCatching { square(Net.getBytes(big)) }.getOrNull() ?: continue
            if (best == null || art.size > best.size) best = art
            if (art.size >= GOOD) break
        }
        return best
    }

    private fun square(bytes: ByteArray): Art? {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val side = minOf(src.width, src.height)
        val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = if (side > 1200) Bitmap.createScaledBitmap(crop, 1200, 1200, true) else crop
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 92, out)
        return Art(out.toByteArray(), scaled.width)
    }
}
