@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.screens.settings

import app.bobbee.music.data.SettingsPage
import app.bobbee.music.data.withLook
import app.bobbee.music.data.look
import app.bobbee.music.data.Look
import app.bobbee.music.data.LookPresets
import app.bobbee.music.data.LookMode
import app.bobbee.music.data.SettingsRegistry
import app.bobbee.music.data.SettingEntry
import app.bobbee.music.data.Availability
import android.content.Context
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.components.BigTitle
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.components.LocalPlayerPanel
import app.bobbee.music.ui.components.PlayerPage
import app.bobbee.music.ui.components.PolygonShape
import app.bobbee.music.ui.components.SectionLabel
import app.bobbee.music.ui.components.TopBar
import app.bobbee.music.ui.components.segmentShape
import app.bobbee.music.ui.components.polygon
import app.bobbee.music.ui.theme.LocalAppGraph
import kotlinx.coroutines.delay
import app.bobbee.music.ui.components.miniPadding

/** The setting a page was opened at (from search), and whether it has been shown yet. */
class SettingFocus(val id: String, val shown: MutableState<Boolean>)

val LocalSettingFocus = staticCompositionLocalOf<SettingFocus?> { null }

/**
 * Every settings page: a back arrow, the page's title (the same words as the row that opened it), and its groups
 * in one scroll, kept to a comfortable width on tablets. [focus] scrolls to that setting and flashes it.
 */
@Composable
fun SettingsScaffold(
    title: String,
    focus: String? = null,
    /** Replaces the back arrow's usual going back, for pages that check first. */
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val nav = LocalActions.current
    val shown = rememberSaveable { mutableStateOf(false) }
    val target = remember(focus) { focus?.let { SettingFocus(it, shown) } }
    CompositionLocalProvider(LocalSettingFocus provides target) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            TopBar("", onBack = onBack ?: nav::back) { Row(verticalAlignment = Alignment.CenterVertically, content = actions) }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(miniPadding(orNavBar = true)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                    BigTitle(title)
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }
}

/** A group's heading, with room above it to separate it from the group before. */
@Composable
fun SettingsGroup(title: String, first: Boolean = false) {
    SectionLabel(title, Modifier.padding(top = if (first) 0.dp else 16.dp))
}

/** A longer explanation under a group, instead of squeezing it into a row's one-line summary. */
@Composable
fun SettingsFooter(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
    )
}

/**
 * Marks the row for setting [id]: when the page was opened at it, the page scrolls it into view and it flashes
 * twice in the accent colour, so it's easy to spot.
 */
fun Modifier.settingAnchor(id: String, shape: Shape): Modifier = settingAnchor(listOf(id), shape)

/** The same, for a row that several search entries lead to (such as "Between songs", found as "Crossfade" too). */
fun Modifier.settingAnchor(ids: List<String>, shape: Shape): Modifier = composed {
    val focus = LocalSettingFocus.current
    if (focus == null || focus.id !in ids) return@composed Modifier
    val requester = remember { BringIntoViewRequester() }
    val flash = remember { Animatable(0f) }
    val color = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(focus) {
        if (focus.shown.value) return@LaunchedEffect
        focus.shown.value = true
        delay(320) // let the page finish sliding in
        // Ask for room around the row too, so it lands clear of the edges and the mini player, not at the very bottom.
        val room = with(density) { 160.dp.toPx() }
        requester.bringIntoView(Rect(0f, -room, bounds.width.toFloat(), bounds.height + room))
        repeat(2) {
            flash.animateTo(1f, tween(200))
            flash.animateTo(0f, tween(420))
        }
    }
    Modifier
        .onSizeChanged { bounds = it }
        .bringIntoViewRequester(requester)
        .drawWithContent {
            drawContent()
            val f = flash.value
            if (f > 0f) {
                val outline = shape.createOutline(size, layoutDirection, this)
                drawOutline(outline, color.copy(alpha = 0.22f * f))
                drawOutline(outline, color.copy(alpha = f), style = Stroke(2.dp.toPx()))
            }
        }
}

