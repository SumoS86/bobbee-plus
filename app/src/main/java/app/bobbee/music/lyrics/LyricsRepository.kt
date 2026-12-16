package app.bobbee.music.lyrics

import android.content.Context
import android.os.Build
import android.os.Environment
import app.bobbee.music.data.EmbeddedLyricsMode
import app.bobbee.music.data.BobbeeDatabase
import app.bobbee.music.data.LyricsCacheEntity
import app.bobbee.music.data.SettingsRepository
import app.bobbee.music.data.TagWriter
import app.bobbee.music.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Finds a track's lyrics. In order:
 * 0. Lyrics you chose from a search or pasted yourself.
 * 1. Lyrics in the file's own tags: only timed ones by default (Settings can make this "always" or "never").
 * 2. A .lrc file next to the song ("song.lrc" or "Artist - Title.lrc").
 * 3. Lyrics found online earlier.
 * 4. Plain lyrics in the file's own tags (unless embedded lyrics are off).
 * 5. A .txt file next to the song.
 * 6. LRCLIB, only when online lyrics are turned on, and not for a song looked up without luck in the last 6 hours
 *    (unless the lyrics page asks again: see [canLookAgain]). A few lookups are tried (see [LrclibPlan]).
 * Online finds are kept, so each song is only asked about once.
 */
class LyricsRepository(context: Context, db: BobbeeDatabase, private val settings: SettingsRepository) {
    private val cache = db.lyrics()
    private val appContext = context.applicationContext

    val provider: LyricsProvider = Lrclib(userAgent(context))

    /** [again]: the lyrics page asked, so a "not found" from before the wider lookup doesn't stop it (see [canLookAgain]). */
    suspend fun resolve(track: Track, embedded: EmbeddedLyrics?, again: Boolean = false): Lyrics? {
        val s = settings.current()
        val cached = cache.get(track.path)
        if (cached?.pinned == true) toLyrics(cached)?.let { return it }

        val mode = s.embeddedLyrics
        if (embedded != null && mode != EmbeddedLyricsMode.Off) {
            embedded.synced?.let { return it }
            if (mode == EmbeddedLyricsMode.Always) embedded.plain?.let { return it }
        }
        val files = if (canReadFiles()) withContext(Dispatchers.IO) { Sidecar.find(track) } else Sidecar.Files(null, null)
        files.lrc?.let { f -> withContext(Dispatchers.IO) { Sidecar.load(f) }?.let { return it } }
        if (cached != null && cached.kind != KIND_NONE) toLyrics(cached)?.let { return it }
        if (embedded != null && mode != EmbeddedLyricsMode.Off) embedded.plain?.let { return it }
        files.txt?.let { f -> withContext(Dispatchers.IO) { Sidecar.load(f) }?.let { return it } }

        if (!s.lyricsOnline) return null
        if (cached != null && missedLately(cached) && (!again || cached.text == LOOKED_WIDE)) return null
        return fetch(track)
    }

    /**
     * Whether looking [track] up again could find something: online lyrics are on, it has the tags to look up, and the
     * wider lookup hasn't come up empty for it in the last 6 hours. A "not found" from an older, narrower lookup, or a
     * lookup that couldn't reach LRCLIB, doesn't stop it.
     */
    suspend fun canLookAgain(track: Track): Boolean {
        if (!settings.current().lyricsOnline || queryFor(track) == null) return false
        val cached = cache.get(track.path) ?: return true
        return cached.kind == KIND_NONE && !(missedLately(cached) && cached.text == LOOKED_WIDE)
    }

    private fun missedLately(e: LyricsCacheEntity) = e.kind == KIND_NONE && System.currentTimeMillis() - e.fetchedAt < NOT_FOUND_FOR_MS

    /** Looks [track] up online ahead of time (the next song in the queue), unless it has lyrics already. */
    suspend fun prefetch(track: Track) {
        if (!settings.current().lyricsOnline) return
        val cached = cache.get(track.path)
        if (cached != null && (cached.kind != KIND_NONE || missedLately(cached))) return
        if (canReadFiles() && withContext(Dispatchers.IO) { Sidecar.find(track).lrc } != null) return
        fetch(track)
    }

    private suspend fun fetch(track: Track): Lyrics? {
        val query = queryFor(track) ?: return null
        return when (val found = provider.find(query, fromVideo = app.bobbee.music.online.Online.isOnline(track.path))) {
            is LyricsLookup.Found -> {
                val entry = entryFor(track.path, found.record, pinned = false)
                cache.put(entry)
                toLyrics(entry)
            }
            LyricsLookup.NotFound -> {
                cache.put(LyricsCacheEntity(track.path, KIND_NONE, LOOKED_WIDE, provider.name, System.currentTimeMillis(), pinned = false))
                null
            }
            is LyricsLookup.Failed -> null
        }
    }

