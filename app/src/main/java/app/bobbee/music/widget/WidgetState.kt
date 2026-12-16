package app.bobbee.music.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import app.bobbee.music.data.TrackMetaEntity
import app.bobbee.music.data.artKey
import app.bobbee.music.playback.PlaybackState
import app.bobbee.music.ui.theme.Schemes
import app.bobbee.music.ui.theme.SeedCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * What the widgets show, saved so they can be drawn again after Bobbee's process has gone: the song, whether it's
 * playing or liked, what's next, and its colours for light and dark (as ARGB). The cover and the play button are
 * pictures beside it ([WidgetStore.art], [WidgetStore.button]).
 */
data class WidgetSnapshot(
    val path: String? = null,
    val title: String = "",
    val artist: String = "",
    val next: String? = null,
    val playing: Boolean = false,
    val liked: Boolean = false,
    val hasArt: Boolean = false,
    val surfaceDay: Int = 0xFFFBEEF1.toInt(),
    val surfaceNight: Int = 0xFF1F0F15.toInt(),
    val textDay: Int = 0xFF22181B.toInt(),
    val textNight: Int = 0xFFF3E2E7.toInt(),
    val subDay: Int = 0xFF524348.toInt(),
    val subNight: Int = 0xFFD6C1C7.toInt(),
    val popContent: Int = 0xFFFFFFFF.toInt(),
    /** Changes whenever the pictures do, so a widget host can't show a stale cached one. */
    val stamp: Long = 0,
) {
    val isEmpty: Boolean get() = path == null

    fun toJson(): String = JSONObject()
        .put("path", path).put("title", title).put("artist", artist).put("next", next)
        .put("playing", playing).put("liked", liked).put("hasArt", hasArt)
        .put("surfaceDay", surfaceDay).put("surfaceNight", surfaceNight).put("textDay", textDay).put("textNight", textNight)
        .put("subDay", subDay).put("subNight", subNight).put("popContent", popContent).put("stamp", stamp)
        .toString()

    companion object {
        fun fromJson(s: String): WidgetSnapshot = runCatching {
            val o = JSONObject(s)
            WidgetSnapshot(
                path = o.optString("path").takeIf { it.isNotEmpty() && it != "null" },
                title = o.optString("title"), artist = o.optString("artist"),
                next = o.optString("next").takeIf { it.isNotEmpty() && it != "null" },
                playing = o.optBoolean("playing"), liked = o.optBoolean("liked"), hasArt = o.optBoolean("hasArt"),
                surfaceDay = o.optInt("surfaceDay"), surfaceNight = o.optInt("surfaceNight"),
                textDay = o.optInt("textDay"), textNight = o.optInt("textNight"),
                subDay = o.optInt("subDay"), subNight = o.optInt("subNight"),
                popContent = o.optInt("popContent"), stamp = o.optLong("stamp"),
            )
        }.getOrDefault(WidgetSnapshot())
    }
}

/** A snapshot with its pictures loaded: what a widget draws. */
data class WidgetShown(val snap: WidgetSnapshot = WidgetSnapshot(), val art: Bitmap? = null, val button: Bitmap? = null)

/** Where the snapshot and its pictures live: a small preferences file and two PNGs in the app's own files. */
object WidgetStore {
    private const val PREFS = "widget"
    private const val KEY = "snapshot"

    private val _shown = MutableStateFlow(WidgetShown())

    /** What the widgets show now; [publish] brings it up to date with what's saved. */
    val shown: StateFlow<WidgetShown> = _shown.asStateFlow()

    private fun dir(context: Context) = File(context.filesDir, "widget").apply { mkdirs() }
    fun artFile(context: Context) = File(dir(context), "art.png")
    fun buttonFile(context: Context) = File(dir(context), "button.png")

    fun read(context: Context): WidgetSnapshot =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.let(WidgetSnapshot::fromJson) ?: WidgetSnapshot()

