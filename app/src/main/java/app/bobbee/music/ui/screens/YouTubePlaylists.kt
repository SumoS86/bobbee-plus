@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.formatLongDuration
import app.bobbee.music.online.IMPORT_LIMIT
import app.bobbee.music.online.Online
import app.bobbee.music.online.OnlineItem
import app.bobbee.music.online.OnlineLibrary
import app.bobbee.music.online.OnlinePlaylist
import app.bobbee.music.online.OnlinePlaylistEntry
import app.bobbee.music.online.OnlineProblem
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.Routes
import app.bobbee.music.ui.components.EmptyState
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.components.Mosaic
import app.bobbee.music.ui.components.PolygonShape
import app.bobbee.music.ui.components.RoundedField
import app.bobbee.music.ui.components.TopBar
import app.bobbee.music.ui.components.TrackRow
import app.bobbee.music.ui.components.pressScale
import app.bobbee.music.ui.theme.LocalAppGraph
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import app.bobbee.music.ui.components.miniPadding

/*
 * Playlists on the YouTube page. They're made and kept in Bobbee on this phone: there's no sign-in, and nothing is read
 * from or written to anyone's YouTube account. One imported from a link is a copy of that playlist as it was then.
 */

private fun songs(n: Int) = if (n == 1) "1 song" else "$n songs"

