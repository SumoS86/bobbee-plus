@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.bobbee.music.ui

import androidx.lifecycle.viewModelScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.scaleOut
import app.bobbee.music.ui.components.Motion
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.util.lerp
import app.bobbee.music.ui.components.LocalPlayerPanel
import app.bobbee.music.ui.components.MiniHeight
import app.bobbee.music.ui.components.PlayerPanel
import app.bobbee.music.ui.components.PlayerPanelState
import kotlin.math.roundToInt
import app.bobbee.music.ui.screens.LikedScreen
import app.bobbee.music.ui.screens.PlaylistsScreen
import app.bobbee.music.ui.screens.VibeScreen
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.bobbee.music.data.Track
import app.bobbee.music.ui.screens.AlbumScreen
import app.bobbee.music.ui.screens.ArtistScreen
import app.bobbee.music.ui.screens.FolderScreen
import app.bobbee.music.ui.screens.HistoryScreen
import app.bobbee.music.ui.screens.HomeScreen
import app.bobbee.music.ui.screens.LibraryScreen
import app.bobbee.music.ui.screens.PlaylistScreen
import app.bobbee.music.ui.screens.SearchScreen
import app.bobbee.music.ui.screens.TagEditorScreen
import app.bobbee.music.ui.screens.TrackSheet

