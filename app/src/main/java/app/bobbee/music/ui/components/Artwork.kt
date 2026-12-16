@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import androidx.compose.ui.graphics.asComposePath
import app.bobbee.music.data.ArtShape
import app.bobbee.music.data.Track
import app.bobbee.music.data.artKey
import coil3.compose.AsyncImage
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlin.math.abs
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer

@Immutable
data class CoverColors(val bg: Color, val fg: Color)

/** Flat, graphic covers for tracks without artwork. The colour pair and motif come from the album name. */
object CoverPalette {
    val all = listOf(
        CoverColors(Color(0xFFC4532E), Color(0xFFFFD8C2)),
        CoverColors(Color(0xFF1F4D3A), Color(0xFFD9F27E)),
        CoverColors(Color(0xFF232850), Color(0xFFF4B6D2)),
        CoverColors(Color(0xFFFFB547), Color(0xFF3A2316)),
        CoverColors(Color(0xFFE9E3D1), Color(0xFF2E3B30)),
        CoverColors(Color(0xFFF3C33A), Color(0xFF8A3300)),
        CoverColors(Color(0xFF10202F), Color(0xFF9FD3FF)),
        CoverColors(Color(0xFF5B2A86), Color(0xFFFFC857)),
    )

    fun forKey(key: String): CoverColors = all[abs(key.hashCode()) % all.size]
}

@Composable
fun GeneratedCover(key: String, modifier: Modifier = Modifier) {
    val colors = CoverPalette.forKey(key)
    val motif = abs(key.hashCode() / 7) % 6
    val flower = remember { MaterialShapes.Flower.toPath(android.graphics.Path()).asComposePath() }
    Canvas(modifier.background(colors.bg)) {
        val w = size.width
        val h = size.height
        when (motif) {
            0 -> drawCircle(colors.fg, radius = w * 0.3f, center = Offset(w * 0.68f, h * 0.7f))
            1 -> for (i in 6 downTo 1) {
                drawCircle(colors.fg, radius = w * 0.11f * i, center = Offset(w * 0.28f, h * 0.76f), style = Stroke(width = w * 0.05f))
            }
            2 -> rotate(-45f) {
                var x = -w
                while (x < w * 2) {
                    drawRect(colors.fg, topLeft = Offset(x, -h), size = Size(w * 0.09f, h * 3))
                    x += w * 0.2f
                }
            }
            3 -> clipRect { drawCircle(colors.fg, radius = w * 0.48f, center = Offset(w * 0.5f, h)) }
            4 -> for (r in 0 until 4) for (c in 0 until 4) {
                drawCircle(colors.fg, radius = w * 0.07f, center = Offset(w * (0.125f + c * 0.25f), h * (0.125f + r * 0.25f)))
            }
            else -> {
                val p = Path().apply { addPath(flower) }
                val m = Matrix().apply {
                    translate(w * 0.16f, h * 0.16f)
                    scale(w * 0.68f, h * 0.68f)
                }
                p.transform(m)
                drawPath(p, colors.fg)
            }
        }
    }
}

/**
 * Album artwork, over its little copy (see [app.bobbee.music.data.ArtThumbs]) while it loads, or over a generated cover
 * (which stays when the file has none). Art that's already cached appears at once; only art that takes a moment to load
 * (read from the song file for the first time) fades in.
 *
 * Once it's in, and it isn't see-through, nothing is drawn under it. Hidden, what was under it still showed at its
 * clipped edges, as a thin rim: the generated cover's colours just after Bobbee started (before the little copies
 * were made), the little copy's later, so tiles looked different after a cold start than after the theme was changed.
 */
