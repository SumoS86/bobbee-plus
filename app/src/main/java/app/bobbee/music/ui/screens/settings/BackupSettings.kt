package app.bobbee.music.ui.screens.settings

import app.bobbee.music.data.SettingsPage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.components.segmentShape
import app.bobbee.music.ui.screens.pickFile
import app.bobbee.music.ui.theme.LocalAppGraph
import kotlinx.coroutines.launch

@Composable
fun BackupSettings(focus: String?) {
    val fileAccess = rememberFileAccess()
    SettingsScaffold(SettingsPage.Backup.title, focus) {
        BackupContent(fileAccess)
    }
}

/**
 * Backing up and restoring what Bobbee keeps (listens, likes, ratings, playlists, vibes, saved queues, your own
 * lyrics and settings), and moving it to files that have moved.
 */
@Composable
private fun BackupContent(fileAccess: Boolean) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    // Backing up and restoring run in the app's scope, not this screen's: leaving the screen or turning the phone
    // doesn't stop them halfway. One at a time; the rows say which is running.
    val working by graph.keeping.working.collectAsStateWithLifecycle()
    val library by graph.library.library.collectAsStateWithLifecycle()
    val s by graph.settings.settings.collectAsStateWithLifecycle()
    val tagStatus by graph.fileTags.status.collectAsStateWithLifecycle()
    var relink by remember { mutableStateOf<Map<String, String>?>(null) }
    var vibesOn by remember { mutableStateOf(false) }
    var ratings by remember { mutableStateOf(false) }
    val backup = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) graph.scope.launch {
            graph.keeping.backup(uri)
                .onSuccess {
                    graph.settings.markBackedUp()
                    actions.snack("Backed up, including $it listens")
                }
                .onFailure { actions.snack("Couldn't save the backup") }
        }
    }
    val restore = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) graph.scope.launch {
            graph.keeping.restore(uri)
                .onSuccess { r -> actions.snack(app.bobbee.music.data.BackupMerge.message(r), long = true) }
                .onFailure { e -> actions.snack(if (e is org.json.JSONException || e is IllegalArgumentException) "That isn't a Bobbee backup" else "Couldn't restore that backup; nothing was changed") }
        }
    }
    SettingsGroup("Backup and restore", first = true)
    GroupRow(
        0, 2, "Back up",
        modifier = Modifier.settingAnchor("backup", segmentShape(0, 2)),
        subtitle = if (working == app.bobbee.music.data.Keeping.Work.BackingUp) "Backing up…" else lastBackup(s.lastBackupAt),
        subtitleMaxLines = 5,
        icon = Icons.Rounded.SaveAlt,
        enabled = working == null,
        onClick = { pickFile(actions) { backup.launch("bobbee-backup-" + java.time.LocalDate.now() + ".json") } },
    )
    GroupRow(
        1, 2, "Restore",
        modifier = Modifier.settingAnchor("restore", segmentShape(1, 2)),
        subtitle = if (working == app.bobbee.music.data.Keeping.Work.Restoring) "Restoring…" else "Adds a backup to what's here; nothing is deleted",
        subtitleMaxLines = 5,
        icon = Icons.Rounded.Restore,
        enabled = working == null,
        onClick = { pickFile(actions) { restore.launch(arrayOf("application/json", "*/*")) } },
    )
    SettingsFooter("A backup holds your listens, favourites, ratings, playlists, smart playlists, vibes, saved queues, your own lyrics, the YouTube page's saved songs, playlists and history, and your settings. The songs themselves aren't included, and restoring never switches on saving vibes into files.")
    SettingsFooter("Your phone's own cloud backup, such as Google's, leaves this app out. To have it all back if you lose the phone, keep a backup file somewhere else.")

    SettingsGroup("Keep it with your files")
    val needsAccess = "Needs ${app.bobbee.music.data.TagWriter.accessNeeded}"
    GroupRow(
        0, 2, "Save vibes in song files",
        modifier = Modifier.settingAnchor("vibes-in-files", segmentShape(0, 2)),
        subtitle = when {
            !fileAccess && !s.vibesInFiles -> needsAccess
            else -> tagStatus.working ?: tagStatus.note?.takeIf { s.vibesInFiles }
                ?: if (s.vibesInFiles) "On: each song's vibes are in its MOOD tag too" else "Off: vibes are only kept in the app"
        },
        subtitleMaxLines = 5,
        icon = Icons.Rounded.Tag, role = androidx.compose.ui.semantics.Role.Switch,
        enabled = fileAccess || s.vibesInFiles,
        trailing = { androidx.compose.material3.Switch(checked = s.vibesInFiles, onCheckedChange = null, enabled = fileAccess || s.vibesInFiles) },
        onClick = { if (s.vibesInFiles) graph.fileTags.setVibesInFiles(false) else vibesOn = true },
    )
    GroupRow(
        1, 2, "Save ratings into song files",
        modifier = Modifier.settingAnchor("ratings-in-files", segmentShape(1, 2)),
        subtitle = if (fileAccess) "Writes your star ratings into the files once" else needsAccess,
        subtitleMaxLines = 5,
        icon = Icons.Rounded.StarOutline,
        enabled = fileAccess,
        onClick = { ratings = true },
    )
    SettingsFooter("Tags in the files themselves survive a reinstall and show up in other music apps. Files keep their modified dates.")

    SettingsGroup("Moved songs")
    GroupRow(
        0, 1, "Relink moved songs",
        modifier = Modifier.settingAnchor("relink", segmentShape(0, 1)),
        subtitle = "Moves history, playlists and vibes over to songs found in another folder",
        subtitleMaxLines = 5,
        icon = Icons.Rounded.Link,
        onClick = {
            scope.launch {
                val moves = app.bobbee.music.data.Relink.find(graph.keeping.keptPaths(), library)
                if (moves.isEmpty()) actions.snack("Nothing to relink: everything kept matches a song here") else relink = moves
            }
        },
    )
    if (vibesOn) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { vibesOn = false },
            title = { Text("Save vibes in song files?") },
            text = {
                Text(
                    "Bobbee reads every song's MOOD tag once and adds what it finds as vibes, then writes each song's vibes " +
                        "into that tag (as \"chill; late-night\"). From then on, adding or removing a vibe changes the file too. " +
                        "Files keep their modified dates." +
                        if (fileAccess) "" else "\n\nWriting needs ${app.bobbee.music.data.TagWriter.accessName}, which is off.",
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { vibesOn = false; graph.fileTags.setVibesInFiles(true) }) { Text("Turn on") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { vibesOn = false }) { Text("Cancel") } },
        )
    }
    if (ratings) {
        val rated = graph.history.meta.value.values.count { it.rating > 0 }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { ratings = false },
            title = { Text("Save ratings into $rated ${if (rated == 1) "file" else "files"}?") },
            text = {
                Text(
                    when {
                        rated == 0 -> "You haven't rated any songs yet. Rate one from its menu or the player."
                        !fileAccess -> "Writing into files needs ${app.bobbee.music.data.TagWriter.accessNeeded}, which is off."
                        else -> "Each rated song's stars go into its rating tag: POPM for MP3, a 0–100 RATING for FLAC, Ogg and M4A. " +
                            "Files keep their modified dates. Bobbee doesn't change ratings in files again unless you do this again."
                    },
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = rated > 0 && fileAccess,
                    onClick = {
                        ratings = false
                        // The app's scope: leaving the screen mustn't stop it halfway through the files.
                        graph.scope.launch {
                            val (written, failed) = graph.fileTags.writeRatings()
                            actions.snack(
                                "Saved ratings into $written ${if (written == 1) "file" else "files"}" +
                                    if (failed > 0) ", $failed couldn't be written" else "",
                            )
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { ratings = false }) { Text("Cancel") } },
        )
    }
    relink?.let { moves ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { relink = null },
            title = { Text("Relink ${moves.size} ${if (moves.size == 1) "song" else "songs"}?") },
            text = {
                Text(
                    moves.entries.take(4).joinToString("\n\n") { (from, to) -> from.substringAfterLast('/') + "\n" + from.substringBeforeLast('/') + "  →  " + to.substringBeforeLast('/') } +
                        if (moves.size > 4) "\n\nand ${moves.size - 4} more" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    relink = null
                    graph.scope.launch {
                        graph.keeping.relink(moves)
                        actions.snack("Relinked ${moves.size} ${if (moves.size == 1) "song" else "songs"}")
                    }
                }) { Text("Relink") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { relink = null }) { Text("Cancel") } },
        )
    }
}

/** "Last backed up 3 days ago", or "Never backed up". */
fun lastBackup(at: Long): String =
    if (at <= 0L) "Never backed up"
    else "Last backed up " + android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
        .toString().replaceFirstChar { it.lowercase() }
