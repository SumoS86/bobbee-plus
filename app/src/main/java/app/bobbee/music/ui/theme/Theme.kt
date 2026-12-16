@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.theme

import android.app.WallpaperManager
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.AppGraph
import app.bobbee.music.data.ArtLoader
import app.bobbee.music.data.ColorSource
import app.bobbee.music.data.ThemeMode
import app.bobbee.music.data.artKey
import app.bobbee.music.data.look
import app.bobbee.music.ui.components.CoverPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

val LocalAppGraph = staticCompositionLocalOf<AppGraph> { error("AppGraph not provided") }
val LocalIsDark = staticCompositionLocalOf { false }

/** The saturated accent for the mini player and key buttons (see [Schemes.pop]). */
@androidx.compose.runtime.Immutable
data class PopColors(val container: Color, val content: Color)

/**
 * Static, like Material's own colours: it only ever changes in a step with them, when everything below is recomposed
 * anyway. As a dynamic one, everything reading it was recomposed a second time on the frame after every step.
 */
val LocalPop = staticCompositionLocalOf { PopColors(Color(0xFF7B1E3A), Color.White) }

@Composable
fun BobbeeTheme(graph: AppGraph, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    // Only the song, so playing, pausing and seeking don't come through here.
    val track by remember(graph) { graph.player.state.map { it.current }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(graph.player.state.value.current)

    val dark = when (settings.themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

    // The seed: playing artwork, the wallpaper, or a chosen preset.
    val picked by produceState(settings.preset.seed, settings.colorSource, settings.preset, track?.let { app.bobbee.music.online.Online.artKeyId(it) }) {
        val playing = track
        value = when (settings.colorSource) {
            ColorSource.Preset -> settings.preset.seed
            ColorSource.Wallpaper -> wallpaperSeed(context) ?: settings.preset.seed
            ColorSource.Artwork -> if (playing == null) settings.preset.seed else SeedCache.seedFor(context, playing)
        }
    }

    val seed = Schemes.shared(picked)
    val target = remember(seed, dark, settings.pureBlack) { Schemes.build(seed, dark, settings.pureBlack) }
    val popTarget = remember(seed, dark) { Schemes.pop(seed, dark).let { PopColors(it.first, it.second) } }
    val animated = animateScheme(target, popTarget)
    val scheme = animated.scheme

    // The effects in use: the chosen look, limited by Battery Saver, heat and Android's "Remove animations".
    val limits by rememberDeviceLimits()
    val look = remember(settings, limits) { app.bobbee.music.data.effectiveLook(settings.look, settings.lookAuto, limits) }
    androidx.compose.runtime.SideEffect { LookNow.look = look }

    CompositionLocalProvider(
        LocalAppGraph provides graph, LocalIsDark provides dark, LocalPop provides animated.pop, LocalLook provides look,
        LocalCornerScale provides settings.roundness.scale,
        LocalColoursFading provides animated.fading,
    ) {
        val motion = remember(look.motion) {
            if (look.motion == app.bobbee.music.data.MotionStyle.Expressive) MotionScheme.expressive() else MotionScheme.standard()
        }
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val typography = remember(fontScale) { bobbeeTypography(fontScale) }
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = motion,
            typography = typography,
        ) {
            // No press highlights (ripples) anywhere: presses are felt as a vibration instead.
            CompositionLocalProvider(androidx.compose.material3.LocalRippleConfiguration provides null, content = content)
            FadeFrames(animated.progress)
        }
    }
}

/**
 * Theme seed colours per album, so the colours for the next and previous tracks can be worked out
 * ahead of time and a swipe can bring them in already coloured.
 */
object SeedCache {
    private val cache = android.util.LruCache<Long, Int>(256)

    fun cached(track: app.bobbee.music.data.Track): Int? = cache.get(app.bobbee.music.online.Online.artKeyId(track))

    suspend fun seedFor(context: android.content.Context, track: app.bobbee.music.data.Track): Int =
        cache.get(app.bobbee.music.online.Online.artKeyId(track)) ?: withContext(Dispatchers.IO) {
            // Songs from the YouTube page take their colours from their thumbnail.
            val art = if (app.bobbee.music.online.Online.isOnline(track.path)) app.bobbee.music.online.Online.thumbBitmap(context, track, 256)
            else app.bobbee.music.data.ArtCache.pixels(context, track.artKey, app.bobbee.music.data.ArtSizes.SMALL)
            (art?.let(Schemes::seedFrom) ?: CoverPalette.forKey(track.album + track.albumArtist).bg.toArgb())
                .also { cache.put(app.bobbee.music.online.Online.artKeyId(track), it) }
        }
}

/**
 * The wallpaper colour the system uses for Material You. On Android 12+ that's the system accent palette, which
 * also follows a colour picked in "Wallpaper & style". The raw wallpaper colours are only a fallback for older
 * versions, because some launchers and live wallpapers don't report them.
 */
private suspend fun wallpaperSeed(context: android.content.Context): Int? = withContext(Dispatchers.IO) {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        runCatching { context.getColor(android.R.color.system_accent1_500) }.getOrNull()
    } else {
        runCatching {
            WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
        }.getOrNull()
    }
}

