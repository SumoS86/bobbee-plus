@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui.screens.settings

import app.bobbee.music.data.SettingsPage
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.data.EmbeddedLyricsMode
import app.bobbee.music.ui.components.ConnectedChoice
import app.bobbee.music.ui.theme.LocalAppGraph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LyricsSettings(focus: String?) {
    val graph = LocalAppGraph.current
    val s by graph.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    // The player looks again once the change is saved.
    fun reload() = scope.launch { delay(300); graph.player.reloadLyrics() }

    SettingsScaffold(SettingsPage.Lyrics.title, focus) {
        SettingsGroup("Look", first = true)
        Block(0, 4, "lyrics-size") {
            Text("Text size", style = MaterialTheme.typography.bodyLarge)
            ConnectedChoice(app.bobbee.music.data.LyricsSize.entries, s.lyricsSize, { it.label }, { v ->
                graph.settings.update { it.copy(lyricsSize = v) }
            }, Modifier.fillMaxWidth())
        }
        Block(1, 4, "lyrics-background") {
            Text("Background", style = MaterialTheme.typography.bodyLarge)
            Text(
                when (s.lyricsBackground) {
                    app.bobbee.music.data.LyricsBackground.Artwork -> "The song's artwork, softly blurred, in its own colours."
                    app.bobbee.music.data.LyricsBackground.Plain -> "The theme's colour, with no artwork."
                },
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            )
            ConnectedChoice(app.bobbee.music.data.LyricsBackground.entries, s.lyricsBackground, { it.label }, { v ->
                graph.settings.update { it.copy(lyricsBackground = v) }
            }, Modifier.fillMaxWidth())
        }
        SwitchRow(
            2, 4, "lyrics-dynamic", "Dynamic lyrics",
            if (s.lyricsDynamic) "The line being sung fills in as it's sung. Turning this off saves battery"
            else "The line being sung lights up whole, which saves battery",
            Icons.Rounded.Lyrics, s.lyricsDynamic,
        ) { on ->
            graph.settings.update { it.copy(lyricsDynamic = on) }
        }
        SwitchRow(
            3, 4, "lyrics-romanise", "Romanised lyrics",
            "A reading in Latin letters under lines in other scripts, such as Korean, Russian or Chinese. Japanese lines with kanji are left as they are",
            Icons.Rounded.Translate, s.lyricsRomanise,
        ) { on ->
            graph.settings.update { it.copy(lyricsRomanise = on) }
            reload()
        }

        SettingsGroup("Online")
        SwitchRow(
            0, 1, "lyrics-online", "Fetch lyrics online",
            if (s.lyricsOnline) "On: songs without lyrics are looked up on LRCLIB" else "Off: the lyrics screen looks nothing up online",
            Icons.Rounded.Language, s.lyricsOnline,
        ) { on ->
            graph.settings.update { it.copy(lyricsOnline = on) }
            reload()
        }
        SettingsFooter(
            "When a song has no lyrics, Bobbee can look them up on LRCLIB (lrclib.net), a free, open lyrics database. " +
                "Only the song's title, artist, album and length are sent, or what you type when you search from the lyrics " +
                "screen. With this off, the lyrics screen never looks anything up. Downloads add lyrics under their own " +
                "setting, in Settings › Downloads.",
        )

        SettingsGroup("On this phone")
        Block(0, 1, "lyrics-tags") {
            Text("Lyrics in the song's tags", style = MaterialTheme.typography.bodyLarge)
            Text(
                when (s.embeddedLyrics) {
                    EmbeddedLyricsMode.Off -> "Ignored. Lyrics come from .lrc files, your own, or online."
                    EmbeddedLyricsMode.OnlySynced -> "Used first when they're timed; plain ones only if nothing better is found."
                    EmbeddedLyricsMode.Always -> "Always used first, timed or not."
                },
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            )
            ConnectedChoice(EmbeddedLyricsMode.entries, s.embeddedLyrics, { it.label }, { mode ->
                graph.settings.update { it.copy(embeddedLyrics = mode) }
                reload()
            }, Modifier.fillMaxWidth())
        }
        SettingsFooter("Lyrics you paste in or pick from a search always come first. A .lrc file with the same name next to the song is used when the tags have no timed lyrics.")
    }
}
