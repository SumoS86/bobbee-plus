package app.bobbee.music

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.bobbee.music.data.TagWriter
import app.bobbee.music.playback.PlaybackService
import kotlinx.coroutines.flow.first
import app.bobbee.music.ui.BobbeeRoot
import app.bobbee.music.ui.screens.WelcomeScreen
import app.bobbee.music.ui.theme.BobbeeTheme
import app.bobbee.music.ui.theme.LocalIsDark
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : ComponentActivity() {
    private val graph by lazy { (application as BobbeeApp).graph }
    private var controller: ListenableFuture<MediaController>? = null
    private var hasAudioPermission by mutableStateOf(false)
    private var permissionDenials by mutableIntStateOf(0)

    private val audioPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    /** Android 10 only: nothing waits for the answer, as [TagWriter.hasFileAccess] is checked each time. */
    private val requestWriting = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val requestPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[audioPermission] == true) onAudioPermission() else permissionDenials++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED) onAudioPermission()
        // An audio file or playlist opened from another app; not again when the activity is only being recreated.
        if (savedInstanceState == null && graph.incoming.accepts(intent)) graph.incoming.handle(intent)
        if (savedInstanceState == null && app.bobbee.music.download.Plus.accepts(intent)) app.bobbee.music.download.Plus.handle(intent) // Bobbee+

        setContent {
            BobbeeTheme(graph) {
                val dark = LocalIsDark.current
                val view = LocalView.current
                SideEffect {
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                // Whether the welcome was finished, read once from the stored settings (null for the few milliseconds
                // that takes), so it can't flash up for people who've already seen it.
                var welcomeSeen by remember { mutableStateOf<Boolean?>(null) }
                // Anyone who already gave music access was using Bobbee before there was a welcome, so it counts as seen.
                LaunchedEffect(Unit) {
                    val seen = graph.settings.current().welcomeSeen
                    if (!seen && hasAudioPermission) graph.settings.update { it.copy(welcomeSeen = true) }
                    welcomeSeen = seen || hasAudioPermission
                }
                // For startup measurements (am start -W, Macrobenchmark): "fully drawn" once the library is on screen.
                LaunchedEffect(Unit) {
                    graph.library.library.first { !it.isEmpty }
                    androidx.compose.runtime.withFrameNanos { }
                    reportFullyDrawn()
                    graph.artWarmer.start()
                }
                when (welcomeSeen) {
                    null -> Unit
                    true if hasAudioPermission -> BobbeeRoot()
                    else -> WelcomeScreen(
                        hasPermission = hasAudioPermission,
                        permissionDenials = permissionDenials,
                        onAskPermission = ::askPermissions,
                        onOpenAppSettings = ::openAppSettings,
                        onDone = {
                            welcomeSeen = true
                            graph.settings.update { it.copy(welcomeSeen = true) }
                        },
                        onlyPermission = welcomeSeen == true,
                    )
                }
            }
        }
    }

    private fun askPermissions() {
        askedWriting = true
        val perms = buildList {
            add(audioPermission)
            // For saving tags. Android 10 asks about both in one question, as they're one group to it.
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) add(TagWriter.WRITE_PERMISSION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissions.launch(perms.toTypedArray())
    }

    private fun openAppSettings() {
        startActivity(
            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)),
        )
    }

    private fun onAudioPermission() {
        hasAudioPermission = true
        graph.library.start()
        // Music access given before the app asked for both (or only that one, in Android's settings). Android 10 gives
        // the second of a group without asking again.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && !askedWriting &&
            ContextCompat.checkSelfPermission(this, TagWriter.WRITE_PERMISSION) != PackageManager.PERMISSION_GRANTED
        ) {
            askedWriting = true
            requestWriting.launch(TagWriter.WRITE_PERMISSION)
        }
    }

    private companion object {
        /** Asked once each time the app runs, whatever the answer. */
        var askedWriting = false
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (graph.incoming.accepts(intent)) graph.incoming.handle(intent)
        if (app.bobbee.music.download.Plus.accepts(intent)) app.bobbee.music.download.Plus.handle(intent) // Bobbee+
    }

    override fun onStart() {
        super.onStart()
        // Access may have been granted in the app's system settings while Bobbee was in the background.
        if (!hasAudioPermission && ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED) onAudioPermission()
        // Binding a controller starts the playback service, which owns the media notification.
        controller = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }

    override fun onStop() {
        controller?.let { MediaController.releaseFuture(it) }
        controller = null
        super.onStop()
    }
}
