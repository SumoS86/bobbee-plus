package app.bobbee.music.ui.screens.settings

import app.bobbee.music.data.PlaylistSwipe
import app.bobbee.music.data.SettingsPage
import app.bobbee.music.data.SwipeChoice
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.SwipeLeft
import androidx.compose.material.icons.rounded.SwipeRight
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.components.BobbeeHaptics
import app.bobbee.music.ui.components.segmentShape
import app.bobbee.music.ui.theme.LocalAppGraph

/** A vibration strength (0 to 100) in words. */
fun vibrationLabel(strength: Float): String = when {
    strength < 1f -> "Off"
    strength < 35f -> "Light"
    strength < 70f -> "Medium"
    else -> "Strong"
}

/** Each swipe choice's icon, as the swipe shows it. */
val SwipeChoice.icon: ImageVector
    get() = when (this) {
        SwipeChoice.PlayNext -> Icons.Rounded.QueuePlayNext
        SwipeChoice.AddToQueue -> Icons.AutoMirrored.Rounded.PlaylistAdd
        SwipeChoice.AddToPlaylist -> Icons.Rounded.LibraryAdd
        SwipeChoice.Like -> Icons.Rounded.Favorite
        SwipeChoice.Nothing -> Icons.Rounded.Block
    }

/** The two swipes in a few words, for the overview: "Swipes: play next, add to queue". */
fun swipesSummary(right: SwipeChoice, left: SwipeChoice): String {
    fun words(c: SwipeChoice) = when (c) {
        SwipeChoice.PlayNext -> "play next"
        SwipeChoice.AddToQueue -> "add to queue"
        SwipeChoice.AddToPlaylist -> "add to a playlist"
        SwipeChoice.Like -> "favourite"
        SwipeChoice.Nothing -> "nothing"
    }
    return if (right == SwipeChoice.Nothing && left == SwipeChoice.Nothing) "Swipes off" else "Swipes: ${words(right)}, ${words(left)}"
}

@Composable
fun GesturesSettings(focus: String?) {
    val graph = LocalAppGraph.current
    val s by graph.settings.settings.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

    SettingsScaffold(SettingsPage.Gestures.title, focus) {
        SettingsGroup("Touch", first = true)
        SliderRow(
            0, 1, "vibration", "Vibration", "How strongly buttons and gestures vibrate when you press them",
            s.hapticStrength.toFloat(), with(app.bobbee.music.data.SettingRanges) { app.bobbee.music.data.SettingRanges.haptic.floats }, 0, ::vibrationLabel,
        ) { v ->
            graph.settings.update { it.copy(hapticStrength = v.toInt()) }
            (haptic as? BobbeeHaptics)?.preview(v / 100f)
        }

        SettingsGroup("Swiping songs")
        ChoiceRow(0, 3, "swipe-right", "Swipe right", Icons.Rounded.SwipeRight, SwipeChoice.entries, s.swipeRight, { it.label }, { it.icon }) { c ->
            graph.settings.update { it.copy(swipeRight = c) }
        }
        ChoiceRow(1, 3, "swipe-left", "Swipe left", Icons.Rounded.SwipeLeft, SwipeChoice.entries, s.swipeLeft, { it.label }, { it.icon }) { c ->
            graph.settings.update { it.copy(swipeLeft = c) }
        }
        ChoiceRow(
            2, 3, "playlist-swipe", "In playlists", Icons.Rounded.PlaylistRemove, PlaylistSwipe.entries, s.playlistSwipe, { it.label },
            { if (it == PlaylistSwipe.BothRemove) Icons.Rounded.RemoveCircleOutline else Icons.Rounded.SwipeRight },
        ) { c -> graph.settings.update { it.copy(playlistSwipe = c) } }
        SettingsFooter(
            "In song lists everywhere: the library, albums, artists, folders, search, History, Home and the YouTube page. " +
                "In a playlist (or a vibe's songs), swiping takes the song out, both ways or only left. The queue always takes " +
                "a song out whichever way it's swiped. Each swipe has an Undo.",
        )

        SettingsGroup("How gestures work")
        Guide(0, "guide-mini", "Mini player", "Swipe sideways to skip, drag up to open the player, down to close it", Icons.Rounded.Swipe)
        Guide(1, "guide-player", "Player", "Swipe the artwork to skip, double-tap it to add to favourites, drag down to shrink it, up for the queue", Icons.Rounded.TouchApp)
        Guide(2, "guide-queue", "Queue", "Drag the handle to reorder, swipe a song away either way to remove it", Icons.Rounded.DragHandle)
    }
}

/** A setting with a few choices: its row shows the current one, and a tap lists them all. */
@Composable
private fun <T> ChoiceRow(
    index: Int,
    count: Int,
    id: String,
    title: String,
    icon: ImageVector,
    options: List<T>,
    value: T,
    label: (T) -> String,
    optionIcon: (T) -> ImageVector,
    onChange: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        GroupRow(
            index, count, title,
            modifier = Modifier.settingAnchor(id, segmentShape(index, count)),
            subtitle = label(value),
            icon = icon,
            trailing = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
        ) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(
                    text = { Text(label(o)) },
                    leadingIcon = { Icon(optionIcon(o), null) },
                    trailingIcon = if (o == value) ({ Icon(Icons.Rounded.Check, contentDescription = "Chosen") }) else null,
                    onClick = { open = false; onChange(o) },
                )
            }
        }
    }
}

/** A line of help, not a setting: no tap, no value. */
@Composable
private fun Guide(index: Int, id: String, title: String, text: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    GroupRow(index, 3, title, Modifier.settingAnchor(id, segmentShape(index, 3)), subtitle = text, icon = icon, role = null, subtitleMaxLines = 5)
}
