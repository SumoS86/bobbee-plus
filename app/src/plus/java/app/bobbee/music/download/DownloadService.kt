package app.bobbee.music.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether the download workers should be running, decided in one place: a start that comes while they're winding down
 * must either send them round again or start new ones, never fall between the two and leave its songs waiting.
 */
internal class RunGate {
    private var running = false
    private var again = false
    private var lastStart = 0

    val isRunning: Boolean @Synchronized get() = running

    /** A start, with its id. True when workers should be launched for it; otherwise the running ones will see it. */
    @Synchronized fun start(id: Int): Boolean {
        lastStart = id
        again = true
        if (running) return false
        running = true
        return true
    }

    /** At the start of each round of work, which covers every start so far. */
    @Synchronized fun round() { again = false }

    /**
     * The workers have run out of jobs. Null when a start came during the round (go round again); otherwise the gate
     * closes and this returns the latest start's id, to stop the service with (stopSelfResult then refuses if an even
     * later start has come meanwhile).
     */
    @Synchronized fun idle(): Int? {
        if (again) return null
        running = false
        return lastStart
    }
}

/**
 * One run's download workers: up to [max] at once, each taking songs until there are none it may take. [fill] starts
 * any that are missing, so a song queued while one worker has stopped (it found nothing) and the other is busy with a
 * long song gets a worker straight away, instead of waiting for that song to finish.
 */
internal class Workers(private val scope: CoroutineScope, private val max: Int, private val work: suspend () -> Unit) {
    private val active = MutableStateFlow(0)

    /** How many are working now. */
    val count: Int get() = active.value

    /** Starts workers until there are [max]. */
    @Synchronized fun fill() {
        while (active.value < max) {
            active.update { it + 1 }
            // Counted down however it ends, even cancelled before it started.
            scope.launch { work() }.invokeOnCompletion { active.update { it - 1 } }
        }
    }

    /** Waits until every worker has stopped. */
    suspend fun idle() {
        active.first { it == 0 }
    }
}