    fun write(context: Context, s: WidgetSnapshot) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, s.toJson()).apply()
    }

    fun art(context: Context): Bitmap? = artFile(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    fun button(context: Context): Bitmap? = buttonFile(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** Shows what's saved. The pictures are only read again when they've changed. */
    fun publish(context: Context) {
        val snap = read(context)
        val old = _shown.value
        _shown.value = if (old.snap.stamp == snap.stamp && old.button != null) old.copy(snap = snap)
        else WidgetShown(snap, art(context), button(context))
    }

    fun save(file: File, bitmap: Bitmap) {
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/**
 * Keeps the widgets in step with the player. It only does anything while at least one Bobbee widget is on a home
 * screen, and only when the song, play/pause or the like changes (never per frame or on position). On a new album it
 * works out the colours and redraws the cover and the play button, then asks the widgets to redraw.
 */
class WidgetUpdater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val state: StateFlow<PlaybackState>,
    private val meta: StateFlow<Map<String, TrackMetaEntity>>,
) {
    private data class Key(val track: app.bobbee.music.data.Track?, val playing: Boolean, val liked: Boolean, val next: String?)

    private var lastArtKey: Long? = null
    private val refreshing = Mutex()

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            combine(state, meta, ::key)
                .distinctUntilChanged()
                .debounce(250)
                .collectLatest { key ->
                    if (!hasWidgets()) return@collectLatest
                    refresh(key)
                    BobbeeWidget().updateAll(context)
                }
        }
    }

    /** Works out the snapshot for what's playing now, whether or not a widget is placed yet. */
    suspend fun refreshNow() = refresh(key(state.value, meta.value))

    private fun key(s: PlaybackState, m: Map<String, TrackMetaEntity>): Key {
        val t = s.current
        return Key(t, s.playWhenReady, t != null && m[t.path]?.liked == true, s.queue.getOrNull(s.index + 1)?.track?.title)
    }

    /** One at a time: a widget being placed and the player changing can both ask. */
    private suspend fun refresh(key: Key) = refreshing.withLock {
        withContext(Dispatchers.IO) {
            save(key)
            WidgetStore.publish(context)
        }
    }

    private suspend fun hasWidgets(): Boolean =
        runCatching { GlanceAppWidgetManager(context).getGlanceIds(BobbeeWidget::class.java).isNotEmpty() }.getOrDefault(false)

    private suspend fun save(key: Key) {
        val track = key.track
        val old = WidgetStore.read(context)
        if (track == null) {
            // Keep showing the last song (as paused) rather than going blank when the queue is cleared or restored late.
            WidgetStore.write(context, old.copy(playing = false))
            return
        }
        val artKey = app.bobbee.music.online.Online.artKeyId(track)
        var next = old.copy(
            path = track.path, title = track.title, artist = track.artist, next = key.next,
            playing = key.playing, liked = key.liked,
        )
        if (artKey != lastArtKey || old.path == null) {
            lastArtKey = artKey
            val art = runCatching {
                if (app.bobbee.music.online.Online.isOnline(track.path)) app.bobbee.music.online.Online.thumbBitmap(context, track, 512)
                else app.bobbee.music.data.ArtCache.pixels(context, track.artKey, app.bobbee.music.data.ArtSizes.MEDIUM)
            }.getOrNull()?.let { app.bobbee.music.data.readable(it) }
            val seed = SeedCache.seedFor(context, track)
            val day = Schemes.build(seed, dark = false, pureBlack = false)
            val night = Schemes.build(seed, dark = true, pureBlack = false)
            val pop = Schemes.pop(seed, dark = isNight())
            if (art != null) WidgetStore.save(WidgetStore.artFile(context), squareCover(art))
            else WidgetStore.artFile(context).delete()
            WidgetStore.save(WidgetStore.buttonFile(context), accentButton(pop.first.toArgb()))
            next = next.copy(
                hasArt = art != null,
                surfaceDay = day.surfaceContainer.toArgb(), surfaceNight = night.surfaceContainer.toArgb(),
                textDay = day.onSurface.toArgb(), textNight = night.onSurface.toArgb(),
                subDay = day.onSurfaceVariant.toArgb(), subNight = night.onSurfaceVariant.toArgb(),
                popContent = pop.second.toArgb(), stamp = System.currentTimeMillis(),
            )
        }
        WidgetStore.write(context, next)
    }

    private fun isNight(): Boolean =
        (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES

    companion object {
        const val ART_PX = 512
        const val BUTTON_PX = 224
    }
}

/** The middle of [art] as a square [px] wide, as covers are shown everywhere else (many are wide video thumbnails). */
internal fun squareCover(art: Bitmap, px: Int = WidgetUpdater.ART_PX): Bitmap {
    val side = minOf(art.width, art.height)
    val m = android.graphics.Matrix().apply { setScale(px / side.toFloat(), px / side.toFloat()) }
    return Bitmap.createBitmap(art, (art.width - side) / 2, (art.height - side) / 2, side, side, m, true)
}

/**
 * The widget's play button as a picture, since widgets can't draw gradients: the accent as on the app's own play button
 * (see ui/theme/Accent.kt), a circle of [argb] fading to a greyed tone across it, on a soft glow of the same colour.
 */
internal fun accentButton(argb: Int, px: Int = WidgetUpdater.BUTTON_PX): Bitmap {
    val color = androidx.compose.ui.graphics.Color(argb)
    val grey = color.copy(alpha = 0.78f).compositeOver(androidx.compose.ui.graphics.Color(0xFF9E9E9E)).toArgb()
    val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val r = px * 0.40f
    val cx = px / 2f
    val cy = px / 2f - px * 0.02f
    val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = argb
        alpha = 160
        maskFilter = BlurMaskFilter(px * 0.06f, BlurMaskFilter.Blur.NORMAL)
    }
    c.drawCircle(cx, cy + px * 0.02f, r * 1.02f, glow)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, intArrayOf(argb, grey, grey), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
    }
    c.drawCircle(cx, cy, r, fill)
    return out
}