private data class Dest(val route: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

/** The YouTube page's tab, only while the page is switched on (see [tabs]). */
private val youtubeDest = Dest(Routes.YouTube, "YouTube", Icons.Outlined.Public, Icons.Rounded.Public)

/** The bottom bar: the four pages, and the YouTube page as a fifth only while it's on. */
private fun tabs(youtube: Boolean) = if (youtube) destinations + youtubeDest else destinations

private val destinations = listOf(
    Dest(Routes.Home, "Home", Icons.Outlined.Home, Icons.Rounded.Home),
    Dest(Routes.Library, "Library", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    Dest(Routes.Playlists, "Playlists", Icons.AutoMirrored.Outlined.QueueMusic, Icons.AutoMirrored.Rounded.QueueMusic),
    Dest(Routes.History, "History", Icons.Outlined.History, Icons.Rounded.History),
)

/** The snackbar and the coroutines showing it, kept while the activity is made again (the phone turning). */
class Snacks : androidx.lifecycle.ViewModel() {
    val host = SnackbarHostState()
    val scope: kotlinx.coroutines.CoroutineScope get() = viewModelScope
}

@Composable
fun BobbeeRoot() {
    val nav = rememberNavController()
    // Snackbars outlive the screen being made again (turning the phone), so an Undo on one still works afterwards.
    val snacks = androidx.lifecycle.viewmodel.compose.viewModel<Snacks>()
    val snackbar = snacks.host
    val scope = rememberCoroutineScope()
    // Whether the full player was open, kept across rotation and other activity re-creations, so turning the phone
    // doesn't drop you back to the mini player.
    var playerWasOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val panel = remember {
        PlayerPanelState(scope).also { p -> if (playerWasOpen) scope.launch { p.open.snapTo(1f) } }
    }
    androidx.compose.runtime.LaunchedEffect(panel) {
        androidx.compose.runtime.snapshotFlow { panel.open.value >= 0.999f }.collect { playerWasOpen = it }
    }
    val selection = remember { app.bobbee.music.ui.components.TrackSelection() }
    // The track sheet's song, and whether it was opened from the full player.
    var sheetTrack by remember { mutableStateOf<Pair<Track, Boolean>?>(null) }
    // Going anywhere shrinks the player back to the mini player first.
    val actions = remember(nav) {
        UiActions(nav, snackbar, snacks.scope, openSheet = { t, fromPlayer -> sheetTrack = t to fromPlayer }, beforeNavigate = { if (panel.isOpen) panel.collapse() })
    }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val showNav = route in Routes.topLevel
    val miniHidden by app.bobbee.music.ui.theme.LocalAppGraph.current.player.miniHidden.collectAsStateWithLifecycle()
    val showMini = route != null && route !in Routes.noMiniPlayer && !miniHidden
    // Where the mini player sits (the space kept for it above the navigation bar), and the top of that bottom area.
    var slot by remember { mutableStateOf<Rect?>(null) }
    var bottomTop by remember { mutableFloatStateOf(Float.NaN) }

    // Every vibration in the app, at the strength chosen in Settings.
    val graph = app.bobbee.music.ui.theme.LocalAppGraph.current
    // The YouTube page's tab shows only while the page is switched on in Settings.
    val youtube = graph.settings.settings.collectAsStateWithLifecycle().value.pageYoutube
    // A song from it that couldn't play: one line saying why, and a way on (try again, or skip it if that can't help).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        graph.player.onlineProblems.collect { p ->
            if (p.retry) actions.snack(p.message, "Retry", long = true) { graph.player.retry() }
            else actions.snack(p.message, "Skip", long = true) { graph.player.skipProblem() }
        }
    }
    // After opening a file or playlist from another app: what happened, and "Save" for a playlist.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        graph.incoming.notes.collect { n ->
            val list = n.playlist
            if (list == null) actions.snack(n.message, long = true)
            else actions.snack(n.message, "Save as playlist", long = true) {
                graph.incoming.save(list)
                actions.snack("Saved as “${list.first}”")
            }
        }
    }
    // Deleting songs: Android's own confirmation (or Bobbee's, see DeleteQuestion), launched from here so it outlives
    // the sheet that asked.
    var deleting by remember { androidx.compose.runtime.mutableStateOf<app.bobbee.music.playback.Deletion.Request?>(null) }
    val confirmDelete = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        deleting?.let { graph.deletion.answered(it, result.resultCode == android.app.Activity.RESULT_OK) }
        deleting = null
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        graph.deletion.requests.collect { r ->
            deleting = r
            confirmDelete.launch(androidx.activity.result.IntentSenderRequest.Builder(r.sender).build())
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { graph.deletion.done.collect { actions.snack(it) } }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        graph.fileTags.failed.collectLatest {
            // The song's sheet, where vibes are added, would cover it.
            androidx.compose.runtime.snapshotFlow { sheetTrack }.first { open -> open == null }
            actions.snack(it, long = true)
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { graph.player.cantPlay.collect { actions.snack("Couldn't play “$it”") } }
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptics = remember { app.bobbee.music.ui.components.BobbeeHaptics(context) { graph.settings.settings.value.hapticStrength / 100f } }

    // The clock the small playing motions (the mini artwork's turn, its glow, the playing bars) step together on.
    app.bobbee.music.ui.components.AmbientClock.Run()
    // Once the first frame is up, get Settings ready in the background, so its first open is as smooth as the rest.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { app.bobbee.music.ui.screens.settings.warmUpSettings(context.applicationContext, graph.settings.settings.value) }
        }
    }

    val nowPlaying = graph.player.mark.collectAsStateWithLifecycle()
    // How much of the bottom of the screens the mini player's slot covers, for their lists to leave clear at the end.
    val miniClear = remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    CompositionLocalProvider(
        app.bobbee.music.ui.components.LocalMiniClearance provides miniClear,
        app.bobbee.music.ui.components.LocalNowPlaying provides nowPlaying,
        LocalActions provides actions,
        LocalPlayerPanel provides panel,
        app.bobbee.music.ui.components.LocalSelection provides selection,
        androidx.compose.ui.platform.LocalHapticFeedback provides haptics,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val screenH = constraints.maxHeight.toFloat()
            // Wide windows (a phone on its side, tablets, unfolded foldables) put the tabs in a rail on the left, so
            // the bottom of the screen isn't given over to bars.
            val wide = (maxWidth >= 600.dp && maxWidth > maxHeight) || maxWidth >= 840.dp
            val railed = wide && showNav
            val underPlayer = remember(panel) { androidx.compose.runtime.derivedStateOf { panel.open.value >= 1f } }
            app.bobbee.music.ui.theme.VelvetBackdrop(covered = { underPlayer.value })
            Scaffold(
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    // Only the tabs take room from the screens: the mini player floats over them (below).
                    AnimatedVisibility(
                        showNav && !wide,
                        enter = expandVertically(Motion.spatialSlow()) + fadeIn(Motion.effect()),
                        exit = shrinkVertically(Motion.spatialSlow()) + fadeOut(Motion.effect()),
                    ) {
                        ShortNavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                            tabs(youtube).forEach { d ->
                                val selected = route == d.route
                                ShortNavigationBarItem(
                                    selected = selected,
                                    onClick = { actions.topLevel(d.route) },
                                    icon = { Icon(if (selected) d.selectedIcon else d.icon, contentDescription = null) },
                                    label = { Text(d.label) },
                                )
                            }
                        }
                    }
                },
            ) { padding ->
                fun top(r: String?) = r in Routes.topLevel
                if (railed) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.width(RailWidth),
                        header = {
                            app.bobbee.music.ui.components.BobbeeMark(Modifier.padding(vertical = 12.dp).size(36.dp))
                        },
                    ) {
                        Spacer(Modifier.weight(1f))
                        tabs(youtube).forEach { d ->
                            val selected = route == d.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { actions.topLevel(d.route) },
                                icon = { Icon(if (selected) d.selectedIcon else d.icon, contentDescription = null) },
                                label = { Text(d.label) },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }
                // The navigation bar's room under the Capsule, less what the tabs already take (they count it), so the
                // Capsule eases up and down with the tabs instead of jumping by the bar's height. Read as it's laid out.
                val navBar = WindowInsets.navigationBars
                val underCapsule = remember(navBar, padding, density) {
                    object : PaddingValues {
                        override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
                        override fun calculateTopPadding() = 0.dp
                        override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
                        override fun calculateBottomPadding() =
                            (navBar.getBottom(density).let { with(density) { it.toDp() } } - padding.calculateBottomPadding()).coerceAtLeast(0.dp)
                    }
                }
                Box(Modifier.padding(bottom = padding.calculateBottomPadding(), start = if (railed) RailWidth else 0.dp)) {
                NavHost(
                    navController = nav,
                    startDestination = Routes.Home,
                    modifier = Modifier.fillMaxSize(),
                    // Shared-axis for going deeper, fade-through between tabs; springs throughout.
                    // The fades themselves are drawn by each screen (see screen()); these only move and scale.
                    enterTransition = {
                        if (top(initialState.destination.route) && top(targetState.destination.route)) {
                            scaleIn(Motion.spatialSlow(), initialScale = 0.96f)
                        } else {
                            slideInHorizontally(Motion.offset) { it / 5 }
                        }
                    },
                    exitTransition = {
                        // A scale to 1 changes nothing but keeps the old tab on screen while it fades.
                        if (top(initialState.destination.route) && top(targetState.destination.route)) scaleOut(tween(SCREEN_FADE_OUT), targetScale = 1f)
                        else slideOutHorizontally(Motion.offset) { -it / 12 }
                    },
                    popEnterTransition = { slideInHorizontally(Motion.offset) { -it / 12 } },
                    popExitTransition = { slideOutHorizontally(Motion.offset) { it / 5 } },
                ) {
                    screen(Routes.Home) { HomeScreen() }
                    screen(Routes.Library) { LibraryScreen() }
                    screen(Routes.Playlists) { PlaylistsScreen() }
                    screen(Routes.History) { HistoryScreen() }
                    screen(Routes.YouTube) { app.bobbee.music.ui.screens.YouTubeScreen() }
                    screen(Routes.YouTubeHistory) { app.bobbee.music.ui.screens.YouTubeHistoryScreen() }
                    screen(Routes.YouTubePlaylist, arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                        app.bobbee.music.ui.screens.YouTubePlaylistScreen(it.arguments?.getLong("id") ?: -1)
                    }
                    screen(Routes.Liked) { LikedScreen() }
                    screen(Routes.Vibe, arguments = listOf(navArgument("name") { type = NavType.StringType })) {
                        VibeScreen(it.arguments?.getString("name").orEmpty())
                    }
                    screen(Routes.Search) { SearchScreen() }
                    screen(Routes.Stats) { app.bobbee.music.ui.screens.StatsScreen() }
                    screen(Routes.Recap, arguments = listOf(navArgument("year") { type = NavType.IntType })) {
                        app.bobbee.music.ui.screens.RecapScreen(it.arguments?.getInt("year") ?: java.time.LocalDate.now().year)
                    }
                    screen(Routes.Settings) { app.bobbee.music.ui.screens.settings.SettingsOverview() }
                    app.bobbee.music.data.SettingsPage.entries
                        .filter { it.route.isNotEmpty() && it.route != Routes.ScanFolders }
                        .forEach { page ->
                            screen(
                                page.route + "?focus={focus}",
                                arguments = listOf(navArgument("focus") { type = NavType.StringType; nullable = true; defaultValue = null }),
                            ) { app.bobbee.music.ui.screens.settings.SettingsPageScreen(page, it.arguments?.getString("focus")) }
                        }
                    screen(Routes.ScanFolders) { app.bobbee.music.ui.screens.ScanFoldersScreen() }
                    screen(app.bobbee.music.download.Plus.ROUTE) { app.bobbee.music.download.DownloadsScreen() } // Bobbee+
                    screen(Routes.Licences) { app.bobbee.music.ui.screens.settings.LicencesScreen() }
                    screen(Routes.LicenceText, arguments = listOf(navArgument("file") { type = NavType.StringType })) {
                        app.bobbee.music.ui.screens.settings.LicenceTextScreen(it.arguments?.getString("file").orEmpty())
                    }
                    screen(Routes.Album, arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                        AlbumScreen(it.arguments?.getLong("id") ?: -1)
                    }
                    screen(Routes.Artist, arguments = listOf(navArgument("name") { type = NavType.StringType })) {
                        ArtistScreen(it.arguments?.getString("name").orEmpty())
                    }
                    screen(Routes.Genre, arguments = listOf(navArgument("name") { type = NavType.StringType })) {
                        app.bobbee.music.ui.screens.GenreScreen(it.arguments?.getString("name").orEmpty())
                    }
                    screen(Routes.Playlist, arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                        PlaylistScreen(it.arguments?.getLong("id") ?: -1)
                    }
                    screen(Routes.Smart, arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                        app.bobbee.music.ui.screens.SmartPlaylistScreen(it.arguments?.getLong("id") ?: 0L)
                    }
                    screen(Routes.SmartEdit, arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                        app.bobbee.music.ui.screens.SmartEditorScreen(it.arguments?.getLong("id") ?: 0L)
                    }
                    screen(Routes.Folder, arguments = listOf(navArgument("path") { type = NavType.StringType; nullable = true })) {
                        FolderScreen(it.arguments?.getString("path"))
                    }
                    screen(Routes.TagsBatch) { TagEditorScreen(app.bobbee.music.ui.components.BatchTargets.paths) }
                    screen(Routes.Tags, arguments = listOf(navArgument("path") { type = NavType.StringType; nullable = true })) {
                        TagEditorScreen(listOf(it.arguments?.getString("path").orEmpty()))
                    }
                }
                // The mini player's slot, over the bottom of the screens: they run on behind the Capsule, which floats
                // over them like the other floating buttons, and leave its height ([miniClear]) clear at the end of
                // their lists. Its position, not its clipped bounds, is the top of the bottom area: without the mini
                // player it's empty, and an empty box's clipped bounds are all zero, which sent snackbars a screen's
                // height up, out of sight.
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .onGloballyPositioned { bottomTop = it.positionInRoot().y }
                        .onSizeChanged { miniClear.value = with(density) { it.height.toDp() } },
                ) {
                    AnimatedVisibility(
                        showMini,
                        enter = expandVertically(Motion.spatialSlow()) + fadeIn(Motion.effect()),
                        exit = shrinkVertically(Motion.spatialSlow()) + fadeOut(Motion.effect()),
                    ) {
                        Column {
                            // Room for the Wave seek pill, which floats above the Capsule, so lists leave it clear too.
                            val wave = graph.settings.settings.collectAsStateWithLifecycle().value.miniSeekbar == app.bobbee.music.data.MiniSeekbar.Wave
                            if (wave) Spacer(Modifier.height(app.bobbee.music.ui.components.WavePillSpace))
                            // Kept empty: the player panel draws the Capsule here.
                            Box(
                                Modifier
                                    .padding(bottom = app.bobbee.music.ui.components.MiniBottom)
                                    .padding(underCapsule)
                                    .padding(horizontal = app.bobbee.music.ui.components.MiniSide)
                                    .fillMaxWidth()
                                    .height(MiniHeight)
                                    .onGloballyPositioned { slot = it.boundsInRoot() },
                            )
                        }
                    }
                }
                }
            }

            // Picking stops when you go somewhere else.
            androidx.compose.runtime.LaunchedEffect(route) { selection.clear() }
            app.bobbee.music.ui.components.SelectionBar(Modifier.align(Alignment.TopCenter))

            PlayerPanel(slot, showMini)

            // Snackbars sit above the mini player and navigation bar, or near the bottom of the full player.
            val navInset = WindowInsets.navigationBars.getBottom(LocalDensity.current).toFloat()
            val raised = with(LocalDensity.current) { 104.dp.toPx() }
            // The keyboard: a message comes up above it, or it would be hidden while typing (saving tags, say).
            val keyboard = WindowInsets.ime
            SnackbarHost(
                snackbar,
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset {
                        val collapsed = if (bottomTop.isNaN()) navInset else (screenH - bottomTop).coerceAtLeast(navInset)
                        val lifted = maxOf(lerp(collapsed, navInset + raised, panel.open.value), keyboard.getBottom(this).toFloat())
                        IntOffset(0, -lifted.roundToInt())
                    },
            )
        }

        sheetTrack?.let { (t, fromPlayer) -> TrackSheet(track = t, fromPlayer = fromPlayer, onDismiss = { sheetTrack = null }) }
        DeleteQuestion()
        CrashReportDialog()
        app.bobbee.music.download.Plus.Host() // Bobbee+
    }
}

