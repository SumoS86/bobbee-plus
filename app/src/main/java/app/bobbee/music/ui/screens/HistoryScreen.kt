@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.HistorySources
import app.bobbee.music.data.StatsRange
import app.bobbee.music.data.formatLongDuration
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.components.Artwork
import app.bobbee.music.ui.components.BigTitleRow
import app.bobbee.music.ui.components.ConnectedChoice
import app.bobbee.music.ui.components.EmptyState
import app.bobbee.music.ui.components.PolygonShape
import app.bobbee.music.ui.components.TrackRow
import app.bobbee.music.ui.theme.LocalAppGraph
import app.bobbee.music.ui.theme.velvet
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import app.bobbee.music.ui.components.miniPadding

internal enum class HistoryTab(val label: String) { Listens("Listens"), Top("Most played") }

@Composable
fun HistoryScreen() {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    var tab by rememberSaveable { mutableStateOf(HistoryTab.Listens) }
    var range by rememberSaveable { mutableStateOf(StatsRange.Month) }
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    // YouTube listens (counted when Settings › YouTube › Count plays in History is on) show only while the page is on,
    // with two tags to choose whose history shows; with none, there's nothing to choose.
    val hasYoutube by graph.history.hasYoutubeListens.collectAsStateWithLifecycle(false)
    val tags = settings.pageYoutube && hasYoutube
    val sources = if (tags) settings.historySources else HistorySources.YourMusic
    val days by remember(sources) { graph.history.days(sources) }.collectAsState(initial = emptyList())
    val top by remember(range, sources) { graph.history.top(range, sources = sources) }.collectAsState(initial = emptyList())

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Spacer(Modifier.height(16.dp))
        BigTitleRow("History") {
            androidx.compose.material3.FilledTonalButton(onClick = { actions.go(app.bobbee.music.ui.Routes.Stats) }) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Insights, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Stats")
            }
        }
        HistoryTabs(tab) { tab = it }
        if (tags) {
            SourceChips(sources) { s -> graph.settings.update { it.copy(historySources = s) } }
            Spacer(Modifier.height(if (tab == HistoryTab.Top) 8.dp else 4.dp))
        }
        when (tab) {
            HistoryTab.Listens -> {
                if (days.isEmpty()) {
                    EmptyState("No listens yet", "A listen is counted once you've heard enough of a track. You can change how much in Settings.")
                } else {
                    Listens(days, youtubeTag = tags)
                }
            }
            HistoryTab.Top -> {
                RangeChips(range) { range = it }
                if (top.isEmpty()) {
                    EmptyState("Nothing here yet", "Play some music and your most played tracks show up here.")
                } else {
                    MostPlayed(top, range, youtubeTag = tags)
                }
            }
        }
    }
}

@Composable
internal fun HistoryTabs(tab: HistoryTab, onSelect: (HistoryTab) -> Unit) {
    ConnectedChoice(
        options = HistoryTab.entries.toList(), selected = tab, label = { it.label }, onSelect = onSelect,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/**
 * History's two tags, "Your music" and "YouTube": each turns its listens on or off, and one always stays on (turning
 * off the last one turns the other on, see [HistorySources]).
 */
@Composable
private fun SourceChips(sources: HistorySources, onChange: (HistorySources) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = sources.yourMusic, onClick = { onChange(sources.toggleYourMusic()) }, label = { Text("Your music") },
            shape = app.bobbee.music.ui.components.animatedCorner(sources.yourMusic),
        )
        FilterChip(
            selected = sources.youtube, onClick = { onChange(sources.toggleYoutube()) }, label = { Text("YouTube") },
            shape = app.bobbee.music.ui.components.animatedCorner(sources.youtube),
        )
    }
}

@Composable
internal fun RangeChips(range: StatsRange, onSelect: (StatsRange) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatsRange.entries.forEach { r ->
            FilterChip(selected = range == r, onClick = { onSelect(r) }, label = { Text(r.label) }, shape = app.bobbee.music.ui.components.animatedCorner(range == r))
        }
    }
}