@Composable
fun Artwork(
    track: Track?,
    modifier: Modifier = Modifier,
    shape: Shape = app.bobbee.music.ui.theme.corners(16.dp),
    /** How big a thumbnail to ask for, for songs from the YouTube page: small in lists, large in the player. */
    onlinePx: Int = app.bobbee.music.online.Online.LIST_PX,
) {
    Box(modifier.clip(shape)) {
        // A song from the YouTube page: its thumbnail (cropped square), over the generated cover until it arrives.
        val thumb = track?.takeIf { app.bobbee.music.online.Online.isOnline(it.path) }
            ?.let { app.bobbee.music.online.OnlineCatalog[it.path]?.thumbUrl }
        // Whether anything still shows under the artwork; read while drawing, so dropping it recomposes nothing.
        val under = remember(track?.albumId, thumb) { androidx.compose.runtime.mutableStateOf(true) }
        val underMod = Modifier.drawWithContent { if (under.value) drawContent() }.fillMaxSize()
        val little = track?.takeIf { it.albumId >= 0 }?.let { t -> remember(t.albumId) { app.bobbee.music.data.ArtThumbs[t.albumId] } }
        if (little != null) {
            androidx.compose.foundation.Image(little, contentDescription = null, contentScale = ContentScale.Crop, modifier = underMod)
        } else {
            GeneratedCover(key = track?.let { it.album + it.albumArtist } ?: "", modifier = underMod)
        }
        if (thumb != null) {
            AsyncImage(
                model = app.bobbee.music.online.OnlineThumb(app.bobbee.music.online.Online.sized(thumb, onlinePx)),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { st -> if (st is coil3.compose.AsyncImagePainter.State.Success && st.opaque()) under.value = false },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (track != null && track.albumId >= 0) {
            val alpha = remember(track.albumId) { androidx.compose.animation.core.Animatable(1f) }
            val loaded = remember(track.albumId) { java.util.concurrent.atomic.AtomicBoolean(false) }
            val scope = rememberCoroutineScope()
            // Still loading after a moment: it's a slow load, so hide it (nothing shows yet anyway) and fade it in.
            LaunchedEffect(track.albumId) {
                delay(120)
                if (!loaded.get()) alpha.snapTo(0f)
            }
            AsyncImage(
                model = track.artKey,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onState = { st ->
                    if (st is coil3.compose.AsyncImagePainter.State.Success) {
                        loaded.set(true)
                        val opaque = st.opaque()
                        if (alpha.value < 1f) {
                            scope.launch {
                                alpha.animateTo(1f, androidx.compose.animation.core.tween(180))
                                if (opaque) under.value = false
                            }
                        } else if (opaque) {
                            under.value = false
                        }
                    }
                },
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value },
            )
        }
    }
}

/** The loaded picture covers everything under it (a bitmap with no see-through parts). */
private fun coil3.compose.AsyncImagePainter.State.Success.opaque(): Boolean =
    (result.image as? coil3.BitmapImage)?.bitmap?.hasAlpha() == false

/**
 * The playing song's artwork (or a neighbour's in the queue): the player's shared copy, decoded once (see
 * [app.bobbee.music.playback.NowPlayingArt]), so the mini player, the artwork travelling between them and the full
 * player all draw the same image and never reload it. Falls back to [Artwork] until it's ready.
 */
@Composable
fun PlayerArtwork(track: Track, modifier: Modifier = Modifier, shape: Shape = app.bobbee.music.ui.theme.corners(16.dp)) {
    val shared by app.bobbee.music.ui.theme.LocalAppGraph.current.nowPlayingArt.art.collectAsState()
    val bmp = shared[track.albumId]
    if (bmp == null) {
        Artwork(track, modifier, shape, onlinePx = app.bobbee.music.online.Online.PLAYER_PX)
        return
    }
    val image = remember(bmp) { bmp.asImageBitmap() }
    Box(modifier.clip(shape)) {
        androidx.compose.foundation.Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/**
 * The playing song's artwork ([PlayerArtwork]) in the player's [artShape], turning with it, at the size [modifier]
 * gives it. While it turns in its own shape (not easing to or from a circle, see [PlayerArtShape.turnsWhole]) and
 * [kept] (both read in the layer, so they can change every frame without recomposing), the picture is kept in a layer
 * and the shape is cut out once, into a mask the GPU keeps ([ArtMask]): a turn then only turns the mask, a property of
 * its layer, so a frame or step of it puts two kept pictures together, with nothing drawn again and no mask made on
 * the CPU (as a turning clip of this size needs: a mask of the whole artwork made and sent to the GPU every frame).
 * Otherwise it's clipped to [artShape]'s outline, [circle] of the way to a circle. The two kept layers take GPU
 * memory, so they're only kept while it turns. The mini player's Spinning artwork uses it too: clipped to its turning
 * outline instead, its layer changed at every step, and that counts as a move (see [ArtMask]). Before Android 13 it's
 * always clipped ([TurningMask]).
 */
@Composable
fun ShapedPlayerArtwork(
    track: Track,
    artShape: PlayerArtShape,
    modifier: Modifier = Modifier,
    kept: () -> Boolean = { true },
    circle: () -> Float = { 0f },
    alpha: () -> Float = { 1f },
) {
    val keptNow = androidx.compose.runtime.rememberUpdatedState(kept).let { latest ->
        remember(artShape) { androidx.compose.runtime.derivedStateOf { TurningMask && artShape.turnsWhole && latest.value() } }
    }
    Box(
        modifier.damageClip().graphicsLayer {
            this.alpha = alpha()
            if (keptNow.value) {
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                // A turning shape stays within its circle; the turned mask covers that circle.
                shape = MaskReach
                clip = true
            } else {
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Auto
                shape = artShape.current(circle())
                clip = true
            }
        },
    ) {
        PlayerArtwork(track, Modifier.fillMaxSize(), shape = RectangleShape)
        ArtMask(artShape, keptNow)
    }
}

/**
 * Whether turning artwork is cut out by a turning mask ([ShapedPlayerArtwork]). On Android 11 and 12 the mask left a
 * faint second edge just outside the shape, as if from an earlier step of the turn (with OpenGL and Vulkan alike;
 * Android 13 and later draw it cleanly). There it's clipped to its turning outline instead, as it was before the mask.
 */
private val TurningMask = android.os.Build.VERSION.SDK_INT >= 33

/** How far past its own square the artwork's mask reaches, so that turned any way it still covers the circle within. */
private val MASK_BLEED = 2.dp

/** The circle a turning shape stays within, a little wider than the square's own (the mask reaches past it). */
private object MaskReach : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val e = with(density) { MASK_BLEED.toPx() } / 2f
        return Outline.Rounded(
            androidx.compose.ui.geometry.RoundRect(-e, -e, size.width + e, size.height + e, androidx.compose.ui.geometry.CornerRadius(size.width / 2f + e, size.height / 2f + e)),
        )
    }
}

/**
 * The artwork's shape as a mask over it ([androidx.compose.ui.graphics.BlendMode.DstIn]), drawn once into a layer the
 * GPU keeps and turned as a layer, about the same centre the shape's own outline turns about. It reaches [MASK_BLEED]
 * past the artwork's square on each side so that, turned, it still covers everything within the circle [MaskReach]
 * keeps. Draws nothing unless [kept].
 *
 * The mask is a layer of its own ([mask]) that this element draws, not this element's own layer: an element's layer
 * that turns counts as moved, and while an accessibility service is on, each move had the whole screen looked over
 * again for it, every frame the artwork turned. Turning a layer it only draws moves nothing, and it redraws by itself
 * ([drawAlone]): a frame of the turn redraws just the one call that draws the mask, turned.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.ArtMask(artShape: PlayerArtShape, kept: androidx.compose.runtime.State<Boolean>) {
    val mask = androidx.compose.ui.graphics.rememberGraphicsLayer()
    // The size the mask was drawn at (it's drawn again only when that changes).
    val drawnAt = remember(artShape, mask) { arrayOf(Size.Unspecified) }
    androidx.compose.foundation.layout.Spacer(
        Modifier
            .matchParentSize()
            .layout { m, c ->
                val bleed = MASK_BLEED.roundToPx()
                val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth + 2 * bleed, c.maxHeight + 2 * bleed))
                layout(c.maxWidth, c.maxHeight) { p.place(-bleed, -bleed) }
            }
            .drawAlone {
                if (!kept.value) return@drawAlone
                if (drawnAt[0] != size) {
                    val bleed = MASK_BLEED.roundToPx().toFloat()
                    val inner = Size(size.width - 2 * bleed, size.height - 2 * bleed)
                    val outline = artShape.unturned(0f).createOutline(inner, layoutDirection, this)
                    mask.blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                    mask.compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
                    mask.record(this, layoutDirection, androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt())) {
                        translate(bleed, bleed) { drawOutline(outline, Color.Black) }
                    }
                    drawnAt[0] = size
                }
                mask.rotationZ = artShape.turn()
                drawLayer(mask)
            },
    )
}

/**
 * The [ahead] items the list is moving towards, nearest first, when it shows [visible] of [count] and showed [last]
 * before: those below it, or those above it when it's going up.
 */
internal fun towards(visible: IntRange, last: IntRange, ahead: Int, count: Int): IntProgression =
    if (!last.isEmpty() && visible.first < last.first) (visible.first - 1) downTo (visible.first - ahead).coerceAtLeast(0)
    else (visible.last + 1)..(visible.last + ahead).coerceAtMost(count - 1)

/**
 * Loads the artwork of the next [ahead] items the list is moving towards into the cache ahead of time, at the size
 * they're shown ([size]), so scrolling quickly finds it ready instead of reading it from disk as rows arrive. What the
 * list has since left behind is dropped.
 */
@Composable
fun PrefetchArtwork(items: List<Track?>, size: Dp, ahead: Int = 12, visible: () -> IntRange) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    LaunchedEffect(items, px) {
        val loader = coil3.SingletonImageLoader.get(context)
        val asked = HashMap<Int, coil3.request.Disposable?>()
        var last = IntRange.EMPTY
        androidx.compose.runtime.snapshotFlow(visible).collect { now ->
            if (now.isEmpty()) return@collect
            val near = (now.first - ahead)..(now.last + ahead)
            asked.entries.removeAll { (i, request) -> (i !in near).also { if (it) request?.dispose() } }
            for (i in towards(now, last, ahead, items.size)) {
                if (i in asked) continue
                val t = items.getOrNull(i)?.takeIf { it.albumId >= 0 }
                asked[i] = t?.let {
                    // Inexact, so one that's in memory already isn't read from disk again.
                    val request = coil3.request.ImageRequest.Builder(context).data(it.artKey).size(px).precision(coil3.size.Precision.INEXACT)
                        .interceptorCoroutineContext(kotlinx.coroutines.Dispatchers.Default)
                    request.extras[app.bobbee.music.data.ArtAhead] = true
                    loader.enqueue(request.build())
                }
            }
            last = now
        }
    }
}

