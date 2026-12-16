package app.bobbee.music.download

import android.content.Context
import android.os.Build
import java.io.File

/**
 * For testing on the emulator only: stops a download for 20 seconds at a named step, so a test can kill the app right
 * there (between publishing a new copy and deleting the old one, say). A step stops only when the app's own file
 * `files/test-stop` names it, which needs root to write, and only on the emulator: on a phone this does nothing.
 */
internal object TestStops {
    private val onEmulator = Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish"

    fun at(context: Context, step: String) {
        if (!onEmulator) return
        val wanted = runCatching { File(context.filesDir, "test-stop").readText().trim() }.getOrNull() ?: return
        if (wanted != step) return
        android.util.Log.i("BobbeePlus", "test stop: $step")
        Thread.sleep(20_000)
    }
}
