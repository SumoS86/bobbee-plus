package app.bobbee.music.download

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

/** A run's download workers: a song queued while one worker is free starts at once, not after the other's song. */
class WorkersTest {
    /** Songs waiting; each is done when its deferred completes. A worker takes them until none are left, as the real ones do. */
    private val waiting = ConcurrentLinkedQueue<CompletableDeferred<Unit>>()
    private val started = ConcurrentLinkedQueue<CompletableDeferred<Unit>>()
    private suspend fun worker() {
        while (true) {
            val song = waiting.poll() ?: return
            started += song
            song.await()
        }
    }

    private suspend fun until(what: String, check: () -> Boolean) = withTimeout(5_000) {
        while (!check()) delay(5)
        assertTrue(what, check())
    }

    @Test fun aSongQueuedWhileOneWorkerIsBusyStartsStraightAway() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val workers = Workers(scope, max = 2) { worker() }
        val long = CompletableDeferred<Unit>()
        waiting += long
        workers.fill()
        // One worker takes the long song; the other finds nothing and stops.
        until("one worker left, busy with the long song") { workers.count == 1 && long in started }

        // A song is queued meanwhile: topping up starts a worker for it while the long one is still going.
        val short = CompletableDeferred<Unit>()
        waiting += short
        workers.fill()
        until("the new song started before the long one finished") { short in started }
        assertTrue(!long.isCompleted)

        short.complete(Unit)
        until("its worker stops once it's done") { workers.count == 1 }
        long.complete(Unit)
        withTimeout(5_000) { workers.idle() }
        assertEquals(0, workers.count)
        scope.cancel()
    }

    @Test fun neverMoreThanTheMostAtOnce() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val workers = Workers(scope, max = 2) { worker() }
        val songs = List(5) { CompletableDeferred<Unit>() }
        waiting += songs
        repeat(4) { workers.fill() }
        until("two songs going") { started.size == 2 }
        assertEquals(2, workers.count)
        songs.forEach { it.complete(Unit) }
        withTimeout(5_000) { workers.idle() }
        assertEquals(5, started.size)
        scope.cancel()
    }

    @Test fun aWorkerCancelledBeforeItStartsIsNotCountedForever() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.cancel()
        val workers = Workers(scope, max = 2) { worker() }
        workers.fill()
        withTimeout(5_000) { workers.idle() }
        assertEquals(0, workers.count)
    }
}
