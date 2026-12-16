package app.bobbee.music.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Backup, restore and relink against a real database and real files, on the device. */
@RunWith(AndroidJUnit4::class)
class KeepingDeviceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings = SettingsRepository(context, CoroutineScope(Dispatchers.Default))
    private fun db() = Room.inMemoryDatabaseBuilder(context, BobbeeDatabase::class.java).build()

    @Test fun backupRestoresIntoAnEmptyLibraryWithoutDoubling() = runBlocking {
        val source = db()
        val k = source.keeping()
        k.insertListens(listOf(ListenEntity(path = "/m/a.mp3", timestamp = 1), ListenEntity(path = "/m/a.mp3", timestamp = 2), ListenEntity(path = "/m/b.mp3", timestamp = 3)))
        k.upsertMeta(listOf(TrackMetaEntity("/m/a.mp3", liked = true, rating = 5)))
        val pid = k.insertPlaylist(PlaylistEntity(name = "Road", created = 42))
        k.insertPlaylistItems(listOf(PlaylistItemEntity(playlistId = pid, path = "/m/b.mp3", position = 0), PlaylistItemEntity(playlistId = pid, path = "/m/a.mp3", position = 1)))
        k.insertVibes(listOf(VibeEntity("/m/a.mp3", "happy", 1)))
        val file = File(context.cacheDir, "bobbee-test-backup.json").apply { delete() }
        val uri = Uri.fromFile(file)
        assertEquals(3, Keeping(context, source, settings).backup(uri).getOrThrow())

        val target = db()
        val keeping = Keeping(context, target, settings)
        val first = keeping.restore(uri).getOrThrow()
        assertEquals(3, first.listens)
        assertEquals(1, first.playlists)
        assertEquals(3, target.keeping().listens().size)
        assertEquals(listOf("/m/b.mp3", "/m/a.mp3"), target.keeping().playlistItems().map { it.path })
        assertEquals(true, target.keeping().meta().single().liked)
        assertEquals("happy", target.keeping().vibes().single().vibe)

        // Restoring the same backup again adds nothing.
        val again = keeping.restore(uri).getOrThrow()
        assertEquals(0, again.listens)
        assertEquals(0, again.playlists)
        assertEquals(3, target.keeping().listens().size)
        source.close()
        target.close()
        file.delete()
        Unit
    }

    @Test fun theYouTubePagesSongsHistoryAndPlaylistsComeAcross() = runBlocking {
        fun song(id: String, saved: Long? = null) = OnlineTrackEntity("yt:$id", id, "Artist", "", 1000, "t/$id", savedAt = saved)
        val source = db()
        source.online().remember(listOf(song("saved", saved = 5), song("listed"), song("heard"), song("queued")))
        source.online().insertPlay(OnlinePlayEntity(path = "yt:heard", timestamp = 7))
        source.keeping().insertListens(listOf(ListenEntity(path = "yt:heard", timestamp = 8)))
        val list = source.onlinePlaylists().insertPlaylist(OnlinePlaylistEntity(name = "Road", created = 9))
        source.onlinePlaylists().append(list, listOf("yt:listed", "yt:saved"))
        val file = File(context.cacheDir, "bobbee-test-backup-yt.json").apply { delete() }
        val uri = Uri.fromFile(file)
        Keeping(context, source, settings).backup(uri).getOrThrow()

        // The target already has one of the songs, unsaved (it was queued there).
        val target = db()
        target.online().remember(listOf(song("saved")))
        val keeping = Keeping(context, target, settings)
        keeping.restore(uri).getOrThrow()
        keeping.restore(uri).getOrThrow()
        // Saved comes across, with its date; a song kept only for the queue doesn't.
        assertEquals(listOf("yt:saved" to 5L), target.online().saved().first().map { it.path to it.savedAt })
        assertEquals(setOf("yt:saved", "yt:listed", "yt:heard"), target.online().byPaths(listOf("yt:saved", "yt:listed", "yt:heard", "yt:queued")).map { it.path }.toSet())
        // History and playlists, once each however often it's restored.
        assertEquals(listOf("yt:heard" to 7L), target.online().recentPlays(10).first().map { it.track.path to it.timestamp })
        assertEquals(listOf("Road" to 2), target.onlinePlaylists().playlists().first().map { it.name to it.count })
        val id = target.onlinePlaylists().playlists().first().single().id
        assertEquals(listOf("yt:listed", "yt:saved"), target.onlinePlaylists().items(id).first().map { it.track.path })
        assertEquals(1, target.keeping().listens().size)
        source.close()
        target.close()
        file.delete()
        Unit
    }

    /** A restore that fails partway changes nothing: it's one transaction. */
    @Test fun aRestoreThatFailsPartwayLeavesEverythingAsItWas() = runBlocking {
        val source = db()
        source.keeping().insertListens(listOf(ListenEntity(path = "/m/a.mp3", timestamp = 1)))
        val pid = source.keeping().insertPlaylist(PlaylistEntity(name = "Road", created = 42))
        source.keeping().insertPlaylistItems(listOf(PlaylistItemEntity(playlistId = pid, path = "/m/a.mp3", position = 0)))
        source.online().save(OnlineTrackEntity("yt:s", "s", "A", "", 1000, null, savedAt = null), 5)
        val file = File(context.cacheDir, "bobbee-test-backup-fail.json").apply { delete() }
        val uri = Uri.fromFile(file)
        Keeping(context, source, settings).backup(uri).getOrThrow()

        val target = db()
        val keeping = Keeping(context, target, settings)
        // Fails after the listens and playlists are in, before the YouTube page's part.
        keeping.restoreStep = { if (it == "youtube") error("cut off") }
        assertEquals(true, keeping.restore(uri).isFailure)
        assertEquals(0, target.keeping().listens().size)
        assertEquals(0, target.keeping().playlists().size)
        assertEquals(0, target.online().saved().first().size)
        // And then it can be restored in full.
        keeping.restoreStep = null
        // The saved song is counted though it comes in already saved.
        assertEquals(1, keeping.restore(uri).getOrThrow().youtubeSaved)
        assertEquals(1, target.keeping().listens().size)
        assertEquals(listOf("/m/a.mp3"), target.keeping().playlistItems().map { it.path })
        assertEquals(listOf("yt:s"), target.online().saved().first().map { it.path })
        source.close()
        target.close()
        file.delete()
        Unit
    }

    /** A playlist renamed here isn't brought back as a second one by restoring the same backup again. */
    @Test fun aRenamedPlaylistIsntDoubledByRestoringAgain() = runBlocking {
        val source = db()
        val pid = source.keeping().insertPlaylist(PlaylistEntity(name = "Road", created = 42))
        source.keeping().insertPlaylistItems(listOf(PlaylistItemEntity(playlistId = pid, path = "/m/a.mp3", position = 0)))
        source.onlinePlaylists().create(OnlinePlaylistEntity(name = "Mix", created = 43), listOf(OnlineTrackEntity("yt:x", "x", "A", "", 1000, null, null)))
        val file = File(context.cacheDir, "bobbee-test-backup-rename.json").apply { delete() }
        val uri = Uri.fromFile(file)
        Keeping(context, source, settings).backup(uri).getOrThrow()

        val target = db()
        val keeping = Keeping(context, target, settings)
        val first = keeping.restore(uri).getOrThrow()
        assertEquals(1 to 1, first.playlists to first.youtubePlaylists)
        target.openHelper.writableDatabase.execSQL("UPDATE playlists SET name = 'Road trip'")
        target.onlinePlaylists().rename(target.onlinePlaylists().playlists().first().single().id, "Mix tape")
        val again = keeping.restore(uri).getOrThrow()
        assertEquals(0 to 0, again.playlists to again.youtubePlaylists)
        assertEquals(listOf("Road trip"), target.keeping().playlists().map { it.name })
        assertEquals(listOf("Mix tape"), target.onlinePlaylists().playlists().first().map { it.name })
        source.close()
        target.close()
        file.delete()
        Unit
    }

    @Test fun relinkMovesEverythingTogether() = runBlocking {
        val db = db()
        val k = db.keeping()
        k.insertListens(listOf(ListenEntity(path = "/old/a.mp3", timestamp = 1)))
        k.upsertMeta(listOf(TrackMetaEntity("/old/a.mp3", liked = true)))
        val pid = k.insertPlaylist(PlaylistEntity(name = "P", created = 1))
        k.insertPlaylistItems(listOf(PlaylistItemEntity(playlistId = pid, path = "/old/a.mp3", position = 0)))
        k.insertVibes(listOf(VibeEntity("/old/a.mp3", "chill", 1)))
        k.insertSavedQueue(SavedQueueEntity(name = "Q", created = 1, paths = "/old/a.mp3\n/x.mp3", index = 0))
        k.relink(mapOf("/old/a.mp3" to "/new/a.mp3"))
        assertEquals(listOf("/new/a.mp3"), k.listens().map { it.path })
        assertEquals(listOf("/new/a.mp3"), k.meta().map { it.path })
        assertEquals(listOf("/new/a.mp3"), k.playlistItems().map { it.path })
        assertEquals(listOf("/new/a.mp3"), k.vibes().map { it.path })
        assertEquals("/new/a.mp3\n/x.mp3", k.savedQueues().single().paths)
        db.close()
    }
}