    suspend fun search(text: String): Result<List<LyricsRecord>> = provider.search(text)

    /** Uses [record] for this track from now on. */
    suspend fun choose(path: String, record: LyricsRecord) = cache.put(entryFor(path, record, pinned = true))

    /** Uses lyrics you typed or pasted (LRC or plain text) for this track. Blank text goes back to finding them automatically. */
    suspend fun saveOwn(path: String, text: String) {
        if (text.isBlank()) {
            cache.delete(path)
            return
        }
        val kind = if (Lrc.parse(text, "") is Lyrics.Synced) KIND_SYNCED else KIND_PLAIN
        cache.put(LyricsCacheEntity(path, kind, text.trim(), SOURCE_OWN, System.currentTimeMillis(), pinned = true))
    }

    /** Forgets lyrics found online or chosen for this track, so they're looked for again. */
    suspend fun forget(path: String) = cache.delete(path)

    /** Saves [text] as "song.lrc" (or .txt for plain lyrics) next to the song. Needs [TagWriter.hasFileAccess]. */
    suspend fun saveFile(track: Track, text: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val synced = Lrc.parse(text, "") is Lyrics.Synced
            val file = File(track.path.substringBeforeLast('.') + if (synced) ".lrc" else ".txt")
            file.writeText(text.trim() + "\n")
            file
        }
    }

    /** Writes [text] into the file's own lyrics tag, keeping its other tags. Needs [TagWriter.hasFileAccess]. */
    suspend fun embed(track: Track, text: String, keepFileDate: Boolean): Result<Unit> {
        val fields = TagWriter.read(track.path) ?: return Result.failure(IllegalStateException("Couldn't read the file's tags"))
        return TagWriter.write(appContext, track.path, fields.copy(lyrics = text.trim()), keepFileDate)
    }

    /** Whether the file already has lyrics in its tags, so saving over them can be confirmed first. */
    suspend fun hasEmbedded(track: Track): Boolean = TagWriter.read(track.path)?.lyrics?.isNotBlank() == true

    private fun entryFor(path: String, r: LyricsRecord, pinned: Boolean): LyricsCacheEntity {
        val source = if (pinned) "Chosen from ${provider.name}" else provider.name
        val now = System.currentTimeMillis()
        return when {
            r.instrumental -> LyricsCacheEntity(path, KIND_INSTRUMENTAL, "", source, now, pinned)
            r.hasSynced -> LyricsCacheEntity(path, KIND_SYNCED, r.synced!!, source, now, pinned)
            !r.plain.isNullOrBlank() -> LyricsCacheEntity(path, KIND_PLAIN, r.plain, source, now, pinned)
            else -> LyricsCacheEntity(path, KIND_NONE, "", source, now, pinned)
        }
    }

    private fun toLyrics(e: LyricsCacheEntity): Lyrics? = when (e.kind) {
        KIND_SYNCED -> Lrc.parse(e.text, e.source)
        KIND_PLAIN -> Lyrics.Plain(e.text, e.source)
        KIND_INSTRUMENTAL -> Lyrics.Instrumental(e.source)
        else -> null
    }

    companion object {
        const val KIND_SYNCED = "synced"
        const val KIND_PLAIN = "plain"
        const val KIND_INSTRUMENTAL = "instrumental"
        const val KIND_NONE = "none"
        const val SOURCE_OWN = "Your lyrics"
        private const val NOT_FOUND_FOR_MS = 6 * 60 * 60 * 1000L

        /** Kept with a "not found" from the wider lookup (0.13.0 on), so the lyrics page doesn't repeat it straight away. */
        private const val LOOKED_WIDE = "wide"

        fun canReadFiles(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

        /** What's sent to LRCLIB for [track], or null when it hasn't enough tags to look up. */
        fun queryFor(track: Track): LyricsQuery? {
            if (track.artist == "Unknown artist" || track.title.isBlank() || track.durationMs <= 0) return null
            val album = track.album.takeUnless { it == "Unknown album" || it.equals(track.artist, ignoreCase = true) }
            return LyricsQuery(track.title, track.artist, album, (track.durationMs / 1000.0).roundToInt())
        }

        private fun userAgent(context: Context): String {
            val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "dev"
            return "Bobbee/$version (Android)"
        }
    }
}
