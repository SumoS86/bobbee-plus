@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.download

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.semantics
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.components.miniClearance
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.SettingsPage
import app.bobbee.music.online.Online
import app.bobbee.music.online.OnlineCatalog
import app.bobbee.music.online.OnlineItem
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.components.Artwork
import app.bobbee.music.ui.components.ConnectedChoice
import app.bobbee.music.ui.components.EmptyState
import app.bobbee.music.ui.components.RoundedField
import app.bobbee.music.ui.components.SwipeAction
import app.bobbee.music.ui.components.SwipeActions
import app.bobbee.music.ui.components.TopBar
import app.bobbee.music.ui.components.pressScale
import app.bobbee.music.ui.screens.settings.Block
import app.bobbee.music.ui.screens.settings.LinkRow
import app.bobbee.music.ui.screens.settings.SettingsFooter
import app.bobbee.music.ui.screens.settings.SettingsGroup
import app.bobbee.music.ui.screens.settings.SettingsScaffold
import app.bobbee.music.ui.screens.settings.SwitchRow
import app.bobbee.music.ui.theme.LocalAppGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private fun songs(n: Int) = if (n == 1) "1 song" else "$n songs"

/** Queues [songs] as [as_], by artist and album, and says so, with a way to the Downloads screen. */
private fun queue(songs: List<Song>, as_: DownloadAs, actions: app.bobbee.music.ui.UiActions, graph: app.bobbee.music.AppGraph) {
    graph.scope.launch {
        val n = Plus.downloads.enqueue(songs, as_)
        val what = if (songs.size == 1) "“${songs.first().title}”" else songs(n)
        actions.snack(if (n == 0) "Already downloading" else "Downloading $what as ${as_.label}", "Downloads") { actions.go(Plus.ROUTE) }
    }
}

// ---------------------------------------------------------------------------------------------------- the song sheet

/**
 * "Download" and "Download as…" tiles in a YouTube song's sheet (also when the sheet is opened from the player).
 * Download uses the format from Settings › Downloads; Download as… asks.
 */
@Composable
fun SheetTiles(item: OnlineItem, onDismiss: () -> Unit) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val prefs by Plus.downloads.settings.prefs.collectAsStateWithLifecycle()
    val saved by Plus.downloads.saved.collectAsStateWithLifecycle()
    val song = with(Plus) { item.toSong() }
    val done = item.videoId in saved
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile(if (done) Icons.Rounded.DownloadDone else Icons.Rounded.Download, if (done) "Downloaded" else "Download", Modifier.weight(1f)) {
            onDismiss()
            if (!done) queue(listOf(song), prefs.default, actions, graph)
            else actions.snack("Already downloaded", "Download again") {
                graph.scope.launch { Plus.downloads.enqueue(listOf(song), prefs.default, again = true) }
            }
        }
        Tile(Icons.Rounded.Tune, "Download as…", Modifier.weight(1f)) {
            onDismiss()
            Plus.downloadAs(item.title, listOf(song))
        }
    }
}

/** The sheet's own tile look (Bobbee's ActionTile). */
@Composable
private fun Tile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(
        onClick = onClick, interactionSource = src, color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer,
        shape = app.bobbee.music.ui.theme.corners(20.dp), modifier = modifier.heightIn(min = 64.dp).pressScale(src),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2)
        }
    }
}

// ------------------------------------------------------------------------------------------------- the YouTube page

/** The YouTube page's way to Downloads, by its History button; it shows how many are still to go. */
@Composable
fun DownloadsButton() {
    val actions = LocalActions.current
    val jobs by Plus.downloads.jobs.collectAsStateWithLifecycle()
    val active = jobs.count { it.jobState.active }
    FilledTonalIconButton(onClick = { actions.go(Plus.ROUTE) }, modifier = Modifier.padding(end = 8.dp)) {
        BadgedBox(badge = { if (active > 0) Badge { Text("$active") } }) {
            Icon(Icons.Rounded.Download, contentDescription = if (active > 0) "Downloads, ${songs(active)} to go" else "Downloads")
        }
    }
}

