package app.bobbee.music.ui.screens.settings

import app.bobbee.music.data.SettingsPage
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.bobbee.music.ui.LocalActions
import app.bobbee.music.ui.components.GroupRow
import app.bobbee.music.ui.theme.LocalAppGraph

@Composable
fun AboutSettings(focus: String?) {
    val context = LocalContext.current
    val actions = LocalActions.current
    val s by LocalAppGraph.current.settings.settings.collectAsStateWithLifecycle()
    val version = remember { appVersion(context) }

    SettingsScaffold(SettingsPage.About.title, focus) {
        GroupRow(0, 1, "Bobbee+ $version", subtitle = "A music player for the songs stored on this phone", icon = Icons.Rounded.MusicNote, role = null, subtitleMaxLines = 5)

        SettingsGroup("Privacy")
        GroupRow(
            0, 2, "On this phone",
            subtitle = "Listens, favourites, playlists and settings never leave it",
            subtitleMaxLines = 5,
            icon = Icons.Rounded.PhoneAndroid, role = null,
        )
        GroupRow(
            1, 2, "Online",
            subtitle = listOf(
                if (s.lyricsOnline) "Lyrics lookup on LRCLIB is on" else "Lyrics lookup is off",
                if (s.pageYoutube) "The YouTube page is on" else "The YouTube page is off",
            ).joinToString(". "),
            subtitleMaxLines = 5,
            icon = Icons.Rounded.Language,
            onClick = { actions.go(SettingsPage.Lyrics.route + "?focus=lyrics-online") },
        )
        SettingsFooter(
            "Bobbee+ has no account, no ads and no tracking. It goes online only for lyrics, the YouTube page and " +
                "downloads. While Fetch lyrics online is on, it looks lyrics up on LRCLIB, automatically or when you search " +
                "from the lyrics screen, and sends a song's title, artist, album and length, or what you type. " +
                if (s.pageYoutube) {
                    "The YouTube page is on, so what you search for there and the videos you play or download from it are " +
                        "fetched from YouTube and Google, which see your phone's internet address. "
                } else {
                    "The YouTube page is off, so nothing goes to YouTube, apart from downloads you started before turning it off. "
                } +
                "A download also fetches the song's cover, and its lyrics from LRCLIB while Add lyrics from LRCLIB is on. " +
                "Nothing about the rest of your library is sent. Backups go only where you save them.",
        )

        SettingsGroup("Licences")
        LinkRow(0, 2, null, "Google Sans Flex", "The app's font, under the SIL Open Font License", Icons.Rounded.FontDownload) {
            actions.go(licenceRoute("GoogleSansFlex-OFL.txt"))
        }
        LinkRow(1, 2, null, "Open-source libraries", "Bobbee is built on these, each under its own licence", Icons.Rounded.Code) {
            actions.go(app.bobbee.music.ui.Routes.Licences)
        }
        SettingsFooter(
            "AndroidX and Jetpack Compose, Media3, Room, DataStore, Coil and Reorderable (Apache 2.0); TagLib and jaudiotagger " +
                "(LGPL 2.1); Material Color Utilities (MIT); Protocol Buffers (BSD 3-Clause). For the YouTube page: NewPipe " +
                "Extractor (GPL 3.0), Rhino (MPL 2.0) and jsoup (MIT).",
        )
    }
}
