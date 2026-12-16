package app.bobbee.music.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.bobbee.music.data.ArtCache
import app.bobbee.music.data.ArtSizes
import app.bobbee.music.data.Track
import app.bobbee.music.data.artKey
import app.bobbee.music.data.readable
import app.bobbee.music.online.Online
import app.bobbee.music.ui.theme.LocalIsDark
import app.bobbee.music.ui.theme.Schemes
import app.bobbee.music.ui.theme.SeedCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Soft, blurred copies of the artwork: the glow behind the mini player's artwork and the Immersive player's background.
 * `Modifier.blur` only works from Android 12, and Bobbee runs from Android 10, so instead the artwork is shrunk to a
 * few dozen pixels, blurred on the CPU (next to nothing at that size) and drawn scaled up with filtering. It looks the
 * same as a real blur this strong, costs less to draw, and works everywhere. Each is made once per album, off the main
 * thread, and kept for the next time.
 */
internal object ArtBlur {
    /** The glow's square covers the artwork's box grown this many times around its centre, so the blur has room to fade out. */
    const val GLOW_SPAN = 2.5f

    private const val GLOW_PX = 40
    private const val BACKDROP_PX = 64

    // Keyed by album and by light or dark, since the colours are set for one or the other.
    private val glows = LruCache<Long, ImageBitmap>(8)
    private val backdrops = LruCache<Long, ImageBitmap>(4)

    private fun key(track: Track, dark: Boolean) = Online.artKeyId(track) * 2 + if (dark) 1 else 0

    fun cachedGlow(track: Track, dark: Boolean): ImageBitmap? = if (!Online.hasArt(track)) null else glows.get(key(track, dark))
    fun cachedBackdrop(track: Track, dark: Boolean): ImageBitmap? = if (!Online.hasArt(track)) null else backdrops.get(key(track, dark))

    /** The artwork to blur: the album's from the library, or the thumbnail of a song from the YouTube page. */
    private suspend fun source(context: Context, track: Track) =
        if (Online.isOnline(track.path)) Online.thumbBitmap(context, track, ArtSizes.SMALL) else ArtCache.pixels(context, track.artKey, ArtSizes.SMALL)

