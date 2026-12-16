package app.bobbee.music.playback

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import app.bobbee.music.data.Library
import app.bobbee.music.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Deleting song files, never without a question first. On Android 11 and later Android asks, once for any number of
 * songs, unless Bobbee has all-files access (which it needs to edit tags): Android then deletes straight away, so
 * Bobbee asks instead (see [question]). On Android 10 it's one song at a time: Bobbee asks, and Android may too, if
 * Bobbee can't change files there (see [app.bobbee.music.data.TagWriter.hasFileAccess]). Deleted songs leave the queue. Their listening history is kept, so "Relink" can still
 * match it.
 */
class Deletion(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: PlayerHub,
    private val library: StateFlow<Library>,
) {
    /** Android's confirmation for the activity to show; [retry] deletes again once it's allowed (Android 10). */
    class Request(val sender: IntentSender, val tracks: List<Track>, val retry: Boolean, val withCopies: Int)

    /** Bobbee's own question, shown when Android won't ask. [withCopies] of [tracks] are on the phone more than once. */
    class Question(val tracks: List<Track>, val withCopies: Int) {
        val title: String get() = title(tracks)
        val body: String get() = body(tracks.size, withCopies)
    }

    private val _requests = MutableSharedFlow<Request>(extraBufferCapacity = 1)
    val requests: SharedFlow<Request> = _requests

    private val _question = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = _question

    /** What happened, for a snackbar. */
    private val _done = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val done: SharedFlow<String> = _done

    /** Whether several songs can be deleted at once: Android 11 and later. */
    val canDeleteMany: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    /** Asks before deleting [tracks]. Nothing is deleted until the answer. */
    fun ask(tracks: List<Track>) {
        val files = tracks.filter { !it.isExternal && !app.bobbee.music.online.Online.isOnline(it.path) && it.id >= 0 }
        if (files.isEmpty()) return
        scope.launch {
            val same = withContext(Dispatchers.IO) { files.filter(::isSameFile) }
            if (same.isEmpty()) {
                _done.tryEmit(if (files.size == 1) "“${files[0].title}” has moved. Rescan, then try again" else "Those songs have moved. Rescan, then try again")
                return@launch
            }
            val chosen = if (canDeleteMany) same else same.take(1)
            // Worked out now, every time: all-files access can be turned on or off while Bobbee is open.
            val copies = withCopies(chosen)
            if (androidAsks()) request(chosen, copies) else _question.value = Question(chosen, copies)
        }
    }

    /** "Delete" in [question]. */
    fun confirm() {
        val q = _question.getAndUpdate { null } ?: return
        scope.launch { request(q.tracks, q.withCopies) }
    }

    /** [question] was dismissed or cancelled: nothing is deleted. */
    fun cancel() {
        _question.value = null
    }

    /** Whether Android shows its own confirmation for a delete request: not for an app that may manage every file. */
    private fun androidAsks(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !Environment.isExternalStorageManager() &&
            !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MediaStore.canManageMedia(context))

    private suspend fun request(tracks: List<Track>, withCopies: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val pending = MediaStore.createDeleteRequest(context.contentResolver, tracks.map { it.uri })
            _requests.tryEmit(Request(pending.intentSender, tracks, retry = false, withCopies))
        } else {
            deleteNow(tracks.take(1), withCopies)
        }
    }

    /**
     * Whether the phone's media index still has [t]'s file under its number. Deleting goes by that number, and Android
     * can give it to another file, so it's checked against the path shown in the app before anything is asked.
     */
    private fun isSameFile(t: Track): Boolean = runCatching {
        @Suppress("DEPRECATION")
        context.contentResolver.query(t.uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null)
            ?.use { c -> c.moveToFirst() && c.getString(0) == t.path } == true
    }.getOrDefault(false)

    /** How many of [tracks] have other copies on the phone, which the library hides (see [app.bobbee.music.data.Duplicates]). */
    private fun withCopies(tracks: List<Track>): Int {
        val hidden = library.value.aliases.values.mapTo(HashSet()) { it.path }
        return tracks.count { it.path in hidden }
    }

    /** The activity's answer to a [Request]. */
    fun answered(request: Request, allowed: Boolean) {
        if (!allowed) return
        scope.launch {
            // On Android 11+ the system has already deleted them; on Android 10 it only allowed it.
            if (request.retry) deleteNow(request.tracks, request.withCopies) else finished(request.tracks, request.withCopies)
        }
    }

    private suspend fun deleteNow(tracks: List<Track>, withCopies: Int) {
        val t = tracks.firstOrNull() ?: return
        try {
            val gone = withContext(Dispatchers.IO) { context.contentResolver.delete(t.uri, null, null) > 0 && !File(t.path).exists() }
            if (gone) finished(listOf(t), withCopies) else _done.tryEmit("Couldn't delete “${t.title}”")
        } catch (e: SecurityException) {
            val sender = (e as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender
            if (sender != null) _requests.tryEmit(Request(sender, listOf(t), retry = true, withCopies)) else _done.tryEmit("Bobbee can't delete that file")
        }
    }

    private fun finished(tracks: List<Track>, withCopies: Int) {
        player.removePaths(tracks.map { it.path }.toSet())
        _done.tryEmit(doneText(tracks, withCopies))
    }

    companion object {
        internal fun title(tracks: List<Track>): String = if (tracks.size == 1) "Delete “${tracks[0].title}”?" else "Delete ${tracks.size} songs?"

        internal fun body(songs: Int, withCopies: Int): String {
            val gone = if (songs == 1) "The file is deleted from your phone for good." else "The files are deleted from your phone for good."
            return when {
                withCopies == 0 -> gone
                songs == 1 -> "$gone Another copy of it is on your phone, and will show in its place."
                withCopies == 1 -> "$gone One of them has another copy on your phone, which will show in its place."
                else -> "$gone $withCopies of them have other copies on your phone, which will show in their place."
            }
        }

        internal fun doneText(tracks: List<Track>, withCopies: Int): String {
            val deleted = if (tracks.size == 1) "Deleted “${tracks[0].title}”" else "Deleted ${tracks.size} songs"
            return when {
                withCopies == 0 -> deleted
                tracks.size == 1 -> "$deleted. Another copy is still on your phone"
                withCopies == 1 -> "$deleted. One has another copy still on your phone"
                else -> "$deleted. $withCopies have other copies still on your phone"
            }
        }
    }
}
