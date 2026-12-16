@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)

package app.bobbee.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import app.bobbee.music.ui.theme.accentGradient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HeartBroken
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bobbee.music.data.Track
import app.bobbee.music.data.formatDuration

/** Segmented list group shape: big outer corners on the ends, small inner corners between rows, scaled by the roundness setting. */
@Composable
fun segmentShape(index: Int, count: Int, outer: Dp = 24.dp, inner: Dp = 6.dp): Shape {
    val k = app.bobbee.music.ui.theme.LocalCornerScale.current
    val o = outer * k
    val i = inner * k
    return when {
        count <= 1 -> RoundedCornerShape(o)
        index == 0 -> RoundedCornerShape(o, o, i, i)
        index == count - 1 -> RoundedCornerShape(i, i, o, o)
        else -> RoundedCornerShape(i)
    }
}

/**
 * Song rows in a playlist sit on tiles the colour of its shuffle button, a little apart, so each stands on its own.
 * Pass [tileShape] as the row's shape, [tileColor] as its container and [TilePadding] around it.
 */
@Composable
fun tileShape(index: Int, count: Int): Shape = segmentShape(index, count, outer = 24.dp, inner = 8.dp)

/**
 * A song row's shape: [base], rounded off into a pill by [current] (0 to 1) for the song that's playing, then taken
 * towards [PRESSED_CORNER] by [pressed] while it's held. Like the play button, a press changes the shape either way:
 * a resting row rounds off, and the playing row's pill squares up a little. Shapes without corner sizes are left as
 * they are.
 */
internal class RowShape(private val base: Shape, current: Float, pressed: Float = 0f) : Shape {
    private val current = current.coerceIn(0f, 1f)
    private val pressed = pressed.coerceIn(0f, 1f)

    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline {
        if ((current == 0f && pressed == 0f) || base !is androidx.compose.foundation.shape.CornerBasedShape) {
            return base.createOutline(size, layoutDirection, density)
        }
        val pill = size.minDimension / 2f
        val held = with(density) { PRESSED_CORNER.toPx() }.coerceAtMost(pill)
        fun c(corner: androidx.compose.foundation.shape.CornerSize): Float {
            val resting = corner.toPx(size, density).let { it + (pill - it) * current }
            return resting + (held - resting) * pressed
        }
        return RoundedCornerShape(c(base.topStart), c(base.topEnd), c(base.bottomEnd), c(base.bottomStart))
            .createOutline(size, layoutDirection, density)
    }

    // Equal shapes let a row that isn't changing skip recomposing what's drawn with them.
    override fun equals(other: Any?) = other is RowShape && other.base == base && other.current == current && other.pressed == pressed
    override fun hashCode() = (base.hashCode() * 31 + current.hashCode()) * 31 + pressed.hashCode()
}

private val PRESSED_CORNER = 28.dp

@Composable
fun tileColor(): Color = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors().containerColor

val TilePadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 1.5.dp)

/** A row inside a segmented group. */
@Composable
fun GroupRow(
    index: Int,
    count: Int,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    role: Role? = Role.Button,
    /** False shows the row dimmed and not tappable; put the reason in [subtitle], which stays readable. */
    enabled: Boolean = true,
    /** Settings rows let their summary wrap rather than cut it off at large text sizes. */
    subtitleMaxLines: Int = 2,
    /** The title's colour, for rows that need to stand out, such as a destructive action. */
    titleColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        color = container,
        shape = segmentShape(index, count),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .then(if (onClick != null && enabled) Modifier.combinedClickable(role = role, onClick = onClick) else Modifier)
                .then(if (!enabled) Modifier.semantics { disabled() } else Modifier)
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val dim = if (enabled) Modifier else Modifier.alpha(0.45f)
            Box(dim) {
                when {
                    leading != null -> leading()
                    icon != null -> IconTile(icon)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = dim)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) Box(dim) { trailing() }
        }
    }
}

@Composable
fun IconTile(icon: ImageVector, container: Color = MaterialTheme.colorScheme.secondaryContainer, content: Color = MaterialTheme.colorScheme.onSecondaryContainer) {
    Box(
        Modifier
            .size(40.dp)
            .clip(app.bobbee.music.ui.theme.corners(14.dp))
            .background(container),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
    }
}

/** Column of segmented rows with the 2dp gaps between them. */
@Composable
fun SegmentedColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
        action?.invoke()
    }
}