/**
 * Keeps downloads going with the app closed: a foreground service (data sync) with a progress notification, running
 * [WORKERS] songs at a time until the queue is empty, then stopping. With Settings › Downloads › Only on Wi-Fi on and
 * the network metered, it stops too, and [Downloads.waitForWifi] starts it again when Wi-Fi comes (no service and no
 * wake lock while waiting). It holds a partial wake lock while working, so converting carries on with the screen off.
 *
 * Android 10 to 13 only: from 14, [DownloadJob] runs the downloads instead, and Android itself starts it again when
 * Wi-Fi comes back, even with the app frozen (this service's network callback can't). Android 15's six-hour daily limit
 * on data sync ([onTimeout]) so never reaches this service; if it did, running songs would go back to waiting and a
 * notification would offer to carry on.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = RunGate()
    @Volatile private var timedOut = false
    /**
     * Set (under [noteLock]) once this run is stopping: from then on nothing posts the progress notification, which
     * would otherwise outlive the service as an ongoing notification nothing takes away.
     */
    private var stopping = false
    private val noteLock = Any()
    private val saved = AtomicInteger()
    private val failed = AtomicInteger()
    private var wakeLock: PowerManager.WakeLock? = null
    /** This run's workers, once they're set up: a start while they run tops them up (see [Workers]). */
    @Volatile private var workers: Workers? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this)
        try {
            ServiceCompat.startForeground(this, NOTE_ID, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            // Android refused (the day's time for downloads is used up, or it was started from the background): the
            // songs stay waiting, and a notification offers to carry on.
            Downloads.notifyWaiting(this, paused = false)
            if (!gate.isRunning) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            Plus.downloads.cancelAll()
            // From a notification left behind: nothing is running to stop the service afterwards.
            if (!gate.isRunning) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        if (gate.start(startId)) scope.launch { work() } else workers?.fill()
        return START_NOT_STICKY
    }

    private suspend fun work() {
        synchronized(noteLock) { stopping = false }
        val downloads = Plus.downloads
        // "Only on Wi-Fi" as saved, not the stand-in before Bobbee+'s settings are read; and Bobbee's own, so folders
        // left out of the library stay out of matching.
        downloads.settings.loaded()
        Plus.bobbeeSettingsLoaded()
        // The last run's "finished" note gives way to this run's progress.
        getSystemService(NotificationManager::class.java).cancel(DONE_ID)
        // Nothing is downloading yet, so any pending files of ours are left over from a download that was cut off.
        downloads.clearPending()
        saved.set(0)
        failed.set(0)
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BobbeePlus:downloads")
            .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        wakeLock = lock
        val saver = Saver(applicationContext, downloads.dao, Plus.userAgent(applicationContext), downloads::networkAllowed, Plus::filesNear)
        val workers = Workers(scope, WORKERS) { worker(downloads, saver) }
        this.workers = workers
        // Android drops notification updates that come too often: at most two a second.
        val notes = scope.launch {
            combine(downloads.jobs, downloads.progress) { _, _ -> }.sample(500).collect { refresh() }
        }
        try {
            while (true) {
                gate.round()
                workers.fill()
                workers.idle()
                // Songs left, but only metered network: stop, and let Android say when Wi-Fi comes.
                val wifi = !timedOut && !downloads.networkAllowed() && downloads.dao.activeCount() > 0
                // Stopping is decided on the main thread, where starts arrive, so the two can't cross. Nothing in here
                // suspends: a start can't come between closing the gate and stopping (it would lose the foreground).
                val stopped = withContext(Dispatchers.Main + NonCancellable) {
                    val id = gate.idle() ?: return@withContext false
                    notes.cancel()
                    finish(id, waitingForWifi = wifi)
                    // Here, not after: the service may be destroyed (and this coroutine cancelled) as soon as it stops.
                    if (wifi) downloads.waitForWifi()
                    true
                }
                if (stopped) return
            }
        } finally {
            notes.cancel()
            if (lock.isHeld) lock.release()
        }
    }

    private suspend fun worker(downloads: Downloads, saver: Saver) {
        while (!timedOut) {
            if (!downloads.networkAllowed()) break
            // Refused once Android's time is up (see [pause]).
            val run = downloads.claim(stopped = { timedOut }) { job ->
                // Always runs far enough to record how it ended, even if stopped before it got going.
                scope.launch(start = CoroutineStart.ATOMIC) {
                    when (downloads.run(job, saver)) {
                        JobState.Done -> saved.incrementAndGet()
                        JobState.Failed -> failed.incrementAndGet()
                        else -> {}
                    }
                }
            } ?: break
            run.join()
        }
    }

    /**
     * The run is over: says how it went (this run's songs only; not when it stopped to wait for Wi-Fi, which says so
     * itself) and stops, unless a later start has come.
     */
    private fun finish(startId: Int, waitingForWifi: Boolean) {
        synchronized(noteLock) { stopping = true }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (!waitingForWifi) RunNote.done(this, saved.get(), failed.get())?.let { getSystemService(NotificationManager::class.java).notify(DONE_ID, it) }
        stopSelfResult(startId)
    }

    /** Android 15's daily time for data sync is up: running songs go back to waiting, and the service stops at once. */
    override fun onTimeout(startId: Int, fgsType: Int) = pause()

    /** Android 14's version of the same (it isn't called for data sync there, but stopping cleanly costs nothing). */
    @Deprecated("Superseded by onTimeout(Int, Int) on Android 15")
    override fun onTimeout(startId: Int) = pause()

    private fun pause() {
        timedOut = true
        synchronized(noteLock) { stopping = true }
        Plus.downloads.pauseRunning("Android's time for background downloads ran out")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        Downloads.notifyWaiting(this, paused = true)
        stopSelf()
    }

    /** Updates the progress notification, unless the run is stopping (see [stopping]). */
    private fun refresh() {
        val n = note()
        synchronized(noteLock) {
            if (!stopping) getSystemService(NotificationManager::class.java).notify(NOTE_ID, n)
        }
    }

    private fun note(): Notification =
        RunNote.progress(this, PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE))

    override fun onDestroy() {
        synchronized(noteLock) { stopping = true }
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        // Whatever posted last, no progress notification outlives the service.
        getSystemService(NotificationManager::class.java).cancel(NOTE_ID)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "downloads"
        internal const val NOTE_ID = 7101
        internal const val DONE_ID = 7102
        internal const val WAIT_ID = 7103
        private const val ACTION_STOP = "app.bobbee.music.download.STOP"
        /** Songs downloading at once. */
        const val WORKERS = 2

        fun channel(context: Context) {
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }
}

/** The downloads' notifications, the same whether [DownloadService] or [DownloadJob] runs them. */
internal object RunNote {
    /** Progress: the song downloading or converting, how many are left, and [stop]. */
    fun progress(context: Context, stop: PendingIntent): Notification {
        val jobs = Plus.downloads.jobs.value
        val current = jobs.firstOrNull { it.jobState == JobState.Downloading || it.jobState == JobState.Converting }
        val left = jobs.count { it.jobState.active }
        val b = base(context).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentTitle(current?.title ?: "Starting downloads")
            .setContentText(
                when {
                    current?.jobState == JobState.Converting -> "Converting to ${current.as_.label}" + if (left > 1) " · $left left" else ""
                    left > 1 -> "$left songs left"
                    else -> current?.artist.orEmpty()
                },
            )
            .addAction(0, "Stop", stop)
        val p = current?.let { Plus.downloads.progress.value[it.id] }
        if (p != null) b.setProgress(1000, (p * 1000).toInt(), false) else b.setProgress(0, 0, current != null)
        return b.build()
    }

    /** How a run went ([saved] and [failed] songs), or null when it had none. */
    fun done(context: Context, saved: Int, failed: Int): Notification? {
        if (saved + failed == 0) return null
        val text = listOfNotNull(if (saved > 0) "$saved saved" else null, if (failed > 0) "$failed failed" else null).joinToString(", ")
        return base(context).setContentTitle("Downloads finished").setContentText(text).setAutoCancel(true).build()
    }

    private fun base(context: Context) = NotificationCompat.Builder(context, DownloadService.CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentIntent(
            PendingIntent.getActivity(
                context, 0,
                Intent(context, app.bobbee.music.MainActivity::class.java).putExtra(Plus.EXTRA_OPEN_DOWNLOADS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
}
