package app.bobbee.music.download

import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** plus.5 vc7: a stopped run takes no more songs, a stop finds only its own run, a bad settings file can't hang, a library copy is the right file. */
class StopAndClaimTest {
    private class Run { @Volatile var stopped = false }

    @Test fun aStoppedRunIsRefusedASong() {
        val songs = RunningSongs()
        val run = Run().apply { stopped = true }
        var made = false
        assertNull(songs.add(1, run, { run.stopped }) { made = true; Job() })
        assertFalse("its download isn't even made", made)
        assertTrue(songs.byJob.isEmpty())
    }

    /** A worker claiming songs while the run is stopped from another thread: every song it got is stopped, none left going. */
    @Test fun noSongCarriesOnForARunStoppedWhileItClaims() {
        repeat(300) {
            val songs = RunningSongs()
            val run = Run()
            val got = ConcurrentLinkedQueue<Job>()
            val go = CountDownLatch(1)
            val worker = thread {
                go.await()
                var id = 0L
                while (true) {
                    val song = songs.add(id++, run, { run.stopped }) { Job() } ?: break
                    got += song
                }
            }
            val stopper = thread {
                go.await()
                run.stopped = true
                songs.pause("stopped", owner = run)
            }
            go.countDown()
            worker.join()
            stopper.join()
            assertTrue("a song carried on for a stopped run", got.none { it.isActive })
        }
    }

    @Test fun stoppingOneRunLeavesTheOthersSongsGoing() {
        val songs = RunningSongs()
        val old = Run()
        val new = Run()
        val a = songs.add(1, old, { old.stopped }) { Job() }!!
        val b = songs.add(2, new, { new.stopped }) { Job() }!!
        old.stopped = true
        songs.pause("replaced", owner = old)
        assertTrue(a.isCancelled)
        assertTrue(b.isActive)
        assertNull(songs.pausedWhy(b))
    }

    /** A paused download reads why as it winds down. */
    @Test fun aPausedDownloadIsToldWhy() = runBlocking {
        val songs = RunningSongs()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val going = CompletableDeferred<Unit>()
        val why = CompletableDeferred<String?>()
        songs.add(1, null, { false }) {
            scope.launch(start = CoroutineStart.ATOMIC) {
                val me = coroutineContext[Job]!!
                try {
                    going.complete(Unit)
                    awaitCancellation()
                } catch (e: CancellationException) {
                    why.complete(songs.pausedWhy(me))
                    throw e
                }
            }
        }
        withTimeout(5_000) { going.await() }
        songs.pause("no Wi-Fi")
        assertEquals("no Wi-Fi", withTimeout(5_000) { why.await() })
        scope.cancel()
    }

    /** A pause's mark belongs to the download it stopped: the same song started again isn't taken for paused. */
    @Test fun aLeftoverPauseMarkDoesntLabelTheSongsNextDownload() {
        val songs = RunningSongs()
        val first = songs.add(7, null, { false }) { Job() }!!
        // The pause came as it was ending, so its mark was never read.
        songs.pause("no Wi-Fi")
        assertTrue(first.isCancelled)
        // Later the same song is downloaded again, and cancelled or fails: that's not a pause.
        val second = songs.add(7, null, { false }) { Job() }!!
        assertNull(songs.pausedWhy(second))
        assertNull("the mark went with its download", songs.pausedWhy(first))
        assertSame(second, songs.byJob[7])
    }

    @Test fun aStopWhoseStampMatchesNoRunStopsNothing() {
        data class R(val stamp: Long, val stopped: Boolean)
        val live = R(stamp = 5, stopped = false)
        val runs = listOf(R(stamp = 3, stopped = true), live)
        assertNull(JobRuns.stopping(runs, 9, { it.stamp }, { it.stopped }))
        assertNull("an already stopped run isn't stopped again", JobRuns.stopping(runs, 3, { it.stamp }, { it.stopped }))
        assertSame(live, JobRuns.stopping(runs, 5, { it.stamp }, { it.stopped }))
    }

    @Test fun downloadSettingsThatCantBeReadCountAsTheDefaultsRatherThanWaitingForEver() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val broken = flow<Preferences> { throw IOException("corrupt") }
        val prefs = DownloadSettings.prefsOf(broken, scope)
        val read = withTimeout(5_000) { prefs.first { it.loaded } }
        // vc8: what an unreadable store counts as keeps downloads off mobile data.
        assertEquals(DownloadSettings.UNREADABLE, read)
        assertTrue("the app's scope is still alive", scope.coroutineContext[Job]!!.isActive)
        scope.cancel()
    }

    @Test fun aLibrarySongIsCopiedOnlyFromTheFileItIs() {
        val paths = mapOf("id:1" to "/storage/emulated/0/Music/A/Song.m4a", "id:2" to "/storage/emulated/0/Music/B/Other.m4a")
        val byPath = mapOf("/storage/emulated/0/Music/A/Song.m4a" to "id:9")
        fun address(path: String, id: String) = LibraryCopy.address(path, id, { paths[it] }, { byPath[it] })
        // The id still names the file (MediaStore's case may differ).
        assertEquals("id:1", address("/storage/emulated/0/music/a/song.m4a", "id:1"))
        // MediaStore was rebuilt: the old id is another file now, so the file is found again by its path.
        assertEquals("id:9", address("/storage/emulated/0/Music/A/Song.m4a", "id:2"))
        // Not found at all: no match, so it's downloaded instead.
        assertNull(address("/storage/emulated/0/Music/C/Gone.m4a", "id:2"))
    }

    /** vc8: a library file on an SD card is found there too; the phone's own storage is looked at first. */
    @Test fun aLibraryFileIsLookedForOnEveryStorage() {
        val asked = mutableListOf<String>()
        val onCard = LibraryCopy.onAnyVolume(listOf("1234-5678", "external_primary")) { v -> asked += v; if (v == "1234-5678") "card:9" else null }
        assertEquals("card:9", onCard)
        assertEquals(listOf("external_primary", "1234-5678"), asked)
        assertEquals("phone:1", LibraryCopy.onAnyVolume(emptyList()) { v -> if (v == "external_primary") "phone:1" else null })
        assertNull(LibraryCopy.onAnyVolume(listOf("external_primary", "1234-5678")) { null })
    }
}