/** Small tonal label such as "Inserted", "FLAC" or "48 plays". */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, emphasis: Boolean = false) {
    val bg = if (emphasis) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (emphasis) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .heightIn(min = 24.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint = fg)
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

/**
 * A song's format as a tag. Lossless files get the accent and a wave icon: "Hi-Res · 24-bit/96 kHz" past 16-bit or
 * 48 kHz, otherwise "Lossless · FLAC". The rest show the plain format and bitrate ("MP3 · 320 kbps").
 */
@Composable
fun QualityTag(track: app.bobbee.music.data.Track, modifier: Modifier = Modifier) {
    if (!track.isLossless) {
        Tag(track.formatLabel, modifier, emphasis = true)
        return
    }
    val pop = app.bobbee.music.ui.theme.LocalPop.current
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(pop.container)
            .heightIn(min = 24.dp)
            .padding(start = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(androidx.compose.material.icons.Icons.Rounded.GraphicEq, null, Modifier.size(15.dp), tint = pop.content)
        val ext = track.fileName.substringAfterLast('.', "").uppercase()
        val label = if (track.isHiRes) {
            val khz = track.sampleRate / 1000f
            val rate = if (khz == khz.toInt().toFloat()) "${khz.toInt()}" else "%.1f".format(khz)
            "Hi-Res · " + listOfNotNull(track.bitDepth.takeIf { it > 0 }?.let { "$it-bit" }, "$rate kHz".takeIf { track.sampleRate > 0 }).joinToString("/")
        } else "Lossless · $ext"
        Text(label, style = MaterialTheme.typography.labelMedium, color = pop.content, maxLines = 1)
    }
}

/**
 * Which song is current and whether it's playing, for rows to mark themselves. It's the collected state itself, so
 * each row can derive "am I current?" and only the rows whose answer changes recompose on a skip.
 */
val LocalNowPlaying = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<app.bobbee.music.playback.NowPlayingMark>> {
    androidx.compose.runtime.mutableStateOf(app.bobbee.music.playback.NowPlayingMark())
}

/** Whether [path] is the current song, recomposing the caller only when that answer changes. */
@Composable
fun rememberIsCurrent(path: String): androidx.compose.runtime.State<Boolean> {
    val mark = LocalNowPlaying.current
    return remember(path, mark) { androidx.compose.runtime.derivedStateOf { mark.value.path == path } }
}

/** A track in a list: artwork, title, artist and details, with the "more" button for the track sheet. */
@Composable
fun TrackRow(
    track: Track,
    modifier: Modifier = Modifier,
    plays: Int = 0,
    /** Null works it out from [LocalNowPlaying]; the queue passes its own (it marks by queue entry, not by song). */
    isCurrent: Boolean? = null,
    playing: Boolean? = null,
    leadingNumber: String? = null,
    subtitle: String? = null,
    shape: Shape = app.bobbee.music.ui.theme.corners(20.dp),
    container: Color = Color.Transparent,
    onMore: (() -> Unit)? = null,
    showMoreButton: Boolean = true,
    swipe: Boolean = true,
    onSwipeRemove: (() -> Unit)? = null,
    /** With [onSwipeRemove]: both ways remove whatever the settings say (the queue); otherwise "In playlists" decides. */
    removesBothWays: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    /** Long-press picks the track (see [TrackSelection]); off where long-press means something else, like the queue. */
    selectable: Boolean = true,
    /**
     * Holding the row picks it up to move it: a reorderable list's long-press handle. The long press is then the
     * handle's (not selection's, nor the menu's), and a sideways swipe or a scroll that starts before it still wins.
     */
    pickUp: Modifier? = null,
    /** Accessibility actions for the row besides its swipes, like Move up and Move down where it can be held to move. */
    moreActions: List<androidx.compose.ui.semantics.CustomAccessibilityAction> = emptyList(),
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val derivedCurrent by rememberIsCurrent(track.path)
    val isCurrent = isCurrent ?: derivedCurrent
    // Only the current row reads whether it's playing, so the others don't recompose when that changes.
    val playing = playing ?: (isCurrent && LocalNowPlaying.current.value.isPlaying)
    val selection = LocalSelection.current
    val picking = selectable && selection.active
    val picked = selectable && track.path in selection.paths
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // Picked rows tint; on a coloured tile, a step stronger than the tile so they still stand out.
    val bg = when {
        picked -> if (container == Color.Transparent) cs.secondaryContainer else androidx.compose.ui.graphics.lerp(container, cs.secondary, 0.32f)
        else -> container
    }
    // The playing song is filled like the play button. Only that row reads the colour, so the rest don't recompose
    // when it changes with the song.
    val accent = isCurrent && !picked
    val pop = if (accent) app.bobbee.music.ui.theme.LocalPop.current else null
    val fg = pop?.content ?: cs.onSurface
    val sub = pop?.content?.copy(alpha = 0.8f) ?: cs.onSurfaceVariant
    val mark = pop?.content ?: cs.primary
    // Pressing a row answers like the play button: it vibrates, squeezes a little, and its corners round off,
    // springing back when you let go. Read in the draw phase, so a press doesn't recompose the row.
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val squeeze = animateFloatAsState(if (pressed) 0.97f else 1f, spring(dampingRatio = 0.45f, stiffness = 600f), label = "rowSqueeze")
    val round = animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 520f), label = "rowRound")
    VibrateOnPress(press, androidx.compose.ui.hapticfeedback.HapticFeedbackType.VirtualKey)
    // The playing song's row rounds off into a pill as it takes the accent, the way the play button changes shape
    // with playback, and squares back up when another song takes over. Only the rows changing over animate.
    val rounding by animateFloatAsState(if (accent) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 520f), label = "rowCurrent")
    val rowShape = RowShape(shape, rounding)
    val graph = app.bobbee.music.ui.theme.LocalAppGraph.current
    val actions = app.bobbee.music.ui.LocalActions.current
    val settings = graph.settings.settings.collectAsState().value
    // "Add to a playlist…" from a swipe opens the picker here.
    var addingTo by remember { mutableStateOf(false) }
    // How rows look, from Settings › Appearance › Song lists.
    val compact = settings.trackRowSize == app.bobbee.music.data.TrackRowSize.Compact
    // Rows are a quarter bigger than they were (Comfortable was 64 dp tall with 48 dp art, Compact 52 and 40).
    val art = if (compact) 50.dp else 60.dp
    val liked = settings.trackRowHeart && graph.history.meta.collectAsState().value[track.path]?.liked == true
    val extra = when (settings.trackRowExtra) {
        app.bobbee.music.data.TrackExtraLine.None -> null
        app.bobbee.music.data.TrackExtraLine.Album -> track.album.takeIf { it.isNotBlank() }
        app.bobbee.music.data.TrackExtraLine.Format -> track.formatLabel
        app.bobbee.music.data.TrackExtraLine.Folder -> track.folder.substringAfterLast('/').takeIf { it.isNotBlank() }
    }
    // Whether the song is liked, for a Like swipe's icon; read only when a swipe is set to Like.
    val likeSwipe = settings.swipeRight == app.bobbee.music.data.SwipeChoice.Like || settings.swipeLeft == app.bobbee.music.data.SwipeChoice.Like
    val likedNow = likeSwipe && graph.history.meta.collectAsState().value[track.path]?.liked == true
    /** What a swipe set to [choice] does to this song (Settings › Gestures), with its icon and colour. */
    fun swipeFor(choice: app.bobbee.music.data.SwipeChoice): SwipeAction? = when (choice) {
        app.bobbee.music.data.SwipeChoice.PlayNext -> SwipeAction(Icons.Rounded.QueuePlayNext, "Play next", cs.primaryContainer, cs.onPrimaryContainer) {
            val ids = graph.player.playNext(listOf(track))
            actions.snack("“${track.title}” plays next", if (ids.isNotEmpty()) "Undo" else null) { graph.player.removeUids(ids) }
        }
        app.bobbee.music.data.SwipeChoice.AddToQueue -> SwipeAction(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to queue", cs.tertiaryContainer, cs.onTertiaryContainer) {
            val ids = graph.player.playLast(listOf(track))
            actions.snack("Added to the queue", if (ids.isNotEmpty()) "Undo" else null) { graph.player.removeUids(ids) }
        }
        app.bobbee.music.data.SwipeChoice.AddToPlaylist -> SwipeAction(Icons.Rounded.LibraryAdd, "Add to a playlist", cs.secondaryContainer, cs.onSecondaryContainer) {
            addingTo = true
        }
        app.bobbee.music.data.SwipeChoice.Like -> {
            SwipeAction(if (likedNow) Icons.Rounded.HeartBroken else Icons.Rounded.Favorite, if (likedNow) "Remove from favourites" else "Favourite", cs.primary, cs.onPrimary) {
                val before = graph.history.meta.value[track.path]?.liked == true
                graph.history.setLiked(track.path, !before)
                actions.snack(if (before) "Removed “${track.title}” from favourites" else "Added “${track.title}” to favourites", "Undo") { graph.history.setLiked(track.path, before) }
            }
        }
        app.bobbee.music.data.SwipeChoice.Nothing -> null
    }
    val remove = onSwipeRemove?.let {
        SwipeAction(Icons.Rounded.RemoveCircleOutline, "Remove", cs.errorContainer, cs.onErrorContainer, dismiss = true, onSwipe = it)
    }
    // Swiping right reveals the start action, left the end one.
    val (startAction, endAction) = when {
        !swipe || picking -> null to null
        // Removing (from the queue, or a playlist) is how those lists are tidied, so it isn't turned off with the rest.
        remove != null && (removesBothWays || settings.playlistSwipe == app.bobbee.music.data.PlaylistSwipe.BothRemove) -> remove to remove
        remove != null -> swipeFor(settings.swipeRight) to remove
        else -> swipeFor(settings.swipeRight) to swipeFor(settings.swipeLeft)
    }
    if (addingTo) {
        val online = app.bobbee.music.online.OnlineCatalog[track.path].takeIf { app.bobbee.music.online.Online.isOnline(track.path) }
        when {
            online != null -> app.bobbee.music.ui.screens.AddToYouTubePlaylistDialog(online) { addingTo = false }
            app.bobbee.music.online.Online.isOnline(track.path) -> addingTo = false
            else -> app.bobbee.music.ui.screens.AddToPlaylistDialog(listOf(track.path)) { addingTo = false }
        }
    }
    SwipeActions(startAction, endAction, rowShape, modifier.fillMaxWidth()) {
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = squeeze.value
                scaleX = s
                scaleY = s
                this.shape = RowShape(shape, rounding, round.value)
                clip = true
            }
            // The layer above clips the fill to the row's shape as it changes.
            .then(if (pop != null) Modifier.accentGradient(pop.container, androidx.compose.ui.graphics.RectangleShape) else Modifier.background(bg))
            // Inside the swipe, so once a hold has picked the row up, the drag is the row's and can't turn into a swipe.
            .then(pickUp ?: Modifier)
            .combinedClickable(
                interactionSource = press,
                indication = androidx.compose.material3.ripple(color = fg),
                onClick = { if (picking) selection.toggle(track.path) else onClick() },
                onLongClick = when {
                    pickUp != null -> null
                    selectable -> {
                        {
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            selection.toggle(track.path)
                        }
                    }
                    else -> onMore
                },
                onLongClickLabel = when {
                    pickUp != null -> null
                    selectable -> "Pick this track"
                    else -> "Track actions"
                },
            )
            .then(if (moreActions.isNotEmpty()) Modifier.semantics { customActions = moreActions } else Modifier)
            // A quarter taller than before: Comfortable was 64 dp (68 with the extra line), Compact 52 (62).
            .heightIn(min = if (compact) (if (extra != null) 78.dp else 65.dp) else (if (extra != null) 85.dp else 80.dp))
            .padding(start = 14.dp, end = 4.dp, top = if (compact) 4.dp else 8.dp, bottom = if (compact) 4.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        if (leadingNumber != null) {
            Box(Modifier.width(34.dp), contentAlignment = Alignment.Center) {
                if (isCurrent) EqBars(mark, playing = playing) else Text(leadingNumber, style = MaterialTheme.typography.titleSmall, color = sub)
            }
        } else if (settings.trackRowArtwork) {
            Box {
                // In the playing row's pill the artwork turns round too, like the mini player's.
                val artShape = RowShape(app.bobbee.music.ui.theme.corners(15.dp), rounding)
                Artwork(track, Modifier.size(art), artShape)
                if (picked) {
                    Box(Modifier.size(art).clip(artShape).background(cs.primary.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Check, contentDescription = "Picked", tint = cs.onPrimary)
                    }
                } else if (isCurrent) {
                    Box(Modifier.size(art).clip(artShape).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                        EqBars(Color.White, playing = playing)
                    }
                }
            }
        } else if (picked || isCurrent) {
            // Without artwork, the playing and picked marks still need a place.
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                if (picked) Icon(Icons.Rounded.Check, contentDescription = "Picked", tint = cs.primary) else EqBars(mark, playing = playing)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.titleMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle ?: buildString {
                    append(track.artist)
                    append(" · ")
                    append(formatDuration(track.durationMs))
                    if (plays > 0) append(" · $plays ${if (plays == 1) "play" else "plays"}")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (extra != null) Text(extra, style = MaterialTheme.typography.bodySmall, color = sub.copy(alpha = sub.alpha * 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (liked) Icon(Icons.Rounded.Favorite, contentDescription = "Favourite", tint = mark, modifier = Modifier.size(20.dp))
        app.bobbee.music.download.Plus.DownloadedMark(track.path, mark) // Bobbee+
        trailing?.invoke()
        if (onMore != null && showMoreButton) {
            IconButton(onClick = onMore) { Icon(Icons.Rounded.MoreVert, contentDescription = "More for ${track.title}", tint = sub) }
        }
    }
    }
}

/** Screen header with a back button, title and optional actions. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

@Composable
fun BigTitle(text: String, modifier: Modifier = Modifier) = TitleText(text, modifier.padding(horizontal = 20.dp))

/** A page's title. On a narrow screen or with a big font it gets smaller rather than breaking in the middle of a word. */
@Composable
fun TitleText(text: String, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.displaySmall
    Text(
        text,
        style = style,
        // With no more lines than words, a word that doesn't fit its line is one line too many.
        maxLines = text.split(' ').size,
        autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize, stepSize = 1.sp),
        modifier = modifier.semantics { heading() },
    )
}

/**
 * A page's title with [buttons] at the end of its line. Where there isn't room for both, the title gets a little smaller
 * ([BESIDE] of its size at most), or else the buttons go on a line of their own below it.
 */
@Composable
fun BigTitleRow(text: String, modifier: Modifier = Modifier, buttons: @Composable RowScope.() -> Unit) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.displaySmall
    val full = remember(measurer, text, style) { measurer.measure(text, style, softWrap = false, maxLines = 1).size.width }
    Layout(
        content = {
            BigTitle(text)
            Row(Modifier.padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically, content = buttons)
        },
        modifier = modifier.fillMaxWidth(),
    ) { (title, row), limits ->
        val all = limits.maxWidth
        val b = row.measure(limits.copy(minWidth = 0, minHeight = 0))
        val room = all - b.width
        if (full * BESIDE + 40.dp.toPx() <= room) {
            val t = title.measure(androidx.compose.ui.unit.Constraints(maxWidth = room))
            val height = maxOf(t.height, b.height)
            layout(all, height) {
                t.placeRelative(0, (height - t.height) / 2)
                b.placeRelative(all - b.width, (height - b.height) / 2)
            }
        } else {
            val t = title.measure(androidx.compose.ui.unit.Constraints(maxWidth = all))
            layout(all, t.height + b.height) {
                t.placeRelative(0, 0)
                b.placeRelative(minOf(20.dp.roundToPx(), all - b.width), t.height)
            }
        }
    }
}

