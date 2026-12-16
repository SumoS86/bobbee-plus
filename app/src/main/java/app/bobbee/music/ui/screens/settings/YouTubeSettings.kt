@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.OnlineQuality
import app.bobbee.music.data.Settings
import app.bobbee.music.data.SettingsPage
import app.bobbee.music.ui.components.ConnectedChoice
import app.bobbee.music.ui.theme.LocalAppGraph

/**
 * The optional YouTube page: one switch, and the page's own options only while it's on. Turning it on the first time
 * explains what it sends and that it's unofficial; turning it off needs no question, and leaves nothing running.
 */
@Composable
fun YouTubeSettings(focus: String?) {
    val graph = LocalAppGraph.current
    val s by graph.settings.settings.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    fun edit(block: (Settings) -> Settings) = graph.settings.update(block)
    var asking by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val played by graph.online.days.collectAsStateWithLifecycle(emptyList())

    SettingsScaffold(SettingsPage.YouTube.title, focus) {
        SettingsGroup("Page", first = true)
        SwitchRow(
            0, 1, "youtube-page", "YouTube page",
            if (s.pageYoutube) "A YouTube tab to search for songs and play them in Bobbee+'s player"
            else "Off: nothing of it runs and nothing goes online for it",
            Icons.Rounded.Public, s.pageYoutube,
        ) { on ->
            when {
                !on -> edit { it.copy(pageYoutube = false) }
                s.youtubeNoticeSeen -> edit { it.copy(pageYoutube = true) }
                else -> asking = true
            }
        }
        SettingsFooter(
            "Unofficial: Bobbee+ isn't affiliated with or endorsed by YouTube. It finds songs the way a web page would, " +
                "so it can stop working when YouTube changes something, until Bobbee+ is updated.",
        )

        if (s.pageYoutube) {
            SettingsGroup("Playback")
            Block(0, 1, "youtube-quality") {
                Text("Audio quality", style = MaterialTheme.typography.bodyLarge)
                Text(
                    when (s.youtubeQuality) {
                        OnlineQuality.Best -> "The best audio each song has"
                        OnlineQuality.Standard -> "A middle quality, a little lighter on data"
                        OnlineQuality.DataSaver -> "The smallest stream each song has, for mobile data"
                    },
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                )
                ConnectedChoice(OnlineQuality.entries, s.youtubeQuality, { it.label }, { v -> edit { it.copy(youtubeQuality = v) } }, Modifier.fillMaxWidth(), fitLabels = true)
            }

            SettingsGroup("History")
            SwitchRow(
                0, 3, "youtube-history", "Keep a YouTube history",
                "What you hear from the YouTube page, by day, on a page of its own. It stays on this phone",
                Icons.Rounded.History, s.youtubeHistory,
            ) { on -> edit { it.copy(youtubeHistory = on) } }
            LinkRow(
                1, 3, null, "Clear YouTube history", if (played.isEmpty()) "Nothing in it" else null,
                Icons.Rounded.DeleteSweep, enabled = played.isNotEmpty(),
            ) { clearing = true }
            SwitchRow(
                2, 3, "youtube-count-plays", "Count plays in History",
                "Songs from the YouTube page show in History and Most played too, with a tag to show or hide them",
                Icons.Rounded.Insights, s.youtubeCountPlays,
                alsoIds = listOf("history-sources"),
            ) { on -> edit { it.copy(youtubeCountPlays = on) } }
        }
    }

    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("Clear YouTube history?") },
            text = { Text("Everything in the YouTube page's history is forgotten. Saved songs, the queue and your own music's history stay.") },
            confirmButton = {
                TextButton(onClick = {
                    clearing = false
                    graph.online.clearHistory()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } },
        )
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Turn on the YouTube page?") },
            text = {
                Text(
                    "While it's on, what you search for and the videos you play are sent to YouTube and Google, along with " +
                        "your phone's internet address, the same as visiting the site.\n\n" +
                        "Bobbee+ isn't affiliated with or endorsed by YouTube. It can stop working when YouTube changes " +
                        "something, until Bobbee+ is updated.\n\n" +
                        "You can turn it off here at any time.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    edit { it.copy(pageYoutube = true, youtubeNoticeSeen = true) }
                }) { Text("Turn on") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Not now") } },
        )
    }
}
