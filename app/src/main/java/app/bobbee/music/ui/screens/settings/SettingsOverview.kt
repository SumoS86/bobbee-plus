@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.screens.settings

import app.bobbee.music.data.SettingsPage
import app.bobbee.music.data.SettingsRegistry
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.IndexerState
import app.bobbee.music.data.Library
import app.bobbee.music.data.ReplayGainMode
import app.bobbee.music.data.Settings
import app.bobbee.music.data.look
import app.bobbee.music.data.ThemeMode
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.components.BigTitle
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.components.RoundedField
import app.bobbee.music.ui.components.TopBar
import app.bobbee.music.ui.components.animatedCorner
import app.bobbee.music.ui.theme.LocalAppGraph
import java.text.NumberFormat
import app.bobbee.music.ui.components.miniPadding

/**
 * Settings: a search field and the "Changed" filter, then one row per category with what it's set to now.
 * Each row opens that category's page, titled the same as the row. About sits apart at the end.
 */
@Composable
fun SettingsOverview() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val context = LocalContext.current
    val s by graph.settings.settings.collectAsStateWithLifecycle()
    val library by graph.library.library.collectAsStateWithLifecycle()
    val indexer by graph.library.indexer.collectAsStateWithLifecycle()
    val avail = rememberAvailability()
    val open = rememberSettingOpener()
    val version = remember { appVersion(context) }
    // The text field is the heaviest thing on this screen to set up: it arrives a frame later, behind a look-alike.
    var fieldReady by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        fieldReady = true
    }
    var query by rememberSaveable { mutableStateOf("") }
    var changedOnly by rememberSaveable { mutableStateOf(false) }
    // Worked out off the main thread (usually already known from the warm-up), so opening Settings doesn't wait for it.
    val changed by androidx.compose.runtime.produceState(SettingsRegistry.knownChangedIds(s) ?: emptySet(), s) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { SettingsRegistry.changedIds(s) }
    }
    val searching = query.isNotBlank() || changedOnly
    val results = remember(query, changedOnly, changed) {
        val found = if (query.isBlank()) SettingsRegistry.entries else SettingsRegistry.search(query)
        if (changedOnly) found.filter { it.id in changed } else found
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("", onBack = actions::back)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(miniPadding(orNavBar = true)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                BigTitle("Settings")
                Spacer(Modifier.height(16.dp))
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (fieldReady || query.isNotEmpty()) {
                            RoundedField(
                                query, { query = it },
                                modifier = Modifier.weight(1f),
                                placeholder = "Search settings",
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            )
                        } else {
                            SearchLookAlike(Modifier.weight(1f))
                        }
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, contentDescription = "Clear search") }
                        }
                    }
                    Row(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
                        FilterChip(
                            selected = changedOnly,
                            onClick = { changedOnly = !changedOnly },
                            enabled = changed.isNotEmpty() || changedOnly,
                            label = { Text(if (changed.isEmpty()) "Changed" else "Changed · ${changed.size}") },
                            leadingIcon = if (changedOnly) {
                                { Icon(Icons.Rounded.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
                            } else null,
                            shape = animatedCorner(changedOnly),
                        )
                    }

                    if (!searching) {
                        val pages = SettingsPage.categories
                        pages.forEachIndexed { i, p ->
                            GroupRow(
                                i, pages.size, p.title,
                                subtitle = overviewStatus(p, s, library, indexer),
                                leading = { CategoryTile(p) },
                                trailing = if (p == SettingsPage.Library && indexer.scanning) {
                                    { LoadingIndicator(Modifier.size(36.dp)) }
                                } else null,
                                onClick = { actions.go(p.route) },
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        GroupRow(
                            0, 1, SettingsPage.About.title,
                            subtitle = "Bobbee+ $version · privacy and licences",
                            leading = { CategoryTile(SettingsPage.About) },
                            onClick = { actions.go(SettingsPage.About.route) },
                        )
                    } else if (results.isEmpty()) {
                        Text(
                            if (changedOnly && query.isBlank()) "Everything is at its default." else "No settings match “${query.trim()}”.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                        )
                    } else {
                        // Grouped by where they live, best match first.
                        results.groupBy { it.page }.entries.forEachIndexed { g, (page, list) ->
                            SettingsGroup(page.trail(null), first = g == 0)
                            list.forEachIndexed { i, e ->
                                val reason = e.unavailable(avail)
                                GroupRow(
                                    i, list.size, e.title,
                                    subtitle = reason ?: listOfNotNull(e.group, if (e.id in changed) "Changed" else null).joinToString(" · ").ifEmpty { null },
                                    leading = { CategoryTile(e.page, size = 40) },
                                    enabled = reason == null,
                                    onClick = { open(e) },
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

/** A category's row on the overview says what it's set to now, in a few words. */
internal fun overviewStatus(page: SettingsPage, s: Settings, library: Library, indexer: IndexerState): String = when (page) {
    SettingsPage.Appearance -> listOfNotNull(
        app.bobbee.music.data.LookPresets.modeOf(s.look).label,
        "${s.colorSource.label} colours",
        when (s.themeMode) {
            ThemeMode.System -> "System theme"
            ThemeMode.Light -> "Light"
            ThemeMode.Dark -> "Dark"
        },
    ).joinToString(" · ")
    SettingsPage.Playback -> {
        val n = s.fadeBetweenSeconds
        val fades = when {
            n > 0 && s.crossfade -> "Crossfade $n s"
            n > 0 -> "Fade $n s between songs"
            s.fadePlayPause -> "Fade on play and pause"
            else -> "No fades"
        }
        fades + if (s.replayGain != ReplayGainMode.Off) " · ReplayGain: ${s.replayGain.label.lowercase()}" else ""
    }
    SettingsPage.Backup -> lastBackup(s.lastBackupAt)
    SettingsPage.Player -> listOfNotNull(
        s.playerLayout.label,
        // Full-bleed has its own background, so the choice only shows for Immersive.
        "${s.playerBackground.label} background".takeIf { s.playerLayout == app.bobbee.music.data.PlayerLayout.Immersive },
        "${s.playerSeekbar.label} seekbar",
        if (s.playerButtons.isEmpty()) "no buttons" else "${s.playerButtons.size} ${if (s.playerButtons.size == 1) "button" else "buttons"}",
    ).joinToString(" · ")
    SettingsPage.Lyrics -> if (s.lyricsOnline) "Online lookup on" else "Online lookup off"
    SettingsPage.YouTube -> if (s.pageYoutube) "Page on · ${s.youtubeQuality.label} audio" else "Page off"
    SettingsPage.Downloads -> app.bobbee.music.download.Plus.status() // Bobbee+
    SettingsPage.Library -> {
        val songs = if (indexer.scanning) "Indexing" else "${NumberFormat.getIntegerInstance().format(library.tracks.size)} songs"
        when (val n = s.excludedFolders.size) {
            0 -> songs
            1 -> "$songs · 1 folder left out"
            else -> "$songs · $n folders left out"
        }
    }
    SettingsPage.Gestures -> "Vibration ${vibrationLabel(s.hapticStrength.toFloat()).lowercase()} · ${swipesSummary(s.swipeRight, s.swipeLeft)}"
    else -> ""
}

/** Looks like the empty search field, for the first frame (see `fieldReady`). */
@Composable
private fun SearchLookAlike(modifier: Modifier) {
    androidx.compose.foundation.layout.Box(
        modifier
            .height(androidx.compose.material3.TextFieldDefaults.MinHeight)
            .searchPill(),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            "Search settings",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun Modifier.searchPill(): Modifier =
    background(MaterialTheme.colorScheme.surfaceContainerHighest, androidx.compose.foundation.shape.RoundedCornerShape(28.dp))