/** 2×2 grid of covers clipped to an expressive shape, for mixes, playlists and saved queues. */
@Composable
fun Mosaic(tracks: List<Track>, shape: Shape, size: Dp, modifier: Modifier = Modifier) {
    val cells = (tracks.distinctBy { it.albumId }.take(4) + tracks.take(4)).distinctBy { it.path }.take(4)
    Box(modifier.size(size).clip(shape)) {
        if (cells.size < 4) {
            Artwork(cells.firstOrNull(), Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
        } else {
            val half = size / 2
            androidx.compose.foundation.layout.Column {
                for (r in 0..1) androidx.compose.foundation.layout.Row {
                    for (c in 0..1) Artwork(cells[r * 2 + c], Modifier.size(half), RoundedCornerShape(0.dp))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ shapes

fun ArtShape.polygon(): RoundedPolygon = when (this) {
    ArtShape.Cookie -> MaterialShapes.Cookie9Sided
    ArtShape.Scallop -> MaterialShapes.Cookie12Sided
    ArtShape.Flower -> MaterialShapes.Flower
    ArtShape.Sunny -> MaterialShapes.Sunny
    ArtShape.Burst -> MaterialShapes.SoftBurst
    ArtShape.Clover -> MaterialShapes.Clover4Leaf
    ArtShape.Square -> MaterialShapes.Square
}

/** Shapes that look right while slowly turning (no corners that would make the art wobble). */
val ArtShape.spins: Boolean get() = this != ArtShape.Clover && this != ArtShape.Square

/** A shape that is part-way through a morph between two polygons, optionally turned around its centre. */
class MorphShape(private val morph: Morph, private val progress: Float, private val rotation: Float = 0f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = morph.toPath(progress, android.graphics.Path()).asComposePath()
        val m = Matrix()
        if (rotation != 0f) {
            m.translate(size.width / 2f, size.height / 2f)
            m.rotateZ(rotation)
            m.translate(-size.width / 2f, -size.height / 2f)
        }
        m.scale(size.width, size.height)
        path.transform(m)
        return Outline.Generic(path)
    }
}

/** A fixed expressive shape from a polygon (no morph). */
class PolygonShape(private val polygon: RoundedPolygon) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = polygon.toPath(android.graphics.Path()).asComposePath()
        path.transform(Matrix().apply { scale(size.width, size.height) })
        return Outline.Generic(path)
    }
}

/** A stable expressive shape for a name, used for artist avatars and mix covers. */
fun shapeFor(key: String): Shape {
    val options = listOf(
        MaterialShapes.Cookie9Sided, MaterialShapes.Flower, MaterialShapes.Clover4Leaf, MaterialShapes.Sunny,
        MaterialShapes.Cookie12Sided, MaterialShapes.SoftBurst, MaterialShapes.Pentagon, MaterialShapes.Gem,
    )
    return PolygonShape(options[abs(key.hashCode()) % options.size])
}

/**
 * The now-playing artwork's shape, shared by the mini player, the full player and the artwork travelling between
 * them, so it never changes shape on the way: the chosen shape while playing (slowly turning, if the shape
 * allows), easing into a circle when paused. Read [current] in a graphics layer or draw phase, so it updates
 * every step without recomposing. The morphed outline is kept for each size and morph progress: while it only turns,
 * a step just rotates it, rather than working the morph out again.
 */
@androidx.compose.runtime.Stable
class PlayerArtShape internal constructor(
    private val morph: Morph,
    private val progress: androidx.compose.runtime.State<Float>,
    /** The turn in degrees; read only while drawing (it may read the [AmbientClock]). */
    private val rotation: () -> Float,
    /** Whether this shape turns at all (see [ArtShape.spins]); a turning shape stays within its circle. */
    val spins: Boolean,
) {
    /** It's turning now (read while drawing): its outline changes every frame or step. */
    var turning: Boolean by androidx.compose.runtime.mutableStateOf(false)
        internal set

    fun current(): Shape = Turned(progress.value, if (spins) rotation() else 0f)

    /**
     * It's turning in its own shape, not easing to or from a circle (read in a graphics layer or while drawing): its
     * outline changes only by turning, so it can be drawn once and turned whole ([turn], [unturned]).
     */
    val turnsWhole: Boolean get() = turning && progress.value == 0f

    /**
     * The shape [circle] of the way (0 to 1) towards a circle, for artwork travelling from the mini player's round
     * Glow artwork into this shape.
     */
    fun current(circle: Float): Shape {
        val p = progress.value
        return Turned(p + (1f - p) * circle.coerceIn(0f, 1f), if (spins) rotation() else 0f)
    }

    /** The turn now, in degrees (read in a graphics layer or while drawing, like [current]). */
    fun turn(): Float = if (spins) rotation() else 0f

    /**
     * [current] without the turn: for drawing the shape once and turning the drawing by [turn] (about its centre, the
     * same way [current] turns the outline).
     */
    fun unturned(circle: Float): Shape {
        val p = progress.value
        return Turned(p + (1f - p) * circle.coerceIn(0f, 1f), 0f)
    }

    // The last outline worked out, in the unit square before it's sized and turned: for this progress. Working it out
    // from the morph is the costly part; sizing and turning a copy is cheap.
    private var keptProgress = Float.NaN
    private var kept: android.graphics.Path? = null

    private fun base(progress: Float): android.graphics.Path {
        kept?.let { if (progress == keptProgress) return it }
        val path = morph.toPath(progress, android.graphics.Path())
        keptProgress = progress
        kept = path
        return path
    }

    /**
     * The shape at [progress], turned [rotation] degrees around its centre: [MorphShape]'s outline, sized and turned by
     * the very same matrix, so it's the same to the last bit.
     */
    private inner class Turned(private val progress: Float, private val rotation: Float) : Shape {
        override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
            val path = android.graphics.Path(base(progress)).asComposePath()
            val m = Matrix()
            if (rotation != 0f) {
                m.translate(size.width / 2f, size.height / 2f)
                m.rotateZ(rotation)
                m.translate(-size.width / 2f, -size.height / 2f)
            }
            m.scale(size.width, size.height)
            path.transform(m)
            return Outline.Generic(path)
        }
    }
}

/** How fast the artwork turns: once round every 32 seconds. */
private const val TURN_DEGREES_PER_SECOND = 360f / 32f

/**
 * The player's artwork shape, turning while [playing]. [resting] holds the turn where it is while it can't be seen.
 * [stepped] turns it in steps with [AmbientClock] (about 30 a second) rather than every frame: for the mini player's
 * small artwork, where a step is about half a pixel at the rim. The full player's big artwork turns every frame. The
 * angle carries on from where it was whichever way it's turning.
 */
@Composable
fun rememberPlayerArtShape(shape: ArtShape, playing: Boolean, resting: Boolean = false, stepped: Boolean = false): PlayerArtShape {
    val morph = remember(shape) { Morph(shape.polygon(), MaterialShapes.Circle) }
    val moving = app.bobbee.music.ui.theme.LocalLook.current.artworkMotion
    val progress = androidx.compose.animation.core.animateFloatAsState(
        if (playing) 0f else 1f,
        if (moving) androidx.compose.material3.MaterialTheme.motionScheme.slowSpatialSpec() else androidx.compose.animation.core.snap(),
        label = "artMorph",
    )
    // The angle as of [since] (a frame time; 0 when it isn't turning). Turning every frame, it's moved on each frame.
    // Turning in steps, it's worked out where it's read, from the clock's latest step, so the turn changes in the
    // clock's own frame along with the glow and the bars.
    val angle = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val since = remember { longArrayOf(0L) }
    val stepping = remember { androidx.compose.runtime.mutableStateOf(false) }
    fun angleAt(now: Long): Float {
        val from = since[0]
        return if (from == 0L || now <= from) angle.floatValue
        else (angle.floatValue + (now - from) / 1_000_000_000f * TURN_DEGREES_PER_SECOND) % 360f
    }
    val turning = playing && shape.spins && moving && !resting
    AmbientClock.Use(turning && stepped)
    androidx.compose.runtime.LaunchedEffect(turning, stepped) {
        if (!turning) return@LaunchedEffect
        // Carries on from the last step or frame it was turned at. After a gap of more than a few steps (it was paused,
        // or out of sight), that time doesn't count: it starts again from this frame.
        val first = androidx.compose.runtime.withFrameNanos { it }
        if (since[0] == 0L || first - since[0] > 250_000_000L) since[0] = first
        try {
            if (stepped) {
                stepping.value = true
                kotlinx.coroutines.awaitCancellation()
            } else {
                while (true) androidx.compose.runtime.withFrameNanos { now ->
                    angle.floatValue = angleAt(now)
                    since[0] = now
                }
            }
        } finally {
            if (stepping.value) {
                // Up to the clock's last step, which is what was last shown.
                val shown = AmbientClock.nanos
                angle.floatValue = angleAt(shown)
                if (shown > since[0]) since[0] = shown
                stepping.value = false
            }
        }
    }
    val art = remember(morph, shape.spins) {
        PlayerArtShape(morph, progress, { if (stepping.value) angleAt(AmbientClock.nanos) else angle.floatValue }, shape.spins)
    }
    androidx.compose.runtime.SideEffect { art.turning = turning && shape.spins }
    return art
}

/** The player's artwork shape, provided by the player panel. */
val LocalPlayerArtShape = androidx.compose.runtime.compositionLocalOf<PlayerArtShape?> { null }