/**
 * What's been heard, by day, newest first; tapping a song plays its day. [selectable]: whether songs can be picked (files
 * can; songs from the YouTube page never can). [youtubeTag] adds "YouTube" to those songs' line, where they sit among
 * your own music's.
 */
@Composable
internal fun Listens(days: List<app.bobbee.music.data.DayGroup>, selectable: Boolean = true, youtubeTag: Boolean = false) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val cs = MaterialTheme.colorScheme
    val timeFmt = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    val dayFmt = remember { DateTimeFormatter.ofPattern("EEEE d MMMM") }
    LazyColumn(contentPadding = miniPadding(start = 8.dp, end = 8.dp, bottom = 24.dp)) {
        days.forEach { g ->
            item(key = "d" + g.day) {
                val today = LocalDate.now()
                val label = when (g.day) {
                    today -> "Today"
                    today.minusDays(1) -> "Yesterday"
                    else -> g.day.format(dayFmt)
                }
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                    Text(
                        "${if (g.listens.size == 1) "1 listen" else "${g.listens.size} listens"} · ${formatLongDuration(g.listens.sumOf { it.track.durationMs })}",
                        style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                    )
                }
            }
            items(g.listens, key = { "l" + it.id }) { l ->
                val time = java.time.Instant.ofEpochMilli(l.timestamp).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
                val online = app.bobbee.music.online.Online.isOnline(l.track.path)
                TrackRow(
                    track = l.track,
                    selectable = selectable && !online,
                    modifier = Modifier.animateItem(),
                    subtitle = listOfNotNull(l.track.artist, "YouTube".takeIf { online && youtubeTag }, time.format(timeFmt)).joinToString(" · "),
                    onMore = { actions.showTrack(l.track) },
                ) { graph.player.playTracks(g.listens.map { it.track }, g.listens.indexOf(l)) }
            }
        }
    }
}

/**
 * The most played songs of [range], the first of them large; tapping one plays the list from it. [selectable] and
 * [youtubeTag] as for [Listens].
 */
@Composable
internal fun MostPlayed(top: List<app.bobbee.music.data.RankedTrack>, range: StatsRange, selectable: Boolean = true, youtubeTag: Boolean = false) {
    val graph = LocalAppGraph.current
    val actions = LocalActions.current
    val cs = MaterialTheme.colorScheme
    LazyColumn(contentPadding = miniPadding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 24.dp)) {
        val first = top.first()
        item(key = "hero") {
            Surface(
                color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, shape = app.bobbee.music.ui.theme.corners(28.dp),
                onClick = { graph.player.playTracks(top.map { it.track }) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Row(Modifier.velvet(1.3f).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Artwork(first.track, Modifier.size(88.dp), PolygonShape(MaterialShapes.Cookie9Sided))
                    }
                    Column(Modifier.weight(1f)) {
                        Text("#1 · ${range.label.lowercase()}", style = MaterialTheme.typography.labelLarge)
                        Text(first.track.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val firstOnline = youtubeTag && app.bobbee.music.online.Online.isOnline(first.track.path)
                        Text(
                            if (firstOnline) "${first.track.artist} · YouTube" else first.track.artist,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${first.count}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight(800))
                        Text(if (first.count == 1) "play" else "plays", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        items(top.drop(1), key = { "r" + it.track.path }) { r ->
            val rank = top.indexOf(r) + 1
            val online = app.bobbee.music.online.Online.isOnline(r.track.path)
            TrackRow(
                track = r.track,
                selectable = selectable && !online,
                modifier = Modifier.animateItem(),
                leadingNumber = "$rank",
                subtitle = listOfNotNull(r.track.artist, "YouTube".takeIf { online && youtubeTag }, if (r.count == 1) "1 play" else "${r.count} plays").joinToString(" · "),
                onMore = { actions.showTrack(r.track) },
            ) { graph.player.playTracks(top.map { it.track }, rank - 1) }
        }
    }
}
