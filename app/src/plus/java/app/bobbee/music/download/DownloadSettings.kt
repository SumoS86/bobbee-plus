package app.bobbee.music.download

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Settings › Downloads. Kept in Bobbee+'s own store, apart from Bobbee's settings, so merges leave them alone. */
data class DownloadPrefs(
    val format: DownloadFormat = DownloadFormat.M4A,
    val mp3Kbps: Int = 320,
    /** Lyrics from LRCLIB go into each file (it's only asked while downloading). */
    val lyrics: Boolean = true,
    /** Wait for Wi-Fi (or another unmetered network) before downloading. */
    val wifiOnly: Boolean = false,
    /** The download dialog's last folder choice (true: one folder), for a song on its own, an album, and other sets. */
    val folderSingle: Boolean? = null,
    val folderAlbum: Boolean? = null,
    val folderSet: Boolean? = null,
    /** The last folder name typed for a song on its own. */
    val lastFolder: String? = null,
    /** The last "Add to a playlist" choice: "none", "new", or a playlist's id; for a song on its own and for sets. */
    val listSingle: String? = null,
    val listSet: String? = null,
    /** Read from the store: false only for the stand-in used before the first read finishes. */
    val loaded: Boolean = false,
) {
    val default: DownloadAs get() = DownloadAs(format, mp3Kbps)
}

/**
 * A store file whose bytes are bad is started afresh (the defaults, with "Only on Wi-Fi" on) rather than failing every read and write. A read
 * that failed for want of the file (an I/O error, which DataStore reports the same way) isn't bad bytes: it's passed
 * on, so the settings count as unreadable for now (see [DownloadSettings.prefsOf]) and the good file is kept.
 */
private val Context.downloadStore by preferencesDataStore("downloads", corruptionHandler = DownloadSettings.corruptionHandler())

class DownloadSettings(private val context: Context, private val scope: CoroutineScope) {
    private object Keys {
        val format = stringPreferencesKey("format")
        val mp3Kbps = intPreferencesKey("mp3_kbps")
        val lyrics = booleanPreferencesKey("lyrics")
        val wifiOnly = booleanPreferencesKey("wifi_only")
        val folderSingle = booleanPreferencesKey("folder_single")
        val folderAlbum = booleanPreferencesKey("folder_album")
        val folderSet = booleanPreferencesKey("folder_set")
        val lastFolder = stringPreferencesKey("last_folder")
        val listSingle = stringPreferencesKey("list_single")
        val listSet = stringPreferencesKey("list_set")
    }

    private fun read(p: androidx.datastore.preferences.core.Preferences) = Companion.read(p)

    /** The settings; until the store has been read, the defaults (with [DownloadPrefs.loaded] false). */
    val prefs: StateFlow<DownloadPrefs> = prefsOf(context.downloadStore.data, scope)

    /**
     * The settings as saved, once they've been read. Anything that decides on "Only on Wi-Fi" waits for this first: at a
     * cold start it would otherwise read as off for a moment. A store that can't be read counts as the defaults, so
     * this never waits for ever (see [prefsOf]).
     */
    suspend fun loaded(): DownloadPrefs = prefs.first { it.loaded }

    fun update(block: (DownloadPrefs) -> DownloadPrefs) {
        scope.launch {
            runCatching {
                context.downloadStore.edit { p ->
                    // From the store itself: a change made before the first read mustn't save the defaults over the rest.
                    val n = block(read(p))
                    p[Keys.format] = n.format.name
                    p[Keys.mp3Kbps] = n.mp3Kbps
                    p[Keys.lyrics] = n.lyrics
                    p[Keys.wifiOnly] = n.wifiOnly
                    fun <T> put(key: androidx.datastore.preferences.core.Preferences.Key<T>, v: T?) { if (v == null) p.remove(key) else p[key] = v }
                    put(Keys.folderSingle, n.folderSingle)
                    put(Keys.folderAlbum, n.folderAlbum)
                    put(Keys.folderSet, n.folderSet)
                    put(Keys.lastFolder, n.lastFolder)
                    put(Keys.listSingle, n.listSingle)
                    put(Keys.listSet, n.listSet)
                }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.w("BobbeePlus", "download settings couldn't be saved", e)
                // The settings shown stay as stored; Settings › Downloads says the change didn't take.
                saveFailed.tryEmit(Unit)
            }
        }
    }