/** Bobbee's own question before deleting songs, for when Android won't ask (see [app.bobbee.music.playback.Deletion]). */
@Composable
private fun DeleteQuestion() {
    val deletion = app.bobbee.music.ui.theme.LocalAppGraph.current.deletion
    val question = deletion.question.collectAsStateWithLifecycle().value ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { deletion.cancel() },
        title = { Text(question.title) },
        text = { Text(question.body) },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = { deletion.confirm() },
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Delete") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { deletion.cancel() }) { Text("Cancel") } },
    )
}

/** After Bobbee closed unexpectedly, offers the details to copy into a bug report (once per close). */
@Composable
private fun CrashReportDialog() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var report by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { report = app.bobbee.music.CrashLog.pending(context) }
    val text = report ?: return
    val done = {
        app.bobbee.music.CrashLog.clear(context)
        report = null
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = {},
        title = { Text("Bobbee closed unexpectedly") },
        text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                Text("Copy the details and send them along with what you were doing, so it can be fixed. They stay on your phone unless you paste them somewhere.")
                androidx.compose.material3.Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = app.bobbee.music.ui.theme.corners(12.dp),
                ) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        modifier = Modifier
                            .heightIn(max = 220.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(12.dp),
                    )
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                clip?.setPrimaryClip(android.content.ClipData.newPlainText("Bobbee crash details", text))
                android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                done()
            }) { Text("Copy details") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = done) { Text("Dismiss") } },
    )
}

private const val SCREEN_FADE_IN = 220
private const val SCREEN_FADE_OUT = 150

/**
 * A destination that fades in and out without an offscreen layer. NavHost's own fadeIn/fadeOut draw the whole screen
 * into a full-screen layer, about 15 MB at 1440p and allocated afresh for every transition, which showed up on the
 * phone as 5 to 14 ms spikes when flicking between screens. Here each drawing is faded directly (ModulateAlpha),
 * with the same timing.
 */
private fun androidx.navigation.NavGraphBuilder.screen(
    route: String,
    arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
    content: @Composable androidx.compose.animation.AnimatedContentScope.(androidx.navigation.NavBackStackEntry) -> Unit,
) {
    composable(route, arguments) { entry ->
        val alpha = transition.animateFloat(
            transitionSpec = {
                if (targetState == androidx.compose.animation.EnterExitState.Visible) tween(SCREEN_FADE_IN, delayMillis = 30) else tween(SCREEN_FADE_OUT)
            },
            label = "screenFade",
        ) { if (it == androidx.compose.animation.EnterExitState.Visible) 1f else 0f }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                this.alpha = alpha.value
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            },
        ) { content(entry) }
    }
}

/** The navigation rail's width in wide windows. */
private val RailWidth = 88.dp