/** A free-form block inside a segmented group. */
@Composable
fun Block(index: Int, count: Int, id: String? = null, alsoIds: List<String> = emptyList(), content: @Composable ColumnScope.() -> Unit) {
    val shape = segmentShape(index, count)
    val ids = listOfNotNull(id) + alsoIds
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = shape,
        modifier = Modifier.fillMaxWidth().then(if (ids.isNotEmpty()) Modifier.settingAnchor(ids, shape) else Modifier),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/** An on/off setting. When it can't be used, it stays in place, dimmed, with [reason] instead of its summary. */
@Composable
fun SwitchRow(
    index: Int,
    count: Int,
    id: String,
    title: String,
    summary: String?,
    icon: ImageVector?,
    checked: Boolean,
    enabled: Boolean = true,
    reason: String? = null,
    /** Other search entries that lead here (see [settingAnchor]). */
    alsoIds: List<String> = emptyList(),
    onChange: (Boolean) -> Unit,
) {
    GroupRow(
        index, count, title,
        modifier = Modifier.settingAnchor(listOf(id) + alsoIds, segmentShape(index, count)),
        subtitle = if (!enabled && reason != null) reason else summary,
        subtitleMaxLines = 5,
        icon = icon,
        role = Role.Switch,
        enabled = enabled,
        trailing = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        onClick = { onChange(!checked) },
    )
}

/** A slider setting: it follows the finger and saves once let go. */
@Composable
fun SliderRow(
    index: Int,
    count: Int,
    id: String,
    title: String,
    summary: String?,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    format: (Float) -> String,
    enabled: Boolean = true,
    reason: String? = null,
    onDone: (Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var local by remember(value) { mutableFloatStateOf(value) }
    Block(index, count, id) {
        val dim = if (enabled) Modifier else Modifier.alpha(0.45f)
        Row(dim) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(format(local), style = MaterialTheme.typography.labelLarge, color = cs.primary)
        }
        val line = if (!enabled && reason != null) reason else summary
        if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        Slider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onDone(local) },
            valueRange = range,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

/** A row that opens another settings page or panel; its title is that page's title. No chevron, on purpose. */
@Composable
fun LinkRow(index: Int, count: Int, id: String?, title: String, summary: String?, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    GroupRow(
        index, count, title,
        modifier = if (id != null) Modifier.settingAnchor(id, segmentShape(index, count)) else Modifier,
        subtitle = summary,
        subtitleMaxLines = 5,
        icon = icon,
        enabled = enabled,
        onClick = onClick,
    )
}

/** Each page's icon, used on the overview, in search results and on rows that open the page. */
val SettingsPage.icon: ImageVector
    get() = when (this) {
        SettingsPage.Appearance -> Icons.Rounded.Palette
        SettingsPage.Playback -> Icons.Rounded.PlayCircle
        SettingsPage.Lyrics -> Icons.Rounded.Lyrics
        SettingsPage.Library -> Icons.Rounded.LibraryMusic
        SettingsPage.YouTube -> Icons.Rounded.Public
        SettingsPage.Downloads -> app.bobbee.music.download.Plus.icon // Bobbee+
        SettingsPage.Gestures -> Icons.Rounded.TouchApp
        SettingsPage.Backup -> Icons.Rounded.SaveAlt
        SettingsPage.About -> Icons.Rounded.Info
        SettingsPage.Names -> Icons.Rounded.CallSplit
        SettingsPage.Folders -> Icons.Rounded.Folder
        SettingsPage.Effects -> Icons.Rounded.AutoAwesome
        SettingsPage.Player -> Icons.Rounded.Album
        SettingsPage.Sound -> Icons.Rounded.Tune
    }

/** A category's tile on the overview: its icon on its own expressive shape and tone, like Android's own Settings. */
@Composable
fun CategoryTile(page: SettingsPage, size: Int = 44) {
    val cs = MaterialTheme.colorScheme
    val (polygon, pair) = when (page) {
        SettingsPage.Appearance -> MaterialShapes.Cookie9Sided to (cs.primaryContainer to cs.onPrimaryContainer)
        SettingsPage.Player -> MaterialShapes.Gem to (cs.secondaryContainer to cs.onSecondaryContainer)
        SettingsPage.Playback -> MaterialShapes.Sunny to (cs.tertiaryContainer to cs.onTertiaryContainer)
        SettingsPage.Lyrics -> MaterialShapes.Clover4Leaf to (cs.secondaryContainer to cs.onSecondaryContainer)
        SettingsPage.Library -> MaterialShapes.Cookie12Sided to (cs.primaryContainer to cs.onPrimaryContainer)
        SettingsPage.Gestures -> MaterialShapes.Flower to (cs.tertiaryContainer to cs.onTertiaryContainer)
        SettingsPage.Backup -> MaterialShapes.SoftBurst to (cs.secondaryContainer to cs.onSecondaryContainer)
        SettingsPage.YouTube -> MaterialShapes.Puffy to (cs.primaryContainer to cs.onPrimaryContainer)
        SettingsPage.Downloads -> MaterialShapes.Arch to (cs.secondaryContainer to cs.onSecondaryContainer) // Bobbee+
        SettingsPage.Sound -> MaterialShapes.Pentagon to (cs.tertiaryContainer to cs.onTertiaryContainer)
        else -> MaterialShapes.Circle to (cs.surfaceContainerHighest to cs.onSurfaceVariant)
    }
    val shape = remember(polygon) { PolygonShape(polygon) }
    Box(Modifier.size(size.dp).clip(shape).background(pair.first), contentAlignment = Alignment.Center) {
        Icon(page.icon, contentDescription = null, tint = pair.second, modifier = Modifier.size((size * 0.5f).dp))
    }
}

/** What this phone can do right now, for settings that need it. */
@Composable
fun rememberAvailability(): Availability {
    val graph = LocalAppGraph.current
    val mark by graph.player.mark.collectAsStateWithLifecycle()
    val ready = mark.path != null
    return remember(ready) {
        Availability(
            sdk = Build.VERSION.SDK_INT,
            effects = graph.player.effectsAvailable,
            preciseEq = graph.player.preciseEqAvailable,
            playerReady = ready,
        )
    }
}

/**
 * Opens where [entry] lives: its page scrolled to it, the folders or names page, or the player's Sound panel.
 * Returns an opener for the current screen.
 */
@Composable
fun rememberSettingOpener(): (SettingEntry) -> Unit {
    val actions = LocalActions.current
    val panel = LocalPlayerPanel.current
    return remember(actions, panel) {
        { entry ->
            when (entry.page) {
                SettingsPage.Sound -> {
                    panel.openPage(PlayerPage.Sound, fromButton = false)
                    panel.expand()
                }
                SettingsPage.Folders, SettingsPage.Names -> actions.go(entry.page.route)
                else -> actions.go(entry.page.route + "?focus=" + entry.id)
            }
        }
    }
}

@Volatile private var version: String? = null

/** The installed version, from the package, so it can't drift from the build file. Asked once, then kept. */
fun appVersion(context: Context): String = version
    ?: (runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?").also { version = it }

/**
 * Builds what Settings needs the first time it opens, off the main thread and after the app's first frame, so the first
 * tap on Settings doesn't pay for it: the version, the registry and its "changed" answer, search's word lists, the page
 * icons and the expressive shapes. Only plain objects: nothing here needs a composition or a UI-thread object.
 */
fun warmUpSettings(context: Context, s: app.bobbee.music.data.Settings) {
    appVersion(context)
    SettingsRegistry.changedIds(s)
    SettingsRegistry.search("warm up")
    SettingsPage.entries.forEach { it.icon }
    listOf(
        MaterialShapes.Cookie9Sided, MaterialShapes.Sunny, MaterialShapes.Clover4Leaf, MaterialShapes.Cookie12Sided,
        MaterialShapes.Flower, MaterialShapes.SoftBurst, MaterialShapes.Pentagon, MaterialShapes.Circle, MaterialShapes.Gem,
    ).forEach { it.cubics }
    app.bobbee.music.data.ArtShape.entries.forEach { it.polygon().cubics }
}

/** The page for [page]'s route. */
@Composable
fun SettingsPageScreen(page: SettingsPage, focus: String?) {
    when (page) {
        SettingsPage.Appearance -> AppearanceSettings(focus)
        SettingsPage.Playback -> PlaybackSettings(focus)
        SettingsPage.Lyrics -> LyricsSettings(focus)
        SettingsPage.Library -> LibrarySettings(focus)
        SettingsPage.Gestures -> GesturesSettings(focus)
        SettingsPage.Backup -> BackupSettings(focus)
        SettingsPage.About -> AboutSettings(focus)
        SettingsPage.Names -> NamesSettings()
        SettingsPage.Effects -> EffectsSettings(focus)
        SettingsPage.Player -> PlayerSettings(focus)
        SettingsPage.YouTube -> YouTubeSettings(focus)
        SettingsPage.Downloads -> app.bobbee.music.download.DownloadSettingsPage(focus) // Bobbee+
        SettingsPage.Folders, SettingsPage.Sound -> {}
    }
}

/**
 * The look's preset: Performance, Balanced or Pretty, chosen in one tap. When the effects have been tuned by hand to
 * match none of them, none is selected and the line above says "Custom". Shown on Appearance and on its Effects page.
 */
@Composable
fun LookPresetChooser(index: Int, count: Int, id: String = "look") {
    val graph = LocalAppGraph.current
    val s by graph.settings.settings.collectAsStateWithLifecycle()
    val inUse = app.bobbee.music.ui.theme.LocalLook.current
    val chosen = s.look
    val mode = LookPresets.modeOf(chosen)
    Block(index, count, id) {
        Text("Look", style = MaterialTheme.typography.bodyLarge)
        Text(
            when (mode) {
                LookMode.Pretty -> "Pretty: every effect on"
                LookMode.Balanced -> "Balanced: springy motion, a lighter finish and no warp"
                LookMode.Performance -> "Performance: plain surfaces and quick, simple motion"
                LookMode.Custom -> "Custom · ${chosen.effectsOn} of ${Look.EFFECTS} effects on"
            },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        app.bobbee.music.ui.components.ConnectedChoice(
            listOf(LookMode.Performance, LookMode.Balanced, LookMode.Pretty), mode, { it.label },
            { m -> LookPresets.all[m]?.let { preset -> graph.settings.update { it.withLook(preset) } } },
            Modifier.fillMaxWidth(),
            fitLabels = true,
        )
        if (inUse != chosen) {
            Text(
                "Battery Saver, heat or Android's Remove animations is holding some effects back right now",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