    /** A change that couldn't be saved (the settings stay as they were). */
    val saveFailed = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    companion object {
        /**
         * What a store that can't be read counts as, until it can: the defaults, but with "Only on Wi-Fi" on, so an
         * unreadable file never lets downloads run on mobile data.
         */
        internal val UNREADABLE = DownloadPrefs(wifiOnly = true, loaded = true)

        /** How long to wait before reading an unreadable store again: 1 s, doubling, at most a minute. */
        internal fun backoffMs(attempt: Long): Long = (1_000L shl attempt.coerceIn(0L, 6L).toInt()).coerceAtMost(60_000L)

        /**
         * The settings read from [data], the defaults (not yet loaded) until the first read. A read that fails (a file
         * that can't be read) logs and gives what was last read, or [UNREADABLE] (marked loaded, so [loaded] never
         * waits for ever), then tries again after [backoff], so the saved settings come back once the file can be read.
         */
        internal fun prefsOf(
            data: kotlinx.coroutines.flow.Flow<androidx.datastore.preferences.core.Preferences>,
            scope: CoroutineScope,
            backoff: (attempt: Long) -> Long = ::backoffMs,
        ): StateFlow<DownloadPrefs> {
            var last: DownloadPrefs? = null
            return data
                .map(::read)
                .onEach { last = it }
                .retryWhen { e, attempt ->
                    if (e is kotlinx.coroutines.CancellationException) return@retryWhen false
                    runCatching { android.util.Log.w("BobbeePlus", "download settings couldn't be read; trying again", e) }
                    emit(last ?: UNREADABLE)
                    kotlinx.coroutines.delay(backoff(attempt))
                    true
                }
                .stateIn(scope, SharingStarted.Eagerly, DownloadPrefs())
        }

        /**
         * Bad bytes start the store afresh, with "Only on Wi-Fi" on (as [UNREADABLE]: what the file said is lost, so
         * downloads don't assume mobile data is fine); an I/O error reported as corruption is passed on (see [ioFailure]).
         */
        internal fun corruptionHandler() = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { e ->
            if (ioFailure(e)) throw e
            runCatching { android.util.Log.w("BobbeePlus", "download settings couldn't be read; starting afresh", e) }
            androidx.datastore.preferences.core.preferencesOf(Keys.wifiOnly to true)
        }

        /**
         * Whether [e], reported as a corrupt store, is really an I/O error. DataStore wraps what it couldn't parse in
         * one CorruptionException or more; below them is the protobuf parser's exception, which has no cause for bad
         * bytes and carries the stream's IOException as its cause when the read itself failed. So: below the
         * CorruptionExceptions, a plain java.io exception, or any IOException among the causes, is an I/O error. This
         * goes by shape, not by the parser's class name, which R8 renames in the release build.
         */
        internal fun ioFailure(e: Throwable): Boolean {
            val seen = HashSet<Throwable>()
            var c: Throwable? = e
            while (c is androidx.datastore.core.CorruptionException && seen.add(c)) c = c.cause
            if (c == null || c is androidx.datastore.core.CorruptionException) return false
            if (c is java.io.IOException && c.javaClass.name.startsWith("java.")) return true
            var inner = c.cause
            while (inner != null && seen.add(inner)) {
                // Only the platform's own I/O errors: protobuf's parse errors are IOExceptions too (renamed by R8).
                if (inner is java.io.IOException && inner.javaClass.name.startsWith("java.")) return true
                inner = inner.cause
            }
            return false
        }

        internal fun read(p: androidx.datastore.preferences.core.Preferences) = DownloadPrefs(
            format = p[Keys.format]?.let { v -> DownloadFormat.entries.firstOrNull { it.name == v } } ?: DownloadFormat.M4A,
            mp3Kbps = p[Keys.mp3Kbps]?.takeIf { it in DownloadFormat.mp3Rates } ?: 320,
            lyrics = p[Keys.lyrics] ?: true,
            wifiOnly = p[Keys.wifiOnly] ?: false,
            folderSingle = p[Keys.folderSingle],
            folderAlbum = p[Keys.folderAlbum],
            folderSet = p[Keys.folderSet],
            lastFolder = p[Keys.lastFolder],
            listSingle = p[Keys.listSingle],
            listSet = p[Keys.listSet],
            loaded = true,
        )
    }
}