/** A ⋮ by a list's label on the YouTube page (Saved): download all of it. */
@Composable
fun ListMenu(title: String, items: List<OnlineItem>) {
    Box {
        var open by remember { mutableStateOf(false) }
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More for $title") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Download all") },
                leadingIcon = { Icon(Icons.Rounded.Download, null) },
                onClick = { open = false; Plus.downloadAll(title, items) },
            )
        }
    }
}

// ------------------------------------------------------------------------------------------------- choosing a format

/**
 * The four formats, said honestly: M4A and Opus as YouTube sends them, MP3 and FLAC converted (FLAC: bigger files, no
 * better sound than the source). MP3 shows its bitrates when picked.
 */
@Composable
fun FormatChoice(value: DownloadAs, onChange: (DownloadAs) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column {
        DownloadFormat.entries.forEach { f ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .selectable(selected = value.format == f, role = Role.RadioButton) { onChange(value.copy(format = f)) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = value.format == f, onClick = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(f.label, style = MaterialTheme.typography.bodyLarge)
                    Text(f.note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
            if (f == DownloadFormat.MP3 && value.format == DownloadFormat.MP3) {
                Column(Modifier.fillMaxWidth().padding(start = 36.dp, bottom = 4.dp)) {
                    ConnectedChoice(
                        options = DownloadFormat.mp3Rates, selected = value.mp3Kbps, label = { "$it" },
                        onSelect = { onChange(value.copy(mp3Kbps = it)) }, modifier = Modifier.fillMaxWidth(),
                    )
                    Text("kbps; 320 is the closest to the source", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------ format, folder and playlist

/** What a download dialog is for: a song on its own, an album, or a playlist (or "Download all"). */
enum class SetKind { Song, Album, Playlist }

/** Songs waiting for the download dialog: [title] heads it and names the set. */
data class Ask(val title: String, val songs: List<Song>, val kind: SetKind)

/** What the dialog chose: the format, where the files go, and which playlist they join. */
internal data class Choice(val as_: DownloadAs, val oneFolder: Boolean, val folderName: String, val list: ListChoice) {
    /** `Music/<name>/` for one folder (null: by artist and album, or a name with nothing usable in it). */
    val folder: String? get() = if (oneFolder) Meta.folderName(folderName)?.let(Meta::playlistFolder) else null
    val ready: Boolean get() = (!oneFolder || folder != null) && (list !is ListChoice.New || list.name.isNotBlank())
}

/** The dialog's starting point: the last choices for this kind, else by artist and album for a song or an album, one folder for a playlist. */
internal fun startChoice(ask: Ask, p: DownloadPrefs): Choice {
    val oneFolder = when (ask.kind) {
        SetKind.Song -> p.folderSingle ?: false
        SetKind.Album -> p.folderAlbum ?: false
        SetKind.Playlist -> p.folderSet ?: true
    }
    val name = if (ask.kind == SetKind.Song) p.lastFolder ?: "Downloads" else ask.title
    val last = if (ask.kind == SetKind.Song) p.listSingle else p.listSet
    val list = when {
        last == "new" && ask.kind != SetKind.Song -> ListChoice.New(ask.title)
        // Its name is filled in once the playlists are read; one deleted since counts as none.
        last?.toLongOrNull() != null -> ListChoice.Existing(last.toLong(), "")
        else -> ListChoice.None
    }
    return Choice(p.default, oneFolder, name, list)
}

/** Remembers [c] for the next time (folder choice per kind, playlist choice for songs and for sets). */
private fun rememberChoice(ask: Ask, c: Choice) {
    val list = when (val l = c.list) {
        ListChoice.None -> "none"
        is ListChoice.New -> if (ask.kind == SetKind.Song) "none" else "new"
        is ListChoice.Existing -> l.id.toString()
    }
    Plus.downloads.settings.update { p ->
        when (ask.kind) {
            SetKind.Song -> p.copy(folderSingle = c.oneFolder, lastFolder = if (c.oneFolder) Meta.folderName(c.folderName) ?: p.lastFolder else p.lastFolder, listSingle = list)
            SetKind.Album -> p.copy(folderAlbum = c.oneFolder, listSet = list)
            SetKind.Playlist -> p.copy(folderSet = c.oneFolder, listSet = list)
        }
    }
}

/** Queues [ask]'s songs as [c] says and says so, with a way to the Downloads screen. */
private fun queue(ask: Ask, c: Choice, playlists: List<app.bobbee.music.data.PlaylistWithCount>, actions: app.bobbee.music.ui.UiActions, graph: app.bobbee.music.AppGraph) {
    rememberChoice(ask, c)
    // A playlist picked last time and deleted since: none.
    val list = (c.list as? ListChoice.Existing)?.let { e -> playlists.firstOrNull { it.id == e.id }?.let { ListChoice.Existing(it.id, it.name) } ?: ListChoice.None } ?: c.list
    graph.scope.launch {
        val n = Plus.downloads.enqueue(ask.songs, c.as_, folder = c.folder, list = list, set = ask.title.takeIf { ask.kind != SetKind.Song })
        val what = if (ask.songs.size == 1) "“${ask.songs.first().title}”" else songs(n)
        val where = c.folder?.let { f -> " into ${kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Folders.spelt(f) }.trimEnd('/')}" }.orEmpty()
        actions.snack(if (n == 0) "Already downloading" else "Downloading $what as ${c.as_.label}$where", "Downloads") { actions.go(Plus.ROUTE) }
    }
}

/**
 * The download dialog's choices, compact: the format; where the files go (by artist and album, or one folder named
 * after the playlist, the name editable); and "Add to a playlist", a row opening Bobbee's playlist picker.
 */
@Composable
internal fun DownloadChoices(ask: Ask, choice: Choice, onChange: (Choice) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val graph = LocalAppGraph.current
    val playlists by graph.history.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    var picking by remember { mutableStateOf(false) }
    // "New playlist “Gym mix”" when there's a playlist called that already (the same link downloaded again): that one.
    val current by androidx.compose.runtime.rememberUpdatedState(choice)
    LaunchedEffect(ask) {
        val l = current.list as? ListChoice.New ?: return@LaunchedEffect
        graph.history.playlists.first().firstOrNull { it.name.trim().equals(l.name.trim(), ignoreCase = true) }
            ?.let { p -> if (current.list == l) onChange(current.copy(list = ListChoice.Existing(p.id, p.name))) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ChoiceLabel("Format")
        ConnectedChoice(
            options = DownloadFormat.entries, selected = choice.as_.format, label = { it.label },
            onSelect = { onChange(choice.copy(as_ = choice.as_.copy(format = it))) }, modifier = Modifier.fillMaxWidth(), fitLabels = true,
        )
        Text(choice.as_.format.note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        if (choice.as_.format == DownloadFormat.MP3) {
            ConnectedChoice(
                options = DownloadFormat.mp3Rates, selected = choice.as_.mp3Kbps, label = { "$it" },
                onSelect = { onChange(choice.copy(as_ = choice.as_.copy(mp3Kbps = it))) }, modifier = Modifier.fillMaxWidth(),
            )
            Text("kbps; 320 is the closest to the source", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        ChoiceLabel("Save to")
        Column {
            FolderOption(!choice.oneFolder, "By artist and album", "Music/<Album artist>/<Album>/") { onChange(choice.copy(oneFolder = false)) }
            val safe = Meta.folderName(choice.folderName)
            FolderOption(
                choice.oneFolder,
                when (ask.kind) { SetKind.Song -> "Into one folder"; SetKind.Album -> "One folder for this album"; SetKind.Playlist -> "One folder for this playlist" },
                "Music/${safe ?: "…"}/" + if (ask.kind != SetKind.Song) " · numbered in its order" else "",
            ) { onChange(choice.copy(oneFolder = true)) }
        }
        if (choice.oneFolder) {
            RoundedField(choice.folderName, { onChange(choice.copy(folderName = it)) }, label = "Folder name", prefix = "Music/")
            val safeName = Meta.folderName(choice.folderName)
            // Already there with other music in it (an artist's folder, say): the phone's storage ignores case, too.
            val other by androidx.compose.runtime.produceState<String?>(null, safeName) {
                value = safeName?.let { n ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val f = Meta.playlistFolder(n)
                        if (Folders.holdsOther(f)) Folders.spelt(f).trimEnd('/') else null
                    }
                }
            }
            when {
                safeName == null -> Text("Type a name for the folder", style = MaterialTheme.typography.bodySmall, color = cs.error)
                other != null -> Text(
                    "$other is already there, with other music in it. These songs would go in beside it; rename the folder to keep them apart.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        val listLine = when (val l = choice.list) {
            ListChoice.None -> "None"
            is ListChoice.New -> "New playlist “${l.name}”"
            is ListChoice.Existing -> playlists.firstOrNull { it.id == l.id }?.name ?: l.name.ifEmpty { "None" }
        }
        GroupRow(
            0, 1, "Add to a playlist", subtitle = listLine, icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant) },
            container = cs.surfaceContainerHighest,
        ) { picking = true }
    }
    if (picking) {
        PlaylistPicker(ask, choice.list, playlists, onPick = { onChange(choice.copy(list = it)); picking = false }, onDismiss = { picking = false })
    }
}

@Composable
private fun ChoiceLabel(text: String) =
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))

@Composable
private fun FolderOption(selected: Boolean, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Bobbee's playlist picker for "Add to a playlist": "New playlist" at the top (named after the playlist, which can be
 * changed), then the user's own playlists (the Playlists tab's). "Don't add" goes back to none.
 */
@Composable
private fun PlaylistPicker(ask: Ask, current: ListChoice, playlists: List<app.bobbee.music.data.PlaylistWithCount>, onPick: (ListChoice) -> Unit, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var naming by remember { mutableStateOf<String?>(null) }
    val newName = (current as? ListChoice.New)?.name ?: if (ask.kind == SetKind.Song) "" else ask.title
    naming?.let { typed ->
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text("New playlist") },
            text = { RoundedField(typed, { naming = it }, label = "Name") },
            confirmButton = { TextButton(enabled = typed.isNotBlank(), onClick = { onPick(ListChoice.New(typed.trim())) }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text("Back") } },
        )
        return
    }
    val check: @Composable () -> Unit = { Icon(Icons.Rounded.Check, contentDescription = "Chosen", tint = cs.primary) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
        title = { Text("Add to a playlist") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item(key = "new") {
                    GroupRow(
                        0, 1, if (newName.isBlank()) "New playlist…" else "New playlist", subtitle = newName.ifBlank { null }, icon = Icons.Rounded.Add,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (current is ListChoice.New) check()
                                if (newName.isNotBlank()) IconButton(onClick = { naming = newName }) { Icon(Icons.Rounded.Edit, contentDescription = "Rename the new playlist") }
                            }
                        },
                        modifier = Modifier.padding(bottom = 8.dp),
                    ) { if (newName.isBlank()) naming = "" else onPick(ListChoice.New(newName)) }
                }
                itemsIndexed(playlists, key = { _, p -> p.id }) { i, p ->
                    GroupRow(
                        i, playlists.size, p.name, subtitle = app.bobbee.music.data.tracksCount(p.count),
                        trailing = if ((current as? ListChoice.Existing)?.id == p.id) check else null,
                    ) { onPick(ListChoice.Existing(p.id, p.name)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        dismissButton = if (current != ListChoice.None) { { TextButton(onClick = { onPick(ListChoice.None) }) { Text("Don't add") } } } else null,
    )
}

/** "Download as…", "Download all" and an imported playlist's songs: format, folder and playlist, then queue them. */
@Composable
internal fun DownloadDialogHost() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val ask by Plus.ask.collectAsStateWithLifecycle()
    val a = ask ?: return
    val prefs by Plus.downloads.settings.prefs.collectAsStateWithLifecycle()
    val playlists by graph.history.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    var chosen by remember(a) { mutableStateOf(startChoice(a, prefs)) }
    AlertDialog(
        onDismissRequest = { Plus.ask.value = null },
        icon = { Icon(Icons.Rounded.Download, null) },
        title = { Text(if (a.songs.size == 1) "Download" else "Download ${songs(a.songs.size)}", maxLines = 1) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(a.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                DownloadChoices(a, chosen) { chosen = it }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.ready, onClick = {
                Plus.ask.value = null
                queue(a, chosen, playlists, actions, graph)
            }) { Text("Download") }
        },
        dismissButton = { TextButton(onClick = { Plus.ask.value = null }) { Text("Cancel") } },
    )
}

/** The YouTube page's "Import from a link" gets "Download the songs too" (off unless turned on each time). */
@Composable
internal fun ImportSwitchRow() {
    val on by Plus.importToo.collectAsStateWithLifecycle()
    Row(
        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch) { Plus.importToo.value = it }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Download the songs too", style = MaterialTheme.typography.bodyLarge)
            Text("Choose the format and folder next", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

// --------------------------------------------------------------------------------------------- download from a link

/**
 * "Download from a link": a youtube.com, youtu.be or music.youtube.com link to a song, album or playlist (typed in, or
 * shared to Bobbee+). It's looked up first, then downloads in the format picked. Needs the YouTube page on.
 */
@Composable
internal fun LinkDialogHost() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val cs = MaterialTheme.colorScheme
    val state by LinkLookup.state.collectAsStateWithLifecycle()
    if (state == LinkLookup.State.Closed) return
    val pageOn = graph.settings.settings.collectAsStateWithLifecycle().value.pageYoutube
    val prefs by Plus.downloads.settings.prefs.collectAsStateWithLifecycle()
    val playlists by graph.history.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    val found = state as? LinkLookup.State.Found
    val ask = remember(found) { found?.let { Ask(it.title, it.songs, it.kind) } }
    var chosen by remember(ask) { mutableStateOf(ask?.let { startChoice(it, prefs) }) }
    AlertDialog(
        onDismissRequest = { LinkLookup.close() },
        icon = { Icon(Icons.Rounded.Link, null) },
        title = { Text("Download from a link") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!pageOn) Text(
                    "Downloads come through the YouTube page, which is off. Turn it on in Settings › YouTube, then share or paste the link again.",
                    style = MaterialTheme.typography.bodyMedium,
                ) else when (val s = state) {
                    is LinkLookup.State.Open -> {
                        RoundedField(
                            s.text, { LinkLookup.edit(it) },
                            placeholder = "A song, album or playlist link",
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { LinkLookup.look() }),
                        )
                        Text(
                            s.problem ?: "From YouTube or YouTube Music. Albums and playlists download every song, up to 500.",
                            style = MaterialTheme.typography.bodySmall, color = if (s.problem != null) cs.error else cs.onSurfaceVariant,
                        )
                    }
                    is LinkLookup.State.Looking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        LoadingIndicator(Modifier.size(40.dp))
                        Column {
                            Text("Looking it up", style = MaterialTheme.typography.bodyLarge)
                            Text(if (s.read == 0) "Asking YouTube…" else "${songs(s.read)} so far", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                        }
                    }
                    is LinkLookup.State.Found -> {
                        Column {
                            Text(s.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(s.detail, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val c = chosen
                        if (ask != null && c != null) DownloadChoices(ask, c) { chosen = it }
                    }
                    LinkLookup.State.Closed -> {}
                }
            }
        },
        confirmButton = {
            val s = state
            when {
                !pageOn -> TextButton(onClick = { LinkLookup.close(); actions.settings(SettingsPage.YouTube, "youtube-page") }) { Text("Settings") }
                s is LinkLookup.State.Open -> TextButton(enabled = s.text.isNotBlank(), onClick = { LinkLookup.look() }) { Text("Look up") }
                s is LinkLookup.State.Found -> TextButton(enabled = chosen?.ready == true, onClick = {
                    LinkLookup.close()
                    val c = chosen
                    if (ask != null && c != null) queue(ask, c, playlists, actions, graph)
                }) { Text("Download") }
                else -> {}
            }
        },
        dismissButton = {
            TextButton(onClick = { if (state is LinkLookup.State.Looking) LinkLookup.back() else LinkLookup.close() }) { Text("Cancel") }
        },
    )
}

// ------------------------------------------------------------------------------------------------ the Downloads screen

/** A song on its own, or a set (a playlist, album or "Download all") with its songs in the set's order. */
private sealed interface Section {
    val active: Boolean
    /** Running and waiting ones in queue order; finished ones newest first. */
    val sortKey: Long
    data class One(val job: JobEntity) : Section {
        override val active get() = job.jobState.active
        override val sortKey get() = if (active) job.id else job.finished ?: job.added
    }
    data class Set(val group: GroupEntity, val jobs: List<JobEntity>) : Section {
        override val active get() = jobs.any { it.jobState.active }
        override val sortKey get() = if (active) jobs.filter { it.jobState.active }.minOf { it.id } else jobs.maxOf { it.finished ?: it.added }
    }
}

private fun sections(jobs: List<JobEntity>, groups: Map<Long, GroupEntity>): List<Section> {
    val (inSets, alone) = jobs.partition { j -> j.groupId?.let { groups[it]?.isSet } == true }
    val sets = inSets.groupBy { it.groupId!! }.map { (id, list) -> Section.Set(groups.getValue(id), list.sortedBy { it.place }) }
    val all = alone.map { Section.One(it) } + sets
    return all.filter { it.active }.sortedBy { it.sortKey } + all.filter { !it.active }.sortedByDescending { it.sortKey }
}

/** "in Music/Gym mix" or "by artist and album", and the playlist they join. */
private fun where(group: GroupEntity, listName: String?): String =
    (group.folder?.let { "in ${it.trimEnd('/')}" } ?: "by artist and album") + (listName?.let { " · added to “$it”" }.orEmpty())

/**
 * What's downloading, waiting and done. A set (a playlist, album or "Download all") shows under a heading with how far
 * it is and where it goes, its songs in its own order, and its own ⋮ (retry, download skipped songs again or anyway, cancel,
 * clear). A running or waiting song swipes away to cancel it; a finished one swipes off the list (its file stays).
 * Failed ones say why and can be tried again; one skipped as already there can be downloaded anyway. Cancel all, Retry
 * all and Clear finished are in the top ⋮ menu.
 */
@Composable
fun DownloadsScreen() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val cs = MaterialTheme.colorScheme
    val d = Plus.downloads
    val jobs by d.jobs.collectAsStateWithLifecycle()
    val groups by d.groups.collectAsStateWithLifecycle()
    val progress by d.progress.collectAsStateWithLifecycle()
    val wifi by d.waitingForWifi.collectAsStateWithLifecycle()
    val meteredWifi by d.onMeteredWifi.collectAsStateWithLifecycle()
    val playlists by graph.history.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    val shown = remember(jobs, groups) { sections(jobs, groups) }
    // Their thumbnails, as the YouTube page's own songs.
    remember(jobs) { OnlineCatalog.addAll(jobs.map { OnlineItem(it.videoId, it.title, it.artist, it.durationMs, it.thumbUrl) }) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("Downloads", onBack = actions::back) {
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More for downloads") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (jobs.any { it.jobState.active }) DropdownMenuItem(text = { Text("Cancel all") }, onClick = { menu = false; d.cancelAll() })
                    if (jobs.any { it.jobState == JobState.Failed && it.retry }) DropdownMenuItem(text = { Text("Retry all") }, onClick = { menu = false; d.retryAll() })
                    if (jobs.any { !it.jobState.active }) DropdownMenuItem(text = { Text("Clear finished") }, onClick = { menu = false; d.clearFinished() })
                    DropdownMenuItem(text = { Text("Download from a link") }, onClick = { menu = false; LinkLookup.open("") })
                    DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; actions.settings(SettingsPage.Downloads) })
                }
            }
        }
        if (shown.isEmpty()) {
            EmptyState(
                "No downloads yet",
                "Download a song from its menu on the YouTube page, all of Saved or a playlist from their ⋮ menu, or share a " +
                    "YouTube link to Bobbee+.",
            )
            return@Column
        }
        val active = jobs.count { it.jobState.active }
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp + miniClearance()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // In the list with a key of its own, so the list holds on to it: a song finishing moves down among the
            // finished ones, and the list stays at the top rather than follow it.
            item(key = "hint") {
                Text(
                    when {
                        active > 0 && wifi -> "${songs(active)} to go · " + Downloads.wifiReason(meteredWifi).replaceFirstChar { it.lowercase() }
                        active > 0 -> "${songs(active)} to go · swipe one away to cancel it"
                        else -> "Swipe a finished one off the list; its file stays"
                    },
                    style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
                )
            }
            shown.forEach { section ->
                when (section) {
                    is Section.One -> item(key = section.job.id) { SwipeRow(section.job, progress[section.job.id], Modifier.animateItem()) }
                    is Section.Set -> {
                        item(key = "g${section.group.id}") {
                            val listName = section.group.playlistId?.let { id -> playlists.firstOrNull { it.id == id }?.name }
                            GroupHeader(section.group, section.jobs, listName, Modifier.animateItem())
                        }
                        items(section.jobs, key = { it.id }) { job -> SwipeRow(job, progress[job.id], Modifier.animateItem()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeRow(job: JobEntity, progress: Float?, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val d = Plus.downloads
    val swipe = if (job.jobState.active) {
        SwipeAction(Icons.Rounded.Cancel, "Cancel", cs.errorContainer, cs.onErrorContainer) { d.cancel(job) }
    } else {
        SwipeAction(Icons.Rounded.RemoveCircleOutline, "Remove from the list", cs.surfaceContainerHighest, cs.onSurfaceVariant, dismiss = true) { d.remove(job) }
    }
    SwipeActions(swipe, swipe, app.bobbee.music.ui.theme.corners(16.dp), modifier) {
        JobRow(job, progress)
    }
}

/** A set's heading: "Gym mix", then "12 of 30 · in Music/Gym mix", and its own ⋮. */
@Composable
private fun GroupHeader(group: GroupEntity, jobs: List<JobEntity>, listName: String?, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val d = Plus.downloads
    val done = jobs.count { it.jobState == JobState.Done || it.jobState == JobState.Skipped }
    val failed = jobs.count { it.jobState == JobState.Failed }
    val line = "$done of ${jobs.size}" + (if (failed > 0) " · $failed didn't download" else "") + " · " + where(group, listName)
    Row(modifier.fillMaxWidth().padding(start = 8.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(group.name, style = MaterialTheme.typography.titleMedium, color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box {
            var menu by remember { mutableStateOf(false) }
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More for ${group.name}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (jobs.any { it.jobState == JobState.Failed && it.retry }) DropdownMenuItem(text = { Text("Retry all") }, onClick = { menu = false; d.retryGroup(group.id) })
                // "Again" as soon as one of them is Bobbee+'s own copy, which it replaces; "anyway" when they're all the user's files.
                if (jobs.any { it.jobState == JobState.Skipped }) {
                    val again = jobs.any { it.jobState == JobState.Skipped && it.foundOwn }
                    DropdownMenuItem(text = { Text(if (again) "Download skipped songs again" else "Download skipped songs anyway") }, onClick = { menu = false; d.againGroup(group.id) })
                }
                if (jobs.any { it.jobState.active }) DropdownMenuItem(text = { Text("Cancel") }, onClick = { menu = false; d.cancelGroup(group.id) })
                if (jobs.any { !it.jobState.active }) DropdownMenuItem(text = { Text("Clear finished") }, onClick = { menu = false; d.clearGroup(group.id) })
            }
        }
    }
}

@Composable
private fun JobRow(job: JobEntity, progress: Float?) {
    val cs = MaterialTheme.colorScheme
    val d = Plus.downloads
    val state = job.jobState
    val where = job.note.orEmpty().substringAfter("/Music/", job.note.orEmpty())
    val line = when (state) {
        JobState.Waiting -> "Waiting · ${job.as_.label}"
        JobState.Downloading -> "Downloading" + (progress?.let { " · ${(it * 100).toInt()}%" } ?: "")
        JobState.Converting -> "Converting to ${job.as_.label}" + (progress?.let { " · ${(it * 100).toInt()}%" } ?: "")
        JobState.Done -> if (job.foundAs != null) "Copied from your library · ${where.substringBeforeLast('/')}"
        else "Saved · ${job.as_.label} · ${where.substringBeforeLast('/')}"
        JobState.Skipped -> if (job.foundAs == Found.Folder || job.foundAs == Found.OwnFolder) "Already in this folder: ${where.substringAfterLast('/')}" else "Already in your library: $where"
        JobState.Failed -> job.note ?: "Didn't download"
    }
    Surface(color = androidx.compose.ui.graphics.Color.Transparent, shape = app.bobbee.music.ui.theme.corners(16.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Artwork(Online.track(OnlineItem(job.videoId, job.title, job.artist, job.durationMs, job.thumbUrl)), Modifier.size(52.dp), app.bobbee.music.ui.theme.corners(12.dp))
            Column(Modifier.weight(1f)) {
                Text(job.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(job.artist, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    line, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (state == JobState.Failed && job.note != "Cancelled") cs.error else cs.onSurfaceVariant,
                )
                if (state == JobState.Downloading || state == JobState.Converting) {
                    Spacer(Modifier.height(6.dp))
                    if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            val noStream = state == JobState.Failed && job.as_.format.let { f -> !f.converted && job.note == NoStream(f).message }
            when {
                noStream -> NoStream(job.as_.format).instead.let { f -> TextButton(onClick = { d.instead(job, f) }) { Text("Save as ${f.label}") } }
                state == JobState.Failed && job.retry -> TextButton(onClick = { d.retry(job) }) { Text("Retry") }
                // Bobbee+'s own copy is replaced by downloading it again; a file of the user's stays, the new one beside it.
                state == JobState.Skipped -> TextButton(onClick = { d.again(job) }) { Text(if (job.foundOwn) "Download again" else "Download anyway") }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ Settings › Downloads

/** Settings › Downloads: the format, MP3's bitrate, lyrics, Wi-Fi only, and the way to the Downloads screen. */
@Composable
fun DownloadSettingsPage(focus: String?) {
    val actions = LocalActions.current
    val cs = MaterialTheme.colorScheme
    val d = Plus.downloads
    val p by d.settings.prefs.collectAsStateWithLifecycle()
    val jobs by d.jobs.collectAsStateWithLifecycle()
    // A change that couldn't be saved: the switches stay as stored, and this says why nothing changed.
    LaunchedEffect(Unit) { d.settings.saveFailed.collect { actions.snack("Couldn't save the change") } }
    SettingsScaffold(SettingsPage.Downloads.title, focus) {
        SettingsGroup("Format", first = true)
        Block(0, 1, "download-format", alsoIds = listOf("download-mp3-quality")) {
            Text("Download as", style = MaterialTheme.typography.bodyLarge)
            Text("What a download is saved as, unless you pick otherwise with “Download as…”", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            FormatChoice(p.default) { v -> d.settings.update { it.copy(format = v.format, mp3Kbps = v.mp3Kbps) } }
        }
        SettingsGroup("While downloading")
        SwitchRow(
            0, 2, "download-lyrics", "Add lyrics from LRCLIB",
            "Each song's lyrics are looked up on lrclib.net while it downloads and put in the file. Only asked then",
            Icons.Rounded.Lyrics, p.lyrics,
        ) { on -> d.settings.update { it.copy(lyrics = on) } }
        SwitchRow(
            1, 2, "download-wifi-only", "Only on Wi-Fi",
            if (p.wifiOnly) "Downloads wait while you're on mobile data" else "Downloads go on mobile data too",
            Icons.Rounded.Wifi, p.wifiOnly,
        ) { on -> d.settings.update { it.copy(wifiOnly = on) } }
        SettingsGroup("Downloads")
        val active = jobs.count { it.jobState.active }
        val saved = jobs.count { it.jobState == JobState.Done }
        LinkRow(
            0, 1, "downloads", "Downloads",
            listOfNotNull(if (active > 0) "${songs(active)} to go" else null, if (saved > 0) "${songs(saved)} saved" else null).joinToString(" · ").ifEmpty { "Nothing downloading" },
            Icons.Rounded.Download,
        ) { actions.go(Plus.ROUTE) }
        SettingsFooter(
            "Files go to Music/<Album artist>/<Album>/, or, " +
                "for a playlist, to one folder of its own, Music/<Playlist>/, numbered in its order. A song already in your " +
                "library (the same title, first artist and length, whoever made the file) is skipped, or copied into a " +
                "playlist's folder, with a way to download it anyway. Bobbee+ never changes a file it didn't make. M4A and " +
                "Opus are YouTube's own streams; MP3 and FLAC are converted from the best of them. Downloaded songs join your " +
                "library straight away, and play from the file when picked on the YouTube page.",
        )
    }
}