    /**
     * The glow: the artwork as a circle in the middle of a transparent square (see [GLOW_SPAN]), blurred by about a
     * quarter of the artwork's width so it fades out well before the square's edges. Its colours are cleaned up for
     * [dark] or light mode (see [GlowColour]): the cover's own hues and layout at one even tone, no more colourful
     * than the accent, with grey patches leaning to the accent. Null when the song has no artwork.
     */
    suspend fun glow(context: Context, track: Track, dark: Boolean): ImageBitmap? {
        if (!Online.hasArt(track)) return null
        val key = key(track, dark)
        glows.get(key)?.let { return it }
        val src = source(context, track) ?: return null
        val colours = coloursFor(context, track, dark)
        val out = withContext(Dispatchers.Default) {
            val small = shrink(readable(src), 32).copy(Bitmap.Config.ARGB_8888, true)
            mapPixels(small) { GlowColour.lock(it, colours.tone, colours.maxChroma) }
            val n = GLOW_PX
            val d = n / GLOW_SPAN
            val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val box = RectF((n - d) / 2f, (n - d) / 2f, (n + d) / 2f, (n + d) / 2f)
            canvas.clipPath(android.graphics.Path().apply { addOval(box, android.graphics.Path.Direction.CW) })
            canvas.drawBitmap(small, null, box, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            // σ ≈ 4 px here is about 12 dp on a 48 dp artwork.
            boxBlur(bmp, radius = 3, passes = 3, clampEdges = false)
            mapPixels(bmp) { GlowColour.relock(it, colours.tone, colours.maxChroma, colours.accent) }
            bmp.asImageBitmap()
        }
        glows.put(key, out)
        return out
    }

    /**
     * The background: the whole artwork, very blurred (about a fifteenth of its width), fading out over its lower
     * part, with its colours cleaned up as for the glow. It's blurred small and then again after doubling twice, so
     * drawn screen-sized it stays smooth.
     */
    suspend fun backdrop(context: Context, track: Track, dark: Boolean): ImageBitmap? {
        if (!Online.hasArt(track)) return null
        val key = key(track, dark)
        backdrops.get(key)?.let { return it }
        val src = source(context, track) ?: return null
        val colours = coloursFor(context, track, dark)
        val out = withContext(Dispatchers.Default) {
            val small = shrink(readable(src), 32).copy(Bitmap.Config.ARGB_8888, true)
            mapPixels(small) { GlowColour.lock(it, colours.tone, colours.maxChroma) }
            val tiny = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            Canvas(tiny).drawBitmap(small, null, RectF(0f, 0f, 16f, 16f), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            boxBlur(tiny, radius = 1, passes = 2, clampEdges = true)
            val big = Bitmap.createScaledBitmap(tiny, BACKDROP_PX, BACKDROP_PX, true).copy(Bitmap.Config.ARGB_8888, true)
            boxBlur(big, radius = 2, passes = 3, clampEdges = true)
            mapPixels(big) { GlowColour.relock(it, colours.tone, colours.maxChroma, colours.accent) }
            fadeBottom(big, from = 0.6f)
            big.asImageBitmap()
        }
        backdrops.put(key, out)
        return out
    }

    /** What the colour clean-up needs from the song's theme seed (cached per album, see [SeedCache]). */
    private class Colours(val tone: Double, val maxChroma: Double, val accent: Int)

    private suspend fun coloursFor(context: Context, track: Track, dark: Boolean): Colours {
        val seed = SeedCache.seedFor(context, track)
        return Colours(Schemes.glowTone(dark).toDouble(), Schemes.popChroma(seed), Schemes.glowAccent(seed, dark))
    }

    /** Runs [block] over [bmp]'s pixels (unpremultiplied ARGB) and writes them back. */
    private inline fun mapPixels(bmp: Bitmap, block: (IntArray) -> Unit) {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        block(px)
        bmp.setPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    }

    /**
     * Fades [bmp] out from [from] of the way down to its bottom edge, as a real blur would soften the edge of the
     * picture, so drawn over the page it melts into it instead of ending in a line.
     */
    private fun fadeBottom(bmp: Bitmap, from: Float) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val start = (h * from).toInt()
        for (y in start until h) {
            val t = (y - start + 0.5f) / (h - start)
            val keep = 1f - t * t * (3f - 2f * t) // smoothstep
            for (x in 0 until w) {
                val c = px[y * w + x]
                val a = ((c ushr 24) * keep + 0.5f).toInt().coerceIn(0, 255)
                px[y * w + x] = (a shl 24) or (c and 0xffffff)
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    /** Halves [bmp] repeatedly (each step averages its pixels, so detail doesn't alias) until it's [px] wide. */
    private fun shrink(bmp: Bitmap, px: Int): Bitmap {
        var b = bmp
        while (b.width / 2 >= px) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        return if (b.width == px) b else Bitmap.createScaledBitmap(b, px, px, true)
    }

    /**
     * Blurs [bmp] in place with [passes] box blurs of [radius] (three come close to a Gaussian). The colours are
     * premultiplied while blurring, so transparent edges fade out instead of darkening. [clampEdges] repeats the edge
     * pixels outside the image (for a full picture); otherwise outside is transparent (for a glow that fades out).
     */
    internal fun boxBlur(bmp: Bitmap, radius: Int, passes: Int, clampEdges: Boolean) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val ch = Array(4) { FloatArray(w * h) }
        for (i in px.indices) {
            val c = px[i]
            val a = (c ushr 24) / 255f
            ch[0][i] = a
            ch[1][i] = ((c shr 16) and 0xff) / 255f * a
            ch[2][i] = ((c shr 8) and 0xff) / 255f * a
            ch[3][i] = (c and 0xff) / 255f * a
        }
        val tmp = FloatArray(w * h)
        repeat(passes) {
            for (c in ch) {
                blurLine(c, tmp, w, h, radius, clampEdges, horizontal = true)
                blurLine(tmp, c, w, h, radius, clampEdges, horizontal = false)
            }
        }
        for (i in px.indices) {
            val a = ch[0][i].coerceIn(0f, 1f)
            px[i] = if (a < 1f / 255f) 0 else {
                fun v(x: Float) = (x / a * 255f + 0.5f).toInt().coerceIn(0, 255)
                ((a * 255f + 0.5f).toInt() shl 24) or (v(ch[1][i]) shl 16) or (v(ch[2][i]) shl 8) or v(ch[3][i])
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun blurLine(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int, clamp: Boolean, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val k = 1f / (2 * r + 1)
        for (line in 0 until lines) {
            fun at(i: Int): Float {
                val j = if (clamp) i.coerceIn(0, len - 1) else i
                if (j < 0 || j >= len) return 0f
                return if (horizontal) src[line * w + j] else src[j * w + line]
            }
            var sum = 0f
            for (i in -r..r) sum += at(i)
            for (i in 0 until len) {
                if (horizontal) dst[line * w + i] = sum * k else dst[i * w + line] = sum * k
                sum += at(i + r + 1) - at(i - r)
            }
        }
    }
}

/** [track]'s glow for the current light or dark mode (see [ArtBlur.glow]), or null until it's ready or when there's no artwork. */
@Composable
internal fun rememberArtGlow(track: Track): State<ImageBitmap?> {
    val context = LocalContext.current
    val dark = LocalIsDark.current
    return produceState(ArtBlur.cachedGlow(track, dark), Online.artKeyId(track), dark) { value = ArtBlur.glow(context, track, dark) }
}

/** [track]'s blurred background for the current light or dark mode (see [ArtBlur.backdrop]), or null until it's ready or when there's no artwork. */
@Composable
internal fun rememberArtBackdrop(track: Track): State<ImageBitmap?> {
    val context = LocalContext.current
    val dark = LocalIsDark.current
    return produceState(ArtBlur.cachedBackdrop(track, dark), Online.artKeyId(track), dark) { value = ArtBlur.backdrop(context, track, dark) }
}
