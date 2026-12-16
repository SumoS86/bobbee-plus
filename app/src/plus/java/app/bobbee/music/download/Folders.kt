package app.bobbee.music.download

import android.os.Environment
import java.io.File

/**
 * Folders on the phone's storage, which ignores case: `Music/night harbour/` and `Music/Night Harbour/` are one
 * folder. Only read here; nothing is made, moved or deleted.
 */
internal object Folders {
    private val root: File get() = Environment.getExternalStorageDirectory()
    private val NUMBERED = Regex("""^\d{1,4} - """)
    private val AUDIO = setOf("m4a", "mp4", "aac", "opus", "ogg", "oga", "mp3", "flac", "wav", "wma", "alac", "aiff", "ape", "webm")

    /** [folder] (`Music/…/`) as it's spelt on the phone where it's there already, part by part. */
    fun spelt(folder: String): String {
        var dir = root
        val parts = folder.trim('/').split('/').map { part ->
            val there = dir.list()?.firstOrNull { it.equals(part, ignoreCase = true) && File(dir, it).isDirectory } ?: part
            dir = File(dir, there)
            there
        }
        return parts.joinToString("/") + "/"
    }

    /**
     * Whether [folder] is already there with other music in it (an artist's folder, say, with albums inside), rather
     * than only numbered songs from downloading a playlist before.
     */
    fun holdsOther(folder: String): Boolean {
        val dir = File(root, spelt(folder))
        val names = dir.list() ?: return false
        return names.any { n ->
            val f = File(dir, n)
            f.isDirectory || (n.substringAfterLast('.', "").lowercase() in AUDIO && !NUMBERED.containsMatchIn(n))
        }
    }
}