/** The YouTube page's playlists as a row of cards, each made from its first songs' thumbnails. */
@Composable
internal fun YouTubePlaylistCards(playlists: List<OnlinePlaylist>, modifier: Modifier = Modifier) {
    val actions = LocalActions.current
    val cs = MaterialTheme.colorScheme
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(playlists, key = { it.id }) { p ->
            val src = remember { MutableInteractionSource() }
            Column(
                Modifier
                    .width(124.dp)
                    .pressScale(src)
                    .clip(app.bobbee.music.ui.theme.corners(16.dp))
                    .clickable(interactionSource = src, indication = androidx.compose.material3.ripple(), onClickLabel = "Open ${p.name}") {
                        actions.go(Routes.youTubePlaylist(p.id))
                    }
                    .animateItem(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Mosaic(p.covers.map(Online::track), app.bobbee.music.ui.theme.corners(20.dp), 124.dp)
                Column(Modifier.padding(horizontal = 4.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(songs(p.count), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * "New ▾" for the YouTube page's playlists: make one, or import one from a link (yours first). [small] is the quiet
 * version shown while there are none, so the page's own words still read first.
 */
@Composable
internal fun YouTubeNewMenu(small: Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    var naming by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Box(modifier) {
        val content: @Composable () -> Unit = {
            Icon(if (small) Icons.AutoMirrored.Rounded.PlaylistAdd else Icons.Rounded.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("New")
            Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(20.dp))
        }
        val label = Modifier.semantics { contentDescription = "New YouTube playlist options" }
        if (small) {
            FilledTonalButton(
                onClick = { open = true },
                contentPadding = PaddingValues(start = 12.dp, end = 8.dp),
                modifier = label.heightIn(min = 36.dp).height(36.dp),
            ) { content() }
        } else {
            app.bobbee.music.ui.components.AccentButton(
                onClick = { open = true },
                contentPadding = PaddingValues(start = 12.dp, end = 8.dp),
                modifier = label,
            ) { content() }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun option(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, onClick: () -> Unit) {
                DropdownMenuItem(
                    leadingIcon = { Icon(icon, null) },
                    text = {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(title, style = MaterialTheme.typography.bodyLarge)
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    },
                    onClick = { open = false; onClick() },
                )
            }
            option(Icons.Rounded.Add, "New playlist", "Name it, then add songs from any song's menu") { naming = true }
            option(Icons.Rounded.Link, "Import from a link", "A public or unlisted YouTube playlist, copied once") { app.bobbee.music.online.OnlineImport.open() }
            option(app.bobbee.music.download.Plus.icon, "Download from a link", "A song, album or playlist, saved to your music") { app.bobbee.music.download.LinkLookup.open("") } // Bobbee+
        }
    }
    if (naming) NewYouTubePlaylistDialog(emptyList()) { naming = false }
}

/** Names a new YouTube page playlist, made with [items] in it (none from "New ▾"). */
@Composable
internal fun NewYouTubePlaylistDialog(items: List<OnlineItem>, onDone: () -> Unit) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("New playlist") },
        text = { RoundedField(name, { name = it }, label = "Name") },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val n = name.trim()
                // The app's scope: the dialog closes straight away.
                graph.scope.launch { graph.online.createPlaylist(n, items) }
                actions.snack(if (items.isEmpty()) "Made “$n”" else "Added to “$n”")
                onDone()
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/**
 * Importing a YouTube playlist from a pasted link: public and unlisted ones, up to [IMPORT_LIMIT] songs, kept as a new
 * playlist named after it. It shows how many songs have been read, and Cancel stops. What went wrong (not a playlist
 * link, a private one, a mix, no connection) is said in one line, and the link stays to try again. The import itself
 * and what's typed live in [app.bobbee.music.online.OnlineImport], so they come through the phone turning.
 */
@Composable
internal fun ImportPlaylistHost() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val cs = MaterialTheme.colorScheme
    val import = app.bobbee.music.online.OnlineImport
    val state by import.state.collectAsStateWithLifecycle()
    when (val s = state) {
        app.bobbee.music.online.OnlineImport.State.Closed -> return
        is app.bobbee.music.online.OnlineImport.State.Done -> {
            LaunchedEffect(s) {
                app.bobbee.music.download.Plus.imported(s.result.id, s.result.name) // Bobbee+
                import.close()
                val r = s.result
                val extra = if (r.cut) " (the first ${r.count})" else ""
                actions.snack("Imported “${r.name}”: ${songs(r.count)}$extra", long = r.cut)
                actions.go(Routes.youTubePlaylist(r.id))
            }
            return
        }
        else -> {}
    }
    val reading = state as? app.bobbee.music.online.OnlineImport.State.Reading
    val open = state as? app.bobbee.music.online.OnlineImport.State.Open
    AlertDialog(
        onDismissRequest = { import.close() },
        icon = { Icon(Icons.Rounded.Link, null) },
        title = { Text("Import from a link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (reading != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        LoadingIndicator(Modifier.size(40.dp))
                        Column {
                            Text("Reading the playlist", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (reading.read == 0) "Asking YouTube…" else "${songs(reading.read)} so far",
                                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                            )
                        }
                    }
                } else if (open != null) {
                    RoundedField(
                        open.link, { import.edit(it) },
                        placeholder = "youtube.com/playlist?list=…",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { import.start(graph.online) }),
                    )
                    val p = open.problem
                    if (p != null) Text(p.message, style = MaterialTheme.typography.bodyMedium, color = cs.error)
                    else Text(
                        "A public or unlisted playlist from YouTube or YouTube Music, up to $IMPORT_LIMIT songs. It's copied as it " +
                            "is now; changes on YouTube later don't come across.",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                    app.bobbee.music.download.Plus.ImportSwitch() // Bobbee+
                }
            }
        },
        confirmButton = {
            if (open != null) {
                TextButton(enabled = open.link.isNotBlank(), onClick = { import.start(graph.online) }) {
                    Text(if (open.problem?.retry == true) "Try again" else "Import")
                }
            }
        },
        dismissButton = { TextButton(onClick = { import.cancel() }) { Text("Cancel") } },
    )
}

/** Adds [item] to one of the YouTube page's playlists, or to a new one ("New playlist" first). */
@Composable
internal fun AddToYouTubePlaylistDialog(item: OnlineItem, onDone: () -> Unit) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val playlists by graph.online.playlists.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        NewYouTubePlaylistDialog(listOf(item)) { creating = false; onDone() }
        return
    }
    AlertDialog(
        onDismissRequest = onDone,
        icon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
        title = { Text("Add to playlist") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item { GroupRow(0, 1, "New playlist…", icon = Icons.Rounded.Add, onClick = { creating = true }, modifier = Modifier.padding(bottom = 8.dp)) }
                itemsIndexed(playlists, key = { _, p -> p.id }) { i, p ->
                    GroupRow(
                        i, playlists.size, p.name, subtitle = songs(p.count),
                        leading = { Mosaic(p.covers.map(Online::track), app.bobbee.music.ui.theme.corners(12.dp), 40.dp) },
                        onClick = {
                            graph.scope.launch {
                                val added = graph.online.addToPlaylist(p.id, listOf(item))
                                actions.snack(if (added > 0) "Added to “${p.name}”" else "Already in “${p.name}”")
                            }
                            onDone()
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/**
 * One of the YouTube page's playlists: its name, how many songs and how long, Play and Shuffle, then its songs. Drag a
 * song's handle to move it, swipe it away to take it out (with Undo); renaming and deleting are in the ⋮ menu.
 */
@Composable
fun YouTubePlaylistScreen(id: Long) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val on = graph.settings.settings.collectAsStateWithLifecycle().value.pageYoutube
    LaunchedEffect(on) { if (!on) actions.topLevel(Routes.Home) }
    if (!on) return
    val cs = MaterialTheme.colorScheme
    val hub = graph.player
    val playlists by graph.online.playlists.collectAsStateWithLifecycle()
    val playlist = playlists.firstOrNull { it.id == id }
    val entries by remember(id) { graph.online.playlistEntries(id) }.collectAsStateWithLifecycle(null)
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    // The order shown while dragging; saved when the drag ends.
    var local by remember { mutableStateOf<List<OnlinePlaylistEntry>>(emptyList()) }
    LaunchedEffect(entries) { entries?.let { local = it } }
    val tracks = remember(local) { local.map { Online.track(it.item) } }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val f = local.indexOfFirst { it.itemId == from.key }
        val t = local.indexOfFirst { it.itemId == to.key }
        if (f < 0 || t < 0) return@rememberReorderableLazyListState
        local = local.toMutableList().apply { add(t, removeAt(f)) }
    }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    // A song is held up: letting go without moving it drops it back rather than playing it.
    val holding = remember { booleanArrayOf(false) }
    /** Moves the song at [from] by [by] places (TalkBack's Move up and Move down) and saves the order. */
    fun move(from: Int, by: Int) {
        val to = from + by
        if (from !in local.indices || to !in local.indices) return
        local = local.toMutableList().apply { add(to, removeAt(from)) }
        val order = local.map { it.itemId }
        graph.scope.launch { graph.online.reorderPlaylist(order) }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("", onBack = actions::back) {
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More for this playlist") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Download all") }, onClick = { menu = false; app.bobbee.music.download.Plus.downloadAll(playlist?.name ?: "Playlist", local.map { it.item }) }) // Bobbee+
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text("Delete playlist") }, onClick = { menu = false; deleting = true })
                }
            }
        }
        LazyColumn(state = listState, contentPadding = miniPadding(bottom = 24.dp)) {
            item(key = "header") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Mosaic(tracks, PolygonShape(MaterialShapes.Cookie9Sided), 220.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(playlist?.name ?: "Playlist", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text("YouTube playlist", style = MaterialTheme.typography.titleSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(6.dp))
                    Text(
                        "${songs(tracks.size)} · ${formatLongDuration(tracks.sumOf { it.durationMs })}",
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    if (tracks.isNotEmpty()) OnlinePlayActions(tracks)
                    Spacer(Modifier.height(12.dp))
                }
            }
            when {
                entries == null -> {}
                local.isEmpty() -> item(key = "empty") { EmptyState("Nothing in it yet", "Add songs from any YouTube song's menu, with “Add to playlist”.") }
                else -> item(key = "hint") {
                    Text(
                        "Hold a song and drag it to move it, or swipe it away to take it out.",
                        style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                }
            }
            itemsIndexed(local, key = { _, e -> e.itemId }) { i, e ->
                ReorderableItem(reorder, key = e.itemId) { dragging ->
                    val track = tracks.getOrNull(i) ?: Online.track(e.item)
                    TrackRow(
                        track = track,
                        selectable = false,
                        modifier = Modifier.padding(app.bobbee.music.ui.components.TilePadding),
                        shape = if (dragging) RoundedCornerShape(24.dp) else app.bobbee.music.ui.components.tileShape(i, local.size),
                        container = if (dragging) cs.surfaceContainerHighest else app.bobbee.music.ui.components.tileColor(),
                        onMore = { actions.showTrack(track) },
                        // Swipe a song away to take it out of the playlist, with a long Undo.
                        onSwipeRemove = {
                            // Where it was, so Undo can put it back there even if the list is rearranged meanwhile.
                            val at = local.indexOfFirst { it.itemId == e.itemId }
                            val after = local.getOrNull(at - 1)?.itemId
                            graph.scope.launch { graph.online.removeFromPlaylist(e) }
                            actions.snack("Removed “${e.item.title}”", "Undo", long = true) {
                                graph.scope.launch { graph.online.restoreToPlaylist(e, after, at.coerceAtLeast(0)) }
                            }
                        },
                        pickUp = Modifier.longPressDraggableHandle(
                            onDragStarted = {
                                holding[0] = true
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            },
                            onDragStopped = {
                                holding[0] = false
                                val order = local.map { it.itemId }
                                graph.scope.launch { graph.online.reorderPlaylist(order) }
                            },
                        ),
                        moreActions = listOfNotNull(
                            if (i > 0) androidx.compose.ui.semantics.CustomAccessibilityAction("Move up") { move(i, -1); true } else null,
                            if (i < local.lastIndex) androidx.compose.ui.semantics.CustomAccessibilityAction("Move down") { move(i, 1); true } else null,
                        ),
                    ) { if (!holding[0]) hub.playOnline(local.map { it.item }, i) }
                }
            }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(playlist?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename playlist") },
            text = { RoundedField(name, { name = it }, label = "Name") },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    renaming = false
                    val n = name.trim()
                    graph.scope.launch { graph.online.renamePlaylist(id, n) }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete playlist?") },
            text = { Text("Only this playlist goes. Its songs stay on YouTube, and in Saved if they're there.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    graph.scope.launch { graph.online.deletePlaylist(id) }
                    actions.back()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Play (Pause while this list is what's playing) and Shuffle for a list of YouTube songs. Play's menu queues them
 * instead; there's no "Add to playlist" or vibe for them there, as those are your own music's.
 */
@Composable
private fun OnlinePlayActions(tracks: List<app.bobbee.music.data.Track>) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val hub = graph.player
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            val queue by remember(hub) { hub.state.map { it.queue }.distinctUntilChanged() }.collectAsStateWithLifecycle(emptyList())
            val mine = remember(queue, tracks) { queueIsFrom(queue, tracks) }
            val playing = mine && app.bobbee.music.ui.components.LocalNowPlaying.current.value.playWhenReady
            app.bobbee.music.ui.components.PlayPill(
                playing = playing,
                menuOpen = open,
                onClick = { if (mine) hub.togglePlay() else hub.playTracks(tracks) },
                onMenu = { open = !open },
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("Play next") }, onClick = {
                    open = false
                    val ids = hub.playNext(tracks)
                    actions.snack("${songs(tracks.size)} play next", "Undo") { hub.removeUids(ids) }
                })
                DropdownMenuItem(text = { Text("Play last") }, onClick = {
                    open = false
                    val ids = hub.playLast(tracks)
                    actions.snack("Added to the end of the queue", "Undo") { hub.removeUids(ids) }
                })
            }
        }
        FilledTonalIconButton(onClick = { hub.playTracks(tracks, shuffle = true) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Shuffle, contentDescription = "Shuffle")
        }
    }
}