private const val BESIDE = 0.8f

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(96.dp)
                .clip(PolygonShape(androidx.compose.material3.MaterialShapes.Cookie9Sided))
                .background(MaterialTheme.colorScheme.tertiaryContainer),
        )
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight(700))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        action?.invoke()
    }
}

/** A vibe shown as "#happy". Tapping opens it; [onRemove] adds a small remove button. */
@Composable
fun VibeChip(vibe: String, modifier: Modifier = Modifier, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        modifier
            .pressScale(src)
            .clip(app.bobbee.music.ui.theme.corners(12.dp))
            .background(cs.tertiaryContainer)
            .combinedClickable(interactionSource = src, indication = androidx.compose.material3.ripple(), onClickLabel = "Open #$vibe", onClick = onClick)
            .heightIn(min = 32.dp)
            .padding(start = 10.dp, end = if (onRemove != null) 2.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("#$vibe", style = MaterialTheme.typography.labelLarge, color = cs.onTertiaryContainer, maxLines = 1)
        if (onRemove != null) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .combinedClickable(onClickLabel = "Remove #$vibe", onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Close, contentDescription = "Remove #$vibe", tint = cs.onTertiaryContainer, modifier = Modifier.size(16.dp)) }
        }
    }
}

/**
 * On wide windows (tablets, a phone on its side), keeps a page's content to a comfortable reading width, centred, so
 * tiles and cards don't stretch across the whole screen. Phones held upright are untouched.
 */
fun Modifier.readableWidth(max: androidx.compose.ui.unit.Dp = 720.dp): Modifier =
    this.then(Modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max))
