package app.bobbee.music

import android.app.Application
import android.content.Context
import app.bobbee.music.data.ArtFetcher
import app.bobbee.music.data.ArtKeyer
import app.bobbee.music.data.HistoryRepository
import app.bobbee.music.data.BobbeeDatabase
import app.bobbee.music.data.LibraryRepository
import app.bobbee.music.data.SettingsRepository
import app.bobbee.music.playback.PlayerHub
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Everything the app shares, created once per process. */
class AppGraph(context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = SettingsRepository(context, scope)
    val db = BobbeeDatabase.create(context)
    val library = LibraryRepository(context, scope, settings, db)
    /** Songs and artists kept out of shuffle, mixes and suggestions. */
    val hidden = app.bobbee.music.data.HiddenRepository(db, scope)
    /** The YouTube page's saved, queued and heard songs. */
    val online = app.bobbee.music.online.OnlineLibrary(db.online(), db.onlinePlaylists(), scope)
    private val vibeNotes = app.bobbee.music.data.VibeNotes(context.filesDir)
    val history = HistoryRepository(db, scope, library.library, hidden.hidden, online.listened, takingOff = { paths, vibe ->
        if (settings.current().vibesInFiles) kotlinx.coroutines.withContext(Dispatchers.IO) { vibeNotes.takeOff(paths, vibe) }
    })
    /** Listening stats for Home, Stats and Recap. */
    val stats = app.bobbee.music.data.StatsRepository(db, library.library, history.stats, hidden.hidden)
    val lyrics = app.bobbee.music.lyrics.LyricsRepository(context, db, settings)
    val keeping = app.bobbee.music.data.Keeping(context, db, settings)
    val fileTags = app.bobbee.music.data.FileTags(context, scope, db, settings, library, vibeNotes).also { it.start() }
    val player = PlayerHub(context, scope, library.library, history, settings, lyrics, online, hidden.hidden)
    /** Gets artwork ready for scrolling, once there's something on screen (see MainActivity). */
    val artWarmer = app.bobbee.music.data.ArtWarmer(context, scope, library.library)
    val nowPlayingArt = app.bobbee.music.playback.NowPlayingArt(context, scope, player.state)
    /** Keeps home-screen widgets in step with the player; idle unless a widget is placed. */
    val widgets = app.bobbee.music.widget.WidgetUpdater(context, scope, player.state, history.meta).also { it.start() }
    /** Deleting song files, never without asking first. */
    val deletion = app.bobbee.music.playback.Deletion(context, scope, player, library.library)
    /** Audio files and playlists other apps open with Bobbee or share to it. */
    val incoming = app.bobbee.music.playback.Incoming(context, scope, library.library, player, keeping, history)

    init {
        // Files whose tags were read again (new or changed) may have new artwork: drop what's cached for their albums.
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            library.tagsRead.collect { rows ->
                val ids = rows.map { it.albumId }.filter { it >= 0 }.distinct()
                app.bobbee.music.data.ArtCache.forget(context, ids)
                nowPlayingArt.forget(ids)
            }
        }
    }
}

class BobbeeApp : Application(), SingletonImageLoader.Factory {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        graph = AppGraph(this)
        // Dates an edit changed and didn't get to put back (the app was stopped in between) go back now.
        graph.scope.launch(kotlinx.coroutines.Dispatchers.IO) { app.bobbee.music.data.TagWriter.replayDates(this@BobbeeApp) }
        app.bobbee.music.download.Plus.start(this, graph) // Bobbee+
    }

    /**
     * Artwork: a memory cache and a disk cache of decoded art (see [ArtFetcher]), so scrolling back or reopening a page
     * is a cache hit rather than reading the song file again. No crossfade here:
     * [app.bobbee.music.ui.components.Artwork] fades in only art that took a while to arrive.
     */
    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(ArtKeyer())
                add(ArtFetcher.Factory(context.applicationContext))
                // Thumbnails of songs from the YouTube page (only while it's switched on).
                add(app.bobbee.music.online.ThumbKeyer())
                add(app.bobbee.music.online.ThumbFetcher.Factory())
            }
            .memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(artMemory(context)).build() }
            .diskCache {
                coil3.disk.DiskCache.Builder()
                    .directory(context.cacheDir.resolve("artwork").toOkioPath())
                    .maxSizeBytes(256L * 1024 * 1024)
                    .build()
            }
            .crossfade(false)
            .build()

    /**
     * Room for artwork in memory: a fifth of the app's allowance, or a 64th of the phone's memory (up to 160 MB) if that's
     * more. The pictures are in graphics memory, which the allowance doesn't count, and a fifth of it is only a dozen
     * large covers: the ones loaded ahead pushed out the ones on screen. Coil lets go of it when memory is short.
     */
    private fun artMemory(context: Context): Long {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        val share = am.memoryClass * 1024L * 1024L / 5
        if (am.isLowRamDevice) return share
        val total = android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo).totalMem
        return maxOf(share, minOf(total / 64, 160L * 1024 * 1024))
    }
}
