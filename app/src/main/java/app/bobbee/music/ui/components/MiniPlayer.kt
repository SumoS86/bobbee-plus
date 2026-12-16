@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.ColorSource
import app.bobbee.music.data.MiniArtwork
import app.bobbee.music.data.SeekbarStyle
import app.bobbee.music.data.Track
import app.bobbee.music.data.formatDuration
import app.bobbee.music.ui.theme.LocalAppGraph
import app.bobbee.music.ui.theme.LocalIsDark
import app.bobbee.music.ui.theme.LocalLook
import app.bobbee.music.ui.theme.LocalPop
import app.bobbee.music.ui.theme.Schemes
import app.bobbee.music.ui.theme.SeedCache
import app.bobbee.music.ui.theme.accentFill
import app.bobbee.music.ui.theme.softShadow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.abs
import kotlin.math.sin

/** The Capsule's height, and where its artwork sits, so the player can grow the artwork from there. */
internal val MiniHeight = 64.dp
internal val MiniArtSize = 48.dp
internal val MiniArtStart = 8.dp

/** Where the Capsule floats: this far in from the sides of the screen and up from what's below it. */
internal val MiniSide = 12.dp
internal val MiniBottom = 10.dp

/** The Wave seek pill: its height, and the room it takes above the Capsule (its height and the gap under it). */
internal val WavePillHeight = 36.dp
internal val WavePillSpace = 44.dp

/**
 * How much of the bottom of a screen the mini player covers (the Capsule, the room under it and the Wave pill's above
 * it), or 0 without it. Screens run on behind the Capsule, which floats over them like the other floating buttons, so a
 * list adds this to the room at its end to scroll its last rows clear, and a floating button sits this much higher.
 * It changes as the mini player comes and goes.
 */
val LocalMiniClearance = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<androidx.compose.ui.unit.Dp>> {
    mutableStateOf(0.dp)
}

/** [LocalMiniClearance] now. */
@Composable
fun miniClearance(): androidx.compose.ui.unit.Dp = LocalMiniClearance.current.value

/**
 * Padding with the mini player's room ([LocalMiniClearance]) added to [bottom], for the end of a list or under a
 * floating button. With [orNavBar], for screens without the tabs, the room is the mini player's or the navigation
 * bar's, whichever is taller (the mini player's room already counts the bar under it). It's read as the screen is laid
 * out, not composed, so the Capsule coming and going only lays the screen out again.
 */
@Composable
fun miniPadding(
    start: androidx.compose.ui.unit.Dp = 0.dp,
    top: androidx.compose.ui.unit.Dp = 0.dp,
    end: androidx.compose.ui.unit.Dp = 0.dp,
    bottom: androidx.compose.ui.unit.Dp = 0.dp,
    orNavBar: Boolean = false,
): androidx.compose.foundation.layout.PaddingValues {
    val mini = LocalMiniClearance.current
    val bar = androidx.compose.foundation.layout.WindowInsets.navigationBars
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(mini, bar, density, start, top, end, bottom, orNavBar) {
        MiniPadding(start, top, end, bottom, mini, if (orNavBar) bar else null, density)
    }
}

@androidx.compose.runtime.Stable
private class MiniPadding(
    private val start: androidx.compose.ui.unit.Dp,
    private val top: androidx.compose.ui.unit.Dp,
    private val end: androidx.compose.ui.unit.Dp,
    private val bottom: androidx.compose.ui.unit.Dp,
    private val mini: androidx.compose.runtime.State<androidx.compose.ui.unit.Dp>,
    private val bar: androidx.compose.foundation.layout.WindowInsets?,
    private val density: androidx.compose.ui.unit.Density,
) : androidx.compose.foundation.layout.PaddingValues {
    override fun calculateLeftPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) =
        if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr) start else end
    override fun calculateTopPadding() = top
    override fun calculateRightPadding(layoutDirection: androidx.compose.ui.unit.LayoutDirection) =
        if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr) end else start
    override fun calculateBottomPadding(): androidx.compose.ui.unit.Dp {
        val under = bar?.getBottom(density)?.let { with(density) { it.toDp() } } ?: 0.dp
        return bottom + maxOf(mini.value, under)
    }
}