/** Steps a scheme change is drawn in: about 46 a second over the 650 ms fade, which looks the same as every frame. */
private const val SCHEME_STEPS = 30

/**
 * The least time between two steps. The easing is fastest in the middle, where the steps would otherwise land on every
 * frame of a 120 Hz screen; this leaves every other frame free, which is what a 60 Hz screen shows anyway.
 */
private const val STEP_GAP_MS = 12L

/**
 * The scheme fading from the last one to [t] over 650 ms. Every scheme change recomposes everything under the theme,
 * so instead of about 30 colours each animating every frame (some 78 full recompositions per track change at 120 Hz),
 * one progress moves with the same easing and the scheme is updated in [SCHEME_STEPS] even steps. Colours blend the
 * same way as before (Oklab). A change arriving mid-fade carries on from the colours on screen.
 */
/**
 * True while the colours are fading to a new song's: the velvet backdrop draws directly then, and goes back to its
 * kept layer once they've settled (redrawing a kept layer on every step of a fade cost more than drawing directly).
 */
val LocalColoursFading = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<Boolean>> {
    androidx.compose.runtime.mutableStateOf(false)
}

private class AnimatedScheme(
    val scheme: ColorScheme,
    val pop: PopColors,
    val fading: androidx.compose.runtime.State<Boolean>,
    val progress: androidx.compose.runtime.State<Float>,
)

/** The scheme and the accent that goes with it: they fade together, so a song change is one set of steps and not two. */
private data class Colours(val scheme: ColorScheme, val pop: PopColors)

private fun lerpColours(a: Colours, b: Colours, f: Float): Colours = if (f >= 1f) b else Colours(
    lerpScheme(a.scheme, b.scheme, f),
    PopColors(
        androidx.compose.ui.graphics.lerp(a.pop.container, b.pop.container, f),
        androidx.compose.ui.graphics.lerp(a.pop.content, b.pop.content, f),
    ),
)

@Composable
private fun animateScheme(t: ColorScheme, pop: PopColors): AnimatedScheme {
    val target = remember(t, pop) { Colours(t, pop) }
    var from by remember { androidx.compose.runtime.mutableStateOf(target) }
    var to by remember { androidx.compose.runtime.mutableStateOf(target) }
    val progress = remember { androidx.compose.animation.core.Animatable(1f) }
    var step by remember { androidx.compose.runtime.mutableIntStateOf(SCHEME_STEPS) }
    androidx.compose.runtime.LaunchedEffect(target) {
        if (target == to) return@LaunchedEffect
        // From the colours on screen, which may be part-way through the last fade.
        from = lerpColours(from, to, step / SCHEME_STEPS.toFloat())
        to = target
        step = 0
        progress.snapTo(0f)
        var last = android.os.SystemClock.uptimeMillis()
        progress.animateTo(1f, tween(650)) {
            val s = (value * SCHEME_STEPS).toInt()
            val now = android.os.SystemClock.uptimeMillis()
            if (s != step && (now - last >= STEP_GAP_MS || s >= SCHEME_STEPS)) {
                step = s
                last = now
            }
        }
        step = SCHEME_STEPS
    }
    val fading = remember { androidx.compose.runtime.derivedStateOf { step < SCHEME_STEPS } }
    val now = remember(from, to, step) { if (step >= SCHEME_STEPS) to else lerpColours(from, to, step / SCHEME_STEPS.toFloat()) }
    return AnimatedScheme(now.scheme, now.pop, fading, progress.asState())
}

/**
 * Draws a frame on every refresh of a fade, not only those with a step, by moving one pixel that can't be seen. After a
 * missed refresh Android wants the next frame within that one refresh (8.3 ms at 120 Hz, against 25 ms while frames
 * keep coming), which a step takes longer than, so the steps landed unevenly. Nothing is drawn once the fade is over.
 */
@Composable
private fun FadeFrames(progress: androidx.compose.runtime.State<Float>) {
    androidx.compose.foundation.layout.Spacer(
        Modifier
            .layout { measurable, _ ->
                val pixel = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(1, 1))
                layout(1, 1) { pixel.place(0, 0) }
            }
            .graphicsLayer { translationX = progress.value }
            // White, multiplied: it changes nothing, but unlike a transparent one it isn't skipped.
            .drawBehind { drawRect(Color.White, blendMode = androidx.compose.ui.graphics.BlendMode.Modulate) },
    )
}

