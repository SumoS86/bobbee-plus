package app.bobbee.music.ui

import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import app.bobbee.music.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

object Routes {
    const val Home = "home"
    const val Library = "library"
    const val History = "history"
    /** The optional YouTube page: only reachable while it's switched on in Settings. */
    const val YouTube = "youtube"
    /** What's been heard from the YouTube page; like it, only reachable while it's switched on. */
    const val YouTubeHistory = "youtube/history"
    /** One of the YouTube page's playlists (kept on the phone); like the page, only reachable while it's on. */
    const val YouTubePlaylist = "youtube/playlist/{id}"
    fun youTubePlaylist(id: Long) = "youtube/playlist/$id"
    const val Playlists = "playlists"
    const val Liked = "liked"
    const val Vibe = "vibe/{name}"
    const val Search = "search"
    /** The settings overview; each category page has its own route, see [app.bobbee.music.data.SettingsPage]. */
    const val Settings = "settings"
    const val ScanFolders = "settings/folders"
    const val Album = "album/{id}"
    const val Artist = "artist/{name}"
    const val Genre = "genre/{name}"
    const val Playlist = "playlist/{id}"
    const val Smart = "smart/{id}"
    /** Making (id 0) or changing a smart playlist. */
    const val SmartEdit = "smart-edit/{id}"
    const val Folder = "folder?path={path}"
    const val Tags = "tags?path={path}"
    const val TagsBatch = "tags/batch"
    /** About › Open-source libraries, and one licence's full text (a file in assets/licenses). */
    /** Your listening: stats for a week, month, year or all time. */
    const val Stats = "stats"
    /** A year's Recap, as a story to swipe through. */
    const val Recap = "recap/{year}"
    const val Licences = "settings/about/licences"
    const val LicenceText = "settings/about/licences/{file}"

    val topLevel = setOf(Home, Library, Playlists, History, YouTube)
    val noMiniPlayer = setOf(Tags, TagsBatch, SmartEdit, Recap)
}

/**
 * Navigation, the track sheet and snackbars, shared with every screen.
 * [beforeNavigate] runs before any navigation (it shrinks the player back to the mini player), and [onBack]
 * replaces going back, for screens shown inside the player.
 */
class UiActions(
    val nav: NavHostController,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
    private val openSheet: (Track, Boolean) -> Unit,
    private val beforeNavigate: () -> Unit = {},
    private val onBack: (() -> Unit)? = null,
) {
    fun back() { onBack?.invoke() ?: nav.popBackStack() }

    /**
     * Goes back, but only while the screen with back-stack entry [entryId] is the one showing: work that finishes after
     * it's been left mustn't pop another, even another copy of the same screen.
     */
    fun backFrom(entryId: String?) {
        if (entryId != null && nav.currentBackStackEntry?.id == entryId) back()
    }

    /** The same actions, but going back runs [onBack] instead. */
    fun withBack(onBack: () -> Unit) = UiActions(nav, snackbar, scope, openSheet, beforeNavigate, onBack)

    /** Opens the track sheet; [fromPlayer] when it's the full player's ⋮, which adds the player's own options. */
    fun showTrack(track: Track, fromPlayer: Boolean = false) = openSheet(track, fromPlayer)

    fun go(route: String) {
        beforeNavigate()
        nav.navigate(route) { launchSingleTop = true }
    }
    fun topLevel(route: String) {
        beforeNavigate()
        nav.navigate(route) {
            popUpTo(Routes.Home) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    fun album(id: Long) = go("album/$id")
    fun artist(name: String) = go("artist/${Uri.encode(name)}")
    fun genre(name: String) = go("genre/${Uri.encode(name)}")
    fun playlist(id: Long) = go("playlist/$id")
    fun smart(id: Long) = go("smart/$id")
    fun smartEdit(id: Long = 0) = go("smart-edit/$id")
    fun vibe(name: String) = go("vibe/${Uri.encode(name)}")
    fun folder(path: String) = go("folder?path=${Uri.encode(path)}")
    fun tags(path: String) = go("tags?path=${Uri.encode(path)}")

    /** Opens a settings page, scrolled to and highlighting the setting [focus] (an id from the settings registry). */
    fun settings(page: app.bobbee.music.data.SettingsPage, focus: String? = null) =
        go(page.route + (focus?.let { "?focus=" + Uri.encode(it) } ?: ""))

    /** Edits the tags of the files in [app.bobbee.music.ui.components.BatchTargets] at once. */
    fun tagsBatch() = go(Routes.TagsBatch)

    /** [long] keeps it up for about ten seconds instead of four, for an Undo after something removed. */
    fun snack(message: String, action: String? = null, long: Boolean = false, onAction: () -> Unit = {}) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(
                message, actionLabel = action, withDismissAction = action == null || long,
                duration = if (long) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed) onAction()
        }
    }
}

val LocalActions = staticCompositionLocalOf<UiActions> { error("UiActions not provided") }
