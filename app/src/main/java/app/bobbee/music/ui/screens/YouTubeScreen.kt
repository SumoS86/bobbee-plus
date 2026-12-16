@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.StatsRange
import app.bobbee.music.online.Online
import app.bobbee.music.online.OnlineSearch
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.Routes
import app.bobbee.music.ui.components.AccentButton
import app.bobbee.music.ui.components.BigTitleRow
import app.bobbee.music.ui.components.EmptyState
import app.bobbee.music.ui.components.TopBar
import app.bobbee.music.ui.components.TrackRow
import app.bobbee.music.ui.theme.LocalAppGraph
import app.bobbee.music.ui.components.miniPadding

/**
 * The optional YouTube page, a tab of its own while it's switched on in Settings › YouTube: search YouTube Music for
 * songs, then play them in Bobbee's player. Tapping a song plays it and queues the results after it; swiping adds it
 * to the queue, as in the library. If the page is switched off while it's in the back stack, it goes home.
 */
@Composable
fun YouTubeScreen() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val on = graph.settings.settings.collectAsStateWithLifecycle().value.pageYoutube
    LaunchedEffect(on) {
        if (!on) {
            app.bobbee.music.online.OnlineImport.close()
            actions.topLevel(Routes.Home)
        }
    }
    if (!on) return
    // A playlist being imported from a link: its dialog, through the phone turning.
    ImportPlaylistHost()
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val search by OnlineSearch.state.collectAsStateWithLifecycle()
    val saved by graph.online.saved.collectAsStateWithLifecycle()
    val playlists by graph.online.playlists.collectAsStateWithLifecycle()
    var query by rememberSaveable {
        mutableStateOf(
            when (val s = OnlineSearch.state.value) {
                is OnlineSearch.State.Results -> s.query
                is OnlineSearch.State.Loading -> s.query
                is OnlineSearch.State.Failed -> s.query
                OnlineSearch.State.Idle -> ""
            },
        )
    }
    fun run() {
        focus.clearFocus()
        OnlineSearch.search(query)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        BigTitleRow("YouTube") {
            app.bobbee.music.download.DownloadsButton() // Bobbee+
            FilledTonalButton(onClick = { actions.go(Routes.YouTubeHistory) }) {
                Icon(Icons.Rounded.History, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("History")
            }
        }
        Surface(
            color = cs.surfaceContainerHigh, shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(56.dp),
        ) {
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = cs.onSurfaceVariant)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { run() }),
                    modifier = Modifier.weight(1f).padding(start = 12.dp).semantics { contentDescription = "Search YouTube" },
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text("Songs and artists", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                        inner()
                    },
                )
                if (query.isNotEmpty()) {
                    IconButton(onClick = {
                        query = ""
                        OnlineSearch.clear()
                    }) { Icon(Icons.Rounded.Close, contentDescription = "Clear search") }
                }
            }
        }

        when (val s = search) {
            // Before a search: your playlists (newest first, as cards), then Saved. With neither, a few words on what
            // the page does come first, with the quiet "New ▾" under them.
            OnlineSearch.State.Idle -> if (saved.isEmpty() && playlists.isEmpty()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    EmptyState(
                        "Search YouTube for songs",
                        "They play in Bobbee+'s own player, with your queue, sound settings and lyrics. Swipe a song to queue it, " +
                            "or save it from its menu to keep it here. Playlists you make or import show here too.",
                    )
                    YouTubeNewMenu(small = true)
                }
            } else {
                Songs(saved, label = if (saved.isEmpty()) null else "Saved · ${saved.size}") {
                    if (playlists.isEmpty()) {
                        item(key = "new") { YouTubeNewMenu(small = true, Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp)) }
                    } else {
                        item(key = "playlists-title") {
                            Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                app.bobbee.music.ui.components.SectionLabel("Playlists · ${playlists.size}", Modifier.weight(1f))
                                YouTubeNewMenu(small = false)
                            }
                        }
                        item(key = "playlists") { YouTubePlaylistCards(playlists, Modifier.padding(top = 8.dp, bottom = 16.dp)) }
                    }
                }
            }
            is OnlineSearch.State.Loading -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator(Modifier.size(64.dp))
            }
            is OnlineSearch.State.Failed -> EmptyState(
                "Couldn't search YouTube",
                s.problem.message,
                action = if (s.problem.retry) {
                    { AccentButton(onClick = { OnlineSearch.search(s.query) }) { Text("Try again") } }
                } else null,
            )
            is OnlineSearch.State.Results -> if (s.items.isEmpty()) {
                EmptyState("Nothing found", "No songs for “${s.query}”.")
            } else {
                Songs(s.items, label = null)
            }
        }
    }
}

/**
 * A list of songs from the YouTube page, as rows like the library's: tap one to play it with the rest of the list after
 * it, swipe to queue it, and its menu (or a long press) to queue or save it.
 */
@Composable
private fun Songs(
    items: List<app.bobbee.music.online.OnlineItem>,
    label: String?,
    above: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {},
) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    LazyColumn(contentPadding = miniPadding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp)) {
        above()
        if (label != null) item(key = "label") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                app.bobbee.music.ui.components.SectionLabel(label, Modifier.weight(1f))
                app.bobbee.music.download.ListMenu("Saved", items) // Bobbee+
            }
        }
        itemsIndexed(items, key = { _, it -> it.videoId }) { i, item ->
            val track = Online.track(item)
            TrackRow(
                track = track,
                selectable = false,
                onMore = { actions.showTrack(track) },
                onClick = { graph.player.playOnline(items, i) },
            )
        }
    }
}

/** What's been heard from the YouTube page, by day or most played, as on History for your own music. */
@Composable
fun YouTubeHistoryScreen() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    LaunchedEffect(settings.pageYoutube) { if (!settings.pageYoutube) actions.topLevel(Routes.Home) }
    if (!settings.pageYoutube) return
    var tab by rememberSaveable { mutableStateOf(HistoryTab.Listens) }
    var range by rememberSaveable { mutableStateOf(StatsRange.Month) }
    val days by graph.online.days.collectAsStateWithLifecycle(null)
    val top by remember(range) { graph.online.top(range) }.collectAsStateWithLifecycle(null)

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("YouTube history", onBack = actions::back)
        HistoryTabs(tab) { tab = it }
        when (tab) {
            HistoryTab.Listens -> days?.let {
                if (it.isEmpty()) {
                    if (settings.youtubeHistory) EmptyState("No listens yet", "Songs you hear from the YouTube page are listed here, once you've heard enough of them.")
                    else EmptyState("History is off", "Turn on “Keep a YouTube history” in Settings › YouTube to list what you hear here.")
                } else {
                    Listens(it, selectable = false)
                }
            }
            HistoryTab.Top -> {
                RangeChips(range) { range = it }
                top?.let {
                    if (it.isEmpty()) EmptyState("Nothing here yet", "The songs you play most from the YouTube page show up here.")
                    else MostPlayed(it, range, selectable = false)
                }
            }
        }
    }
}
