@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.bobbee.music.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.LowPriority
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkRemove
import kotlinx.coroutines.launch
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.PersonOff
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SubdirectoryArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.Track
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.components.Artwork
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.components.PolygonShape
import app.bobbee.music.ui.components.SegmentedColumn
import app.bobbee.music.ui.components.pressScale
import app.bobbee.music.ui.theme.LocalAppGraph
import java.text.DateFormat

/**
 * Everything you can do with one track: stats, rating, queue actions and where it lives. [fromPlayer] is set when it's
 * the full player's ⋮, which adds the player's layout switch (see [FullBleedSwitch]).
 */
@Composable
fun TrackSheet(track: Track, fromPlayer: Boolean = false, onDismiss: () -> Unit) {
    val layoutSwitch = showsLayoutSwitch(fromPlayer)
    // Songs from the YouTube page aren't files in the library: they get their own, shorter sheet.
    if (app.bobbee.music.online.Online.isOnline(track.path) || track.isExternal) {
        OnlineSheet(track, layoutSwitch, onDismiss)
        return
    }
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val hub = graph.player
    val context = LocalContext.current
    val stats by graph.history.stats.collectAsStateWithLifecycle()
    val meta by graph.history.meta.collectAsStateWithLifecycle()
    val s = stats[track.path]
    val m = meta[track.path]
    var addTo by remember { mutableStateOf(false) }
    var addVibe by remember { mutableStateOf(false) }
    val vibes = graph.history.vibesByPath.collectAsStateWithLifecycle().value[track.path].orEmpty()
    val cs = MaterialTheme.colorScheme
    val df = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }

    fun queued(message: String, ids: List<Int>) {
        onDismiss()
        actions.snack(message, if (ids.isNotEmpty()) "Undo" else null) { hub.removeUids(ids) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = cs.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Artwork(track, Modifier.size(64.dp), PolygonShape(MaterialShapes.Cookie9Sided))
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${track.artist} · ${track.album}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.formatLabel, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
                val liked = m?.liked == true
                IconToggleButton(checked = liked, onCheckedChange = { graph.history.setLiked(track.path, it) }) {
                    Icon(if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, contentDescription = if (liked) "Remove from favourites" else "Favourite", tint = if (liked) cs.tertiary else cs.onSurfaceVariant)
                }
            }

            Surface(color = cs.surfaceContainerHigh, shape = app.bobbee.music.ui.theme.corners(24.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Stat("${s?.count ?: 0}", if ((s?.count ?: 0) == 1) "listen" else "listens")
                    Stat(s?.first?.let { df.format(it) } ?: "—", "first")
                    Stat(s?.last?.let { df.format(it) } ?: "—", "last")
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                val rating = m?.rating ?: 0
                for (i in 1..5) {
                    IconToggleButton(
                        checked = rating >= i,
                        onCheckedChange = { graph.history.setRating(track.path, if (rating == i) 0 else i) },
                        modifier = Modifier.semantics { contentDescription = "Rate $i out of 5"; role = Role.RadioButton; selected = rating == i },
                    ) {
                        Icon(if (rating >= i) Icons.Rounded.Star else Icons.Rounded.StarBorder, null, tint = if (rating >= i) cs.primary else cs.outline, modifier = Modifier.size(30.dp))
                    }
                }
            }

            // Vibes. Centred on each line: the add button keeps a 48 dp touch target round its 32 dp chip, so lined up by
            // their tops it sat 8 dp lower than the vibes beside it.
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                vibes.forEach { v ->
                    app.bobbee.music.ui.components.VibeChip(v, onRemove = { graph.history.removeVibe(track.path, v) }) { onDismiss(); actions.vibe(v) }
                }
                Surface(
                    onClick = { addVibe = true },
                    shape = app.bobbee.music.ui.theme.corners(12.dp),
                    color = cs.surfaceContainerHighest,
                    modifier = Modifier.heightIn(min = 32.dp),
                ) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Tag, null, Modifier.size(16.dp))
                        Text(if (vibes.isEmpty()) "Add a vibe" else "Vibe", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionTile(Icons.Rounded.QueuePlayNext, "Play next", Modifier.weight(1f)) { queued("Plays next", hub.playNext(listOf(track))) }
                    ActionTile(Icons.Rounded.SubdirectoryArrowRight, "After inserted", Modifier.weight(1f)) { queued("Plays after inserted tracks", hub.playAfterInserted(listOf(track))) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionTile(Icons.Rounded.LowPriority, "Play last", Modifier.weight(1f)) { queued("Added to the end of the queue", hub.playLast(listOf(track))) }
                    ActionTile(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist", Modifier.weight(1f)) { addTo = true }
                }
            }

            if (layoutSwitch) FullBleedSwitch()

            // "Unknown artist" isn't one artist, so there's no hiding it.
            val artist = track.artists.firstOrNull() ?: track.artist
            val canHideArtist = artist.isNotBlank() && artist != "Unknown artist"
            val rows = if (canHideArtist) 8 else 7
            SegmentedColumn {
                GroupRow(0, rows, "Go to album", subtitle = track.album, icon = Icons.Rounded.Album, container = cs.surfaceContainerHigh) { onDismiss(); actions.album(track.albumId) }
                GroupRow(1, rows, "Go to artist", subtitle = track.artist, icon = Icons.Rounded.Person, container = cs.surfaceContainerHigh) { onDismiss(); actions.artist(track.artist) }
                GroupRow(2, rows, "Go to folder", subtitle = track.folder.substringAfterLast('/'), icon = Icons.Rounded.Folder, container = cs.surfaceContainerHigh) { onDismiss(); actions.folder(track.folder) }
                GroupRow(3, rows, "Edit tags", subtitle = "Title, artist, album, lyrics", icon = Icons.Rounded.Edit, container = cs.surfaceContainerHigh) { onDismiss(); actions.tags(track.path) }
                GroupRow(4, rows, "Share file", subtitle = track.fileName, icon = Icons.Rounded.Share, container = cs.surfaceContainerHigh) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = track.mimeType
                        putExtra(Intent.EXTRA_STREAM, track.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "Share ${track.title}"))
                }
                // Hidden songs and artists still play when picked, but stay out of shuffle, mixes and suggestions.
                val hidden by graph.hidden.hidden.collectAsStateWithLifecycle()
                val songHidden = track.path in hidden.songs
                GroupRow(
                    5, rows, if (songHidden) "Show in shuffle and mixes" else "Hide from shuffle and mixes",
                    subtitle = if (songHidden) "This song is hidden" else "It still plays when you pick it",
                    icon = if (songHidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, container = cs.surfaceContainerHigh,
                ) {
                    onDismiss()
                    if (songHidden) graph.hidden.showSong(track.path) else {
                        graph.hidden.hideSong(track.path)
                        actions.snack("Hidden from shuffle and mixes", "Undo") { graph.hidden.showSong(track.path) }
                    }
                }
                val artistHidden = artist.lowercase() in hidden.artists
                if (canHideArtist) GroupRow(
                    6, rows, if (artistHidden) "Show $artist in shuffle and mixes" else "Hide $artist from shuffle and mixes",
                    subtitle = if (artistHidden) "This artist is hidden" else "Their songs still play when you pick them",
                    icon = Icons.Rounded.PersonOff, container = cs.surfaceContainerHigh,
                ) {
                    onDismiss()
                    if (artistHidden) graph.hidden.showArtist(artist) else {
                        graph.hidden.hideArtist(artist)
                        actions.snack("$artist hidden from shuffle and mixes", "Undo") { graph.hidden.showArtist(artist) }
                    }
                }
                // Last, and in the error colours, so it's never tapped by mistake for something else.
                GroupRow(
                    rows - 1, rows, "Delete from phone", subtitle = "Deletes the file for good, after asking",
                    leading = { app.bobbee.music.ui.components.IconTile(Icons.Rounded.DeleteForever, container = cs.errorContainer, content = cs.onErrorContainer) },
                    container = cs.surfaceContainerHigh, titleColor = cs.error,
                ) {
                    onDismiss()
                    graph.deletion.ask(listOf(track))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    if (addTo) AddToPlaylistDialog(listOf(track.path)) { addTo = false; onDismiss() }
    if (addVibe) VibeDialog(listOf(track.path)) { addVibe = false }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The sheet for a song from the YouTube page, or a file opened from another app: queue it, and for the YouTube page,
 * add it to one of the page's playlists, or keep it in its Saved list (or take it out, with Undo). Neither is in the
 * library, so its other actions don't apply.
 */
@Composable
private fun OnlineSheet(track: Track, layoutSwitch: Boolean, onDismiss: () -> Unit) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val hub = graph.player
    val cs = MaterialTheme.colorScheme
    // The app's own scope, not the sheet's: the sheet closes as soon as an action is chosen, which would cancel the save.
    val scope = graph.scope
    val saved by graph.online.saved.collectAsStateWithLifecycle()
    val isSaved = saved.any { app.bobbee.music.online.Online.pathFor(it.videoId) == track.path }
    val item = app.bobbee.music.online.OnlineCatalog[track.path]
    var addTo by remember { mutableStateOf(false) }

    fun queued(message: String, ids: List<Int>) {
        onDismiss()
        actions.snack(message, if (ids.isNotEmpty()) "Undo" else null) { hub.removeUids(ids) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = cs.surfaceContainerLow) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Artwork(track, Modifier.size(64.dp), PolygonShape(MaterialShapes.Cookie9Sided))
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (track.isExternal) "Opened from another app" else "From YouTube") + if (track.durationMs > 0) " · " + app.bobbee.music.data.formatDuration(track.durationMs) else "",
                        style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionTile(Icons.Rounded.QueuePlayNext, "Play next", Modifier.weight(1f)) { queued("Plays next", hub.playNext(listOf(track))) }
                    ActionTile(Icons.Rounded.LowPriority, "Play last", Modifier.weight(1f)) { queued("Added to the end of the queue", hub.playLast(listOf(track))) }
                }
                // The YouTube page's own playlists, kept on this phone.
                if (item != null) ActionTile(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist", Modifier.fillMaxWidth()) { addTo = true }
                if (item != null) app.bobbee.music.download.SheetTiles(item, onDismiss) // Bobbee+
            }
            if (layoutSwitch) FullBleedSwitch()
            if (item != null) {
                SegmentedColumn {
                    GroupRow(
                        0, 1, if (isSaved) "Remove from Saved" else "Save",
                        subtitle = if (isSaved) "It's in the YouTube page's Saved list" else "Keep it in the YouTube page's Saved list",
                        icon = if (isSaved) Icons.Rounded.BookmarkRemove else Icons.Rounded.BookmarkAdd,
                        container = cs.surfaceContainerHigh,
                    ) {
                        onDismiss()
                        if (isSaved) {
                            scope.launch { graph.online.unsave(track.path) }
                            actions.snack("Removed from Saved", "Undo", long = true) { scope.launch { graph.online.save(item) } }
                        } else {
                            scope.launch { graph.online.save(item) }
                            actions.snack("Saved on the YouTube page")
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (addTo && item != null) AddToYouTubePlaylistDialog(item) { addTo = false; onDismiss() }
}

/**
 * Whether the sheet shows the player's layout switch: only from the full player's ⋮, and not while the player is
 * sideways, which is always Immersive.
 */
@Composable
private fun showsLayoutSwitch(fromPlayer: Boolean): Boolean {
    if (!fromPlayer) return false
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val density = androidx.compose.ui.platform.LocalDensity.current
    return with(density) { !playerSideways(window.width.toDp(), window.height.toDp()) }
}

/**
 * Full-bleed on or off for the player behind the sheet: the same setting as Settings › Player › Layout (off is
 * Immersive). The player changes straight away and the sheet stays open.
 */
@Composable
private fun FullBleedSwitch() {
    val graph = LocalAppGraph.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val on = settings.playerLayout == app.bobbee.music.data.PlayerLayout.FullBleed
    val cs = MaterialTheme.colorScheme
    SegmentedColumn {
        GroupRow(
            0, 1, "Full-bleed",
            subtitle = "The cover edge to edge, fading into the song's colour",
            icon = Icons.Rounded.Fullscreen,
            container = cs.surfaceContainerHigh,
            role = Role.Switch,
            subtitleMaxLines = 3,
            trailing = { androidx.compose.material3.Switch(checked = on, onCheckedChange = null) },
        ) {
            graph.settings.update {
                it.copy(playerLayout = if (on) app.bobbee.music.data.PlayerLayout.Immersive else app.bobbee.music.data.PlayerLayout.FullBleed)
            }
        }
    }
}

@Composable
private fun ActionTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(onClick = onClick, interactionSource = src, color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer, shape = app.bobbee.music.ui.theme.corners(20.dp), modifier = modifier.heightIn(min = 64.dp).pressScale(src)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2)
        }
    }
}