/** [a] blended toward [b] by [f], token by token. */
private fun lerpScheme(a: ColorScheme, b: ColorScheme, f: Float): ColorScheme = if (f >= 1f) b else b.copy(
        primary = androidx.compose.ui.graphics.lerp(a.primary, b.primary, f),
        onPrimary = androidx.compose.ui.graphics.lerp(a.onPrimary, b.onPrimary, f),
        primaryContainer = androidx.compose.ui.graphics.lerp(a.primaryContainer, b.primaryContainer, f),
        onPrimaryContainer = androidx.compose.ui.graphics.lerp(a.onPrimaryContainer, b.onPrimaryContainer, f),
        inversePrimary = androidx.compose.ui.graphics.lerp(a.inversePrimary, b.inversePrimary, f),
        secondary = androidx.compose.ui.graphics.lerp(a.secondary, b.secondary, f),
        onSecondary = androidx.compose.ui.graphics.lerp(a.onSecondary, b.onSecondary, f),
        secondaryContainer = androidx.compose.ui.graphics.lerp(a.secondaryContainer, b.secondaryContainer, f),
        onSecondaryContainer = androidx.compose.ui.graphics.lerp(a.onSecondaryContainer, b.onSecondaryContainer, f),
        tertiary = androidx.compose.ui.graphics.lerp(a.tertiary, b.tertiary, f),
        onTertiary = androidx.compose.ui.graphics.lerp(a.onTertiary, b.onTertiary, f),
        tertiaryContainer = androidx.compose.ui.graphics.lerp(a.tertiaryContainer, b.tertiaryContainer, f),
        onTertiaryContainer = androidx.compose.ui.graphics.lerp(a.onTertiaryContainer, b.onTertiaryContainer, f),
        background = androidx.compose.ui.graphics.lerp(a.background, b.background, f),
        onBackground = androidx.compose.ui.graphics.lerp(a.onBackground, b.onBackground, f),
        surface = androidx.compose.ui.graphics.lerp(a.surface, b.surface, f),
        onSurface = androidx.compose.ui.graphics.lerp(a.onSurface, b.onSurface, f),
        surfaceVariant = androidx.compose.ui.graphics.lerp(a.surfaceVariant, b.surfaceVariant, f),
        onSurfaceVariant = androidx.compose.ui.graphics.lerp(a.onSurfaceVariant, b.onSurfaceVariant, f),
        surfaceTint = androidx.compose.ui.graphics.lerp(a.surfaceTint, b.surfaceTint, f),
        inverseSurface = androidx.compose.ui.graphics.lerp(a.inverseSurface, b.inverseSurface, f),
        inverseOnSurface = androidx.compose.ui.graphics.lerp(a.inverseOnSurface, b.inverseOnSurface, f),
        outline = androidx.compose.ui.graphics.lerp(a.outline, b.outline, f),
        outlineVariant = androidx.compose.ui.graphics.lerp(a.outlineVariant, b.outlineVariant, f),
        surfaceBright = androidx.compose.ui.graphics.lerp(a.surfaceBright, b.surfaceBright, f),
        surfaceDim = androidx.compose.ui.graphics.lerp(a.surfaceDim, b.surfaceDim, f),
        surfaceContainerLowest = androidx.compose.ui.graphics.lerp(a.surfaceContainerLowest, b.surfaceContainerLowest, f),
        surfaceContainerLow = androidx.compose.ui.graphics.lerp(a.surfaceContainerLow, b.surfaceContainerLow, f),
        surfaceContainer = androidx.compose.ui.graphics.lerp(a.surfaceContainer, b.surfaceContainer, f),
        surfaceContainerHigh = androidx.compose.ui.graphics.lerp(a.surfaceContainerHigh, b.surfaceContainerHigh, f),
        surfaceContainerHighest = androidx.compose.ui.graphics.lerp(a.surfaceContainerHighest, b.surfaceContainerHighest, f),
        primaryFixed = androidx.compose.ui.graphics.lerp(a.primaryFixed, b.primaryFixed, f),
        primaryFixedDim = androidx.compose.ui.graphics.lerp(a.primaryFixedDim, b.primaryFixedDim, f),
        onPrimaryFixed = androidx.compose.ui.graphics.lerp(a.onPrimaryFixed, b.onPrimaryFixed, f),
        tertiaryFixed = androidx.compose.ui.graphics.lerp(a.tertiaryFixed, b.tertiaryFixed, f),
        tertiaryFixedDim = androidx.compose.ui.graphics.lerp(a.tertiaryFixedDim, b.tertiaryFixedDim, f),
        onTertiaryFixed = androidx.compose.ui.graphics.lerp(a.onTertiaryFixed, b.onTertiaryFixed, f),
)

/** How round corners are, from Settings › Appearance › Roundness (1 is Bobbee's usual). */
val LocalCornerScale = androidx.compose.runtime.compositionLocalOf { 1f }

/** A card, row or artwork corner of [radius], scaled by the roundness setting. Pills and circles don't use this. */
@Composable
fun corners(radius: androidx.compose.ui.unit.Dp): androidx.compose.ui.graphics.Shape =
    androidx.compose.foundation.shape.RoundedCornerShape(radius * LocalCornerScale.current)