/** How often the mini player's slow, steady motion (the glow's breathing, the Wave pill's drift) takes a step: about 30 a second. */
private const val AMBIENT_STEP_MS = 33L

/** The glow's breath at frame time [now]: a cycle of about 2.9 s. */
private fun breathAt(now: Long): Float = sin((now / 1_000_000_000.0 * 2.2) % (2 * Math.PI)).toFloat()

/**
 * The glow's brightness [now], easing on from [from] at [lit] towards fully lit with the same time constant as the
 * frame-by-frame easing (about 0.45 s); by then it's within 1% of it, so this only finishes the last of the ease.
 */
private fun steadyGlow(lit: Float, from: Long, now: Long): Float {
    if (now <= from) return lit
    return 1f - (1f - lit) * kotlin.math.exp(-2.2f * (now - from) / 1_000_000_000f)
}

@Immutable
internal data class MiniColors(val container: Color, val content: Color)

/**
 * The Capsule's contents: the artwork (with its glow behind the title), the title and artist, play (with the
 * progress [ring], or a little bigger without it) and next. Previous is the swipe to the right. The card around it
 * (its pill shape, surface, shadow and gestures) belongs to [PlayerPanel]. [artAlpha] hides the artwork while the
 * player is growing it into the full player's artwork.
 */
@Composable
internal fun MiniCard(
    track: Track,
    playing: Boolean,
    artStyle: MiniArtwork,
    ring: Boolean,
    artAlpha: () -> Float,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val hub = LocalAppGraph.current.player
    val cs = MaterialTheme.colorScheme
    val colors = rememberMiniColors(track)

    Box(Modifier.fillMaxWidth().height(MiniHeight)) {
        MiniGlow(track, playing, colors.container, Modifier.matchParentSize())
        Row(Modifier.fillMaxSize().padding(start = MiniArtStart, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(onClickLabel = "Open player", onClick = onOpen),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MiniArt(track, artStyle, artAlpha)
                Column(Modifier.weight(1f)) {
                    Text(
                        track.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track.artist,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            if (ring) {
                // Read only while drawing the ring, so playing doesn't recompose the card four times a second.
                val position = hub.position.collectAsStateWithLifecycle()
                val duration = remember(hub) { hub.state.map { it.durationMs }.distinctUntilChanged() }.collectAsStateWithLifecycle(0L)
                val trackColor = cs.onSurface.copy(alpha = 0.12f)
                val progress = remember(position, duration) {
                    { duration.value.let { d -> if (d > 0) position.value.toFloat() / d else 0f } }
                }
                PlayButton(
                    playing, colors.container, colors.content, size = 40.dp, iconSize = 24.dp, onClick = onToggle,
                    ring = PlayRing(progress, colors.container, trackColor),
                )
            } else {
                PlayButton(playing, colors.container, colors.content, size = 44.dp, iconSize = 26.dp, onClick = onToggle)
            }
            Spacer(Modifier.width(12.dp))
            SkipButton(Icons.Rounded.SkipNext, "Next track", direction = 1, size = 44.dp, iconSize = 28.dp, tint = cs.onSurfaceVariant, onClick = onNext)
        }
    }
}

/**
 * The Capsule's artwork. Glow: round, with a hairline light rim and a small shadow. Spinning: the player's artwork
 * shape, turning while it plays (shared with the full player, see [LocalPlayerArtShape]).
 */
@Composable
private fun MiniArt(track: Track, style: MiniArtwork, alpha: () -> Float) {
    when (style) {
        MiniArtwork.Glow -> Box(
            Modifier
                .size(MiniArtSize)
                .graphicsLayer { this.alpha = alpha() }
                .softShadow(Color.Black.copy(alpha = 0.3f), CircleShape, blur = 6.dp, offset = androidx.compose.ui.unit.DpOffset(0.dp, 2.dp)),
        ) {
            PlayerArtwork(track, Modifier.fillMaxSize(), CircleShape)
            Box(Modifier.matchParentSize().border(Dp.Hairline, Color.White.copy(alpha = 0.1f), CircleShape))
        }
        MiniArtwork.Spinning -> {
            // Turning, it's cut out by a turning mask, as the full player's is ([ShapedPlayerArtwork]): clipped to its
            // turning shape instead, its layer's outline changed at every step, which counts as the artwork moving, and
            // while an accessibility service is on, each move had the whole screen looked over again for it.
            val shared = LocalPlayerArtShape.current
            if (shared != null) {
                ShapedPlayerArtwork(track, shared, Modifier.size(MiniArtSize), alpha = alpha)
            } else {
                val fallback = app.bobbee.music.ui.theme.corners(12.dp)
                PlayerArtwork(
                    track,
                    Modifier
                        .size(MiniArtSize)
                        .graphicsLayer {
                            this.alpha = alpha()
                            shape = fallback
                            clip = true
                        },
                    RectangleShape,
                )
            }
        }
    }
}

/**
 * The artwork's own colours glowing behind it, inside the Capsule and under the title, like a bobbee. While playing
 * it stretches to the right (3.2 times as wide and 1.9 times as tall, from a point 30% across the artwork) and
 * breathes slowly; paused, it draws back to a small faint glow. The fade is the layer's alpha; the stretch and the
 * breathing are drawn (a single image in a layer of its own), and neither recomposes anything.
 */
@Composable
private fun MiniGlow(track: Track, playing: Boolean, fallback: Color, modifier: Modifier) {
    val glow by rememberArtGlow(track)
    val breathing = LocalLook.current.artworkMotion
    val lit = remember { mutableFloatStateOf(if (playing) 1f else 0f) }
    val breath = remember { mutableFloatStateOf(0f) }
    // Once it's just breathing, it steps with the shared clock (about 30 times a second, which is as smooth: it moves
    // slowly), worked out where it's read from the clock's latest step, so it changes in the same frames as the
    // artwork's turn and the playing bars. [steadyFrom] is when that began (0 while easing in or out every frame).
    var steadyFrom by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val steadyLit = remember { floatArrayOf(1f) }
    AmbientClock.Use(steadyFrom != 0L)
    LaunchedEffect(playing, breathing) {
        if (steadyFrom != 0L) {
            // Leaving the steady breath: carry on from where it was last shown.
            lit.floatValue = steadyGlow(steadyLit[0], steadyFrom, AmbientClock.nanos)
            breath.floatValue = breathAt(AmbientClock.nanos)
            steadyFrom = 0L
        }
        val target = if (playing) 1f else 0f
        var last = withFrameNanos { it }
        var settled = false
        while (!settled) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
                last = now
                // Eases with a time constant of about 0.45 s, a little slower than the wave, so it breathes in and out.
                lit.floatValue += (target - lit.floatValue) * (dt * 2.2f).coerceAtMost(1f)
                breath.floatValue = if (playing && breathing) breathAt(now) else breath.floatValue * (1f - (dt * 4f).coerceAtMost(1f))
            }
            if (playing && breathing && abs(target - lit.floatValue) < 0.01f) {
                steadyLit[0] = lit.floatValue
                steadyFrom = last
                return@LaunchedEffect
            }
            settled = !(playing && breathing) && abs(target - lit.floatValue) < 0.002f && abs(breath.floatValue) < 0.002f
        }
        lit.floatValue = target
        breath.floatValue = 0f
    }
    val density = LocalDensity.current
    val art = with(density) { MiniArtSize.toPx() }
    val artLeft = with(density) { MiniArtStart.toPx() }
    val span = art * ArtBlur.GLOW_SPAN
    // How far it's lit (0 to 1) and how far into a breath (-1 to 1), read where they're used, so only that changes.
    fun litNow(): Float = steadyFrom.let { from -> if (from != 0L) steadyGlow(steadyLit[0], from, AmbientClock.nanos) else lit.floatValue }
    fun breathNow(): Float = steadyFrom.let { from -> if (from != 0L) breathAt(maxOf(AmbientClock.nanos, from)) else breath.floatValue }
    Spacer(
        modifier
            .graphicsLayer {
                alpha = 0.2f + 0.7f * litNow()
                // It's one drawing, so it can be drawn faded rather than drawn into a layer of its own and that faded,
                // which was an extra pass on every frame the mini player is on screen.
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            // The stretch is part of the drawing, not the layer's scale: a layer that changes its scale counts as moved,
            // and while an accessibility service is on, each move had the whole screen looked over again for it, 30
            // times a second for as long as a song played. It redraws by itself ([drawAlone]), so a step redraws just
            // the glow; the room past its edges is its reach above and below the Capsule as the player opens.
            .drawAlone(outset = 96.dp) {
                val v = litNow()
                val b = breathNow()
                val center = Offset(artLeft + art / 2f, size.height / 2f)
                val image = glow
                scale(1.3f + v * (1.9f + 0.18f * b), 1.3f + v * (0.6f + 0.12f * b), pivot = Offset(artLeft + art * 0.3f, size.height / 2f)) {
                    if (image != null) {
                        drawImage(
                            image,
                            dstOffset = androidx.compose.ui.unit.IntOffset((center.x - span / 2f).toInt(), (center.y - span / 2f).toInt()),
                            dstSize = IntSize(span.toInt(), span.toInt()),
                            filterQuality = FilterQuality.Low,
                        )
                    } else {
                        // No artwork: a soft glow of the song's colour instead.
                        drawCircle(
                            Brush.radialGradient(listOf(fallback, fallback.copy(alpha = 0f)), center, span / 2f),
                            radius = span / 2f,
                            center = center,
                        )
                    }
                }
            },
    )
}

/**
 * The Wave seek pill above the Capsule: the player's wavy seek bar and both times, in a pill filled exactly like the
 * play button. Press or drag anywhere on it to move through the song: the song holds still under the finger (the
 * time on the left follows it, and the thumb grows) and moves when you let go. It takes every drag it starts, so a
 * scrub can never reach the Capsule's skip swipe. The position is only read while drawing and in the times.
 */
@Composable
internal fun WaveSeekPill(modifier: Modifier = Modifier) {
    val graph = LocalAppGraph.current
    val hub = graph.player
    val pop = LocalPop.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val position = hub.position.collectAsStateWithLifecycle()
    val duration by remember(hub) { hub.state.map { it.durationMs }.distinctUntilChanged() }.collectAsStateWithLifecycle(0L)
    val playing by remember(hub) { hub.state.map { it.playWhenReady }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    var scrub by remember { mutableStateOf<Float?>(null) }
    val fraction = { scrub ?: duration.let { d -> if (d > 0) (position.value.toFloat() / d).coerceIn(0f, 1f) else 0f } }
    val style = settings.playerSeekbar
    // The wave drifts in steps like the glow breathes, so a song playing doesn't keep the screen redrawing every frame.
    val wave = rememberWave(playing && scrub == null && style == SeekbarStyle.Wavy, stepMs = AMBIENT_STEP_MS)
    val density = LocalDensity.current
    val strokePx = with(density) { (if (style == SeekbarStyle.Thick) 6.dp else 4.dp).toPx() }
    val stroke = remember(strokePx) { Stroke(strokePx, cap = StrokeCap.Round) }
    val thumbW by animateDpAsState(if (scrub != null) 6.dp else 4.dp, Motion.spatial(), label = "pillThumbW")
    val thumbH by animateDpAsState(if (scrub != null) 26.dp else 20.dp, Motion.spatial(), label = "pillThumbH")
    val content = pop.content
    // Where the bar is within the pill, so a press anywhere maps onto it (the times can widen, so it isn't fixed).
    val placed = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(2) }

    Row(
        modifier
            .fillMaxWidth()
            .height(WavePillHeight)
            .accentFill(pop.container, CircleShape)
            .onGloballyPositioned { placed[0] = it }
            .pointerInput(duration) {
                fun at(x: Float): Float {
                    val pill = placed[0]
                    val bar = placed[1]
                    if (pill == null || bar == null || !pill.isAttached || !bar.isAttached) return 0f
                    val from = pill.localPositionOf(bar, Offset.Zero).x
                    return ((x - from) / bar.size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    scrub = at(down.position.x)
                    var x = down.position.x
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.positionChange() != Offset.Zero) {
                            x = change.position.x
                            scrub = at(x)
                        }
                        change.consume()
                        if (!change.pressed) break
                    }
                    val to = at(x)
                    if (duration > 0) hub.seekTo((to * duration).toLong())
                    scrub = null
                }
            }
            .semantics {
                val f = fraction()
                contentDescription = "Seek"
                stateDescription = "${formatDuration((f * duration).toLong())} of ${formatDuration(duration)}"
                progressBarRangeInfo = ProgressBarRangeInfo(f, 0f..1f)
                setProgress { v ->
                    hub.seekTo((v.coerceIn(0f, 1f) * duration).toLong())
                    true
                }
            }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PillTime(
            { scrub?.let { (it * duration).toLong() } ?: position.value.coerceAtMost(duration.takeIf { it > 0 } ?: Long.MAX_VALUE) },
            content.copy(alpha = if (scrub != null) 1f else 0.78f),
            TextAlign.Start,
        )
        Canvas(Modifier.weight(1f).height(24.dp).onGloballyPositioned { placed[1] = it }) {
            if (size.width <= stroke.width) return@Canvas
            val f = fraction()
            drawWave(wave, f, content, content.copy(alpha = 0.3f), stroke, endDot = content.copy(alpha = 0.55f))
            val tw = thumbW.toPx()
            val th = thumbH.toPx()
            val half = stroke.width / 2f
            val x = (size.width * f).coerceIn(half, size.width - half)
            drawRoundRect(
                content,
                topLeft = Offset(x - tw / 2f, (size.height - th) / 2f),
                size = Size(tw, th),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(tw / 2f),
            )
        }
        PillTime(
            {
                val shown = scrub?.let { (it * duration).toLong() } ?: position.value
                if (settings.playerTimeLeft && duration > 0) -(duration - shown.coerceAtMost(duration)) else duration
            },
            content.copy(alpha = 0.78f),
            TextAlign.End,
        )
    }
}

/**
 * One of the pill's times, from [ms] (negative for time left). It only recomposes when the second it shows changes,
 * not on every position update.
 */
@Composable
private fun PillTime(ms: () -> Long, color: Color, align: TextAlign) {
    val second by remember { derivedStateOf { ms().let { if (it < 0) -((-it + 999) / 1000) else it / 1000 } } }
    Text(
        if (second < 0) "−" + formatDuration(-second * 1000) else formatDuration(second * 1000),
        style = MaterialTheme.typography.labelMedium.copy(
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
            letterSpacing = 0.24.sp,
        ),
        color = color,
        textAlign = align,
        maxLines = 1,
        softWrap = false,
        // Wide enough for 0:00, wider for a minus sign or an hour.
        modifier = Modifier.widthIn(min = 34.dp),
    )
}

/**
 * The card's colours come from its own track's artwork (when colours follow the artwork), so a card
 * arriving for the next track already has the right colours before the rest of the app recolours.
 */
@Composable
internal fun rememberMiniColors(track: Track): MiniColors {
    val graph = LocalAppGraph.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val pop = LocalPop.current
    val dark = LocalIsDark.current
    val context = LocalContext.current
    val themed = MiniColors(pop.container, pop.content)
    if (settings.colorSource != ColorSource.Artwork) return themed
    val seed by produceState(SeedCache.cached(track), app.bobbee.music.online.Online.artKeyId(track)) { value = SeedCache.seedFor(context, track) }
    val s = seed ?: return themed
    val (bg, fg) = remember(s, dark) { Schemes.pop(s, dark) }
    val container by animateColorAsState(bg, Motion.effect(), label = "miniBg")
    val content by animateColorAsState(fg, Motion.effect(), label = "miniFg")
    return MiniColors(container, content)
}
