package app.bobbee.music.download

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android 14 and later: downloads run as a user-initiated data transfer job instead of [DownloadService]. Android runs
 * it only on a network downloads may use (any, or an unmetered one with "Only on Wi-Fi"), stops it when that network
 * goes (running songs wait again), and starts it again by itself when the network is back, with Bobbee+ closed or
 * frozen too. Android only lets it be scheduled with Bobbee+ in front (a download tapped, the app opened); after that,
 * stopping and starting again need nothing from the app. Android 15's daily limit on data-sync services doesn't apply.
 */
@RequiresApi(34)
class DownloadJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** This object's runs that haven't ended yet: one, or two for a moment (see [Run]). */
    private val runs = CopyOnWriteArrayList<Run>()

    /**
     * One start of the job, from [onStartJob] to its end, with all its state its own. When "Only on Wi-Fi" changes,
     * Bobbee+ schedules the job again, and Android stops the running one and starts the new one on this same object in
     * the same instant, while the stopped run's songs are still winding down. A flag left from the stopped run once
     * kept the new one from ever working or ending (downloads froze until the app's process died).
     */
    private class Run(val params: JobParameters) {
        /** Whether it waits for an unmetered network ("Only on Wi-Fi" as it was when the job was scheduled). */
        val unmetered = params.extras.getBoolean(EXTRA_UNMETERED, false)
        /** Which scheduling of the job it is, to tell the run Android stops (see [onStopJob]). */
        val stamp = params.extras.getLong(EXTRA_STAMP, 0L)
        /** Android stopped it ([onStopJob]): from then on it mustn't call jobFinished. */
        @Volatile var stopped = false
        /** Set (under [noteLock]) once it's ending: nothing posts the progress notification after that. */
        var ending = false
        val noteLock = Any()
        val gate = RunGate()
        val saved = AtomicInteger()
        val failed = AtomicInteger()
        /** Its workers, once they're set up: a song queued while they run gets one straight away (see [ensure]). */
        @Volatile var workers: Workers? = null
    }

    override fun onStartJob(params: JobParameters): Boolean {
        DownloadService.channel(this)
        val run = Run(params)
        android.util.Log.i(TAG, "download job starts (Wi-Fi only: ${run.unmetered})")
        // A user-initiated job must show its notification straight away.
        setNotification(params, DownloadService.NOTE_ID, RunNote.progress(this, stopIntent(this)), JOB_END_NOTIFICATION_POLICY_REMOVE)
        runs += run
        synchronized(lock) {
            current = run
            ended = false
            run.gate.start(0)
        }
        Plus.downloads.jobStarted()
        scope.launch { work(run) }
        return true
    }

    private suspend fun work(run: Run) {
        val downloads = Plus.downloads
        try {
            // "Only on Wi-Fi" as saved, not the stand-in before Bobbee+'s settings are read (Android can start the
            // job with the app closed); and Bobbee's own, so folders left out of the library stay out of matching.
            downloads.settings.loaded()
            Plus.bobbeeSettingsLoaded()
            getSystemService(NotificationManager::class.java).cancel(DownloadService.DONE_ID)
            // Pending files of ours are left over from a download that was cut off, as long as nothing is downloading
            // (a stopped run's songs may still be winding down).
            if (downloads.running.isEmpty()) downloads.clearPending()
            val saver = Saver(applicationContext, downloads.dao, Plus.userAgent(applicationContext), downloads::networkAllowed, Plus::filesNear)
            val workers = Workers(scope, DownloadService.WORKERS) { worker(run, downloads, saver) }
            run.workers = workers
            // Android drops notification updates that come too often: at most two a second.
            val notes = scope.launch { combine(downloads.jobs, downloads.progress) { _, _ -> }.sample(500).collect { refresh(run) } }
            try {
                while (!run.stopped) {
                    run.gate.round()
                    workers.fill()
                    workers.idle()
                    if (run.stopped) return
                    // Songs still to take: waiting ones, or a stopped run's songs winding down (they wait again in a moment).
                    val more = downloads.dao.nextWaiting() != null || downloads.running.isNotEmpty()
                    if (more && downloads.networkAllowed()) {
                        delay(1_000)
                        continue
                    }
                    val left = downloads.dao.activeCount()
                    // Ending is decided under the lock new songs take to reach this run (see [ensure]): a song queued now
                    // either sends the workers round again or schedules a new job, never falls between the two.
                    val over = synchronized(lock) {
                        if (run.gate.idle() == null) return@synchronized false
                        // Wi-Fi came back since the check above: go round again rather than end with songs it can take.
                        if (more && downloads.networkAllowed()) {
                            run.gate.start(0)
                            return@synchronized false
                        }
                        if (current === run) current = null
                        ended = true
                        synchronized(run.noteLock) { run.ending = true }
                        if (!run.stopped) finish(run, left)
                        true
                    }
                    if (over) return
                }
            } finally {
                notes.cancel()
            }
        } finally {
            runs -= run
        }
    }

    /** The run is over, with [left] songs still to do (they're waiting for Wi-Fi), or none. Called under [lock]. */
    private fun finish(run: Run, left: Int) {
        // None left, or none it can take (none waiting on a network it may use): it ends; opening Bobbee+ starts any again.
        if (left == 0 || Plus.downloads.networkAllowed()) {
            RunNote.done(this, run.saved.get(), run.failed.get())?.let { getSystemService(NotificationManager::class.java).notify(DownloadService.DONE_ID, it) }
            jobFinished(run.params, false)
            return
        }
        // Songs left, but only metered network and "Only on Wi-Fi": Android runs this job again once there's Wi-Fi.
        Plus.downloads.waitForWifiJob()
        if (run.unmetered || !Plus.downloads.settings.prefs.value.wifiOnly) {
            jobFinished(run.params, true)
        } else {
            // "Only on Wi-Fi" came on while this job (for any network) ran: it's replaced by one for Wi-Fi only.
            jobFinished(run.params, false)
            if (!schedule(this, unmetered = true)) Downloads.notifyWaiting(this, paused = false)
        }
    }

    private suspend fun worker(run: Run, downloads: Downloads, saver: Saver) {
        while (!run.stopped) {
            if (!downloads.networkAllowed()) break
            // Refused once this run is stopped (see [onStopJob]), so a song can't carry on for a run that's over.
            val song = downloads.claim(owner = run, stopped = { run.stopped }) { job ->
                // Always runs far enough to record how it ended, even if stopped before it got going.
                scope.launch(start = CoroutineStart.ATOMIC) {
                    when (downloads.run(job, saver)) {
                        JobState.Done -> run.saved.incrementAndGet()
                        JobState.Failed -> run.failed.incrementAndGet()
                        else -> {}
                    }
                }
            } ?: break
            song.join()
        }
    }

    /**
     * Android stopped the job: the network it needs went (Wi-Fi, with "Only on Wi-Fi"), the user stopped it from the
     * system's task manager, or Bobbee+ replaced it. Only that run stops; running songs go back to waiting. Android
     * runs the job again when it can (true), except when the user stopped it or Bobbee+ replaced it.
     */
    override fun onStopJob(params: JobParameters): Boolean {
        android.util.Log.i(TAG, "download job stopped by Android, reason ${params.stopReason}")
        // The parameters Android passes here are a copy of the run's own: the stamp says which run it is.
        val stamp = params.extras.getLong(EXTRA_STAMP, 0L)
        // No run with that stamp: nothing of this object's to stop (stopping another, live run would freeze it).
        val run = JobRuns.stopping(runs, stamp, { it.stamp }, { it.stopped }) ?: return false
        // Marked first, then its songs paused: a song claimed meanwhile is either paused here or refused (see
        // [Downloads.pauseRunning]).
        run.stopped = true
        synchronized(lock) {
            if (current === run) current = null
            ended = true
        }
        synchronized(run.noteLock) { run.ending = true }
        Plus.downloads.pauseRunning("job stopped by Android, reason ${params.stopReason}", owner = run)
        val left = Plus.downloads.jobs.value.any { it.jobState.active }
        return when (params.stopReason) {
            JobParameters.STOP_REASON_CANCELLED_BY_APP -> false
            JobParameters.STOP_REASON_USER -> {
                if (left) Downloads.notifyWaiting(this, paused = false)
                false
            }
            else -> {
                // The Wi-Fi this job needs went. Said from the reason, not the phone's network: that can still read as
                // Wi-Fi for a moment as Android stops the job.
                if (left && run.unmetered && params.stopReason == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY) Plus.downloads.waitForWifiJob()
                left
            }
        }
    }

    /** The network the job uses changed (Android tells user-initiated jobs). Downloads ask for the phone's network each time, so nothing to do. */
    override fun onNetworkChanged(params: JobParameters) {}

    /** Updates the progress notification, unless [run] is ending (see [Run.ending]). */
    private fun refresh(run: Run) {
        val n = RunNote.progress(this, stopIntent(this))
        synchronized(run.noteLock) {
            if (!run.ending) getSystemService(NotificationManager::class.java).notify(DownloadService.NOTE_ID, n)
        }
    }

    override fun onDestroy() {
        runs.forEach { r -> synchronized(r.noteLock) { r.ending = true } }
        synchronized(lock) { if (runs.any { it === current }) current = null }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "BobbeePlus"
        private const val JOB_ID = 7104
        private const val EXTRA_UNMETERED = "unmetered"
        private const val EXTRA_STAMP = "stamp"
        private val lock = Any()
        /** The run going now, in this process. Changed only under [lock]. */
        private var current: Run? = null
        /**
         * A run ended (it finished, or Android stopped it) and no job has been scheduled or started since. Android can go
         * on listing the ended job as pending for a moment, so [ensure] doesn't count on it then and schedules a new
         * one. Changed only under [lock].
         */
        private var ended = false

        /**
         * Makes sure waiting songs will download: the running job takes them on (with a free worker straight away), a
         * scheduled one will (when the network it needs is there), or a new job is scheduled, for Wi-Fi only with
         * [wifiOnly]. A job for the wrong network is replaced. False when Android refused (Bobbee+ isn't in front).
         */
        fun ensure(context: Context, wifiOnly: Boolean): Boolean = synchronized(lock) {
            val running = current
            val pending = if (ended) null else context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID)
            when (JobPlan.of(running?.unmetered, pending?.extras?.getBoolean(EXTRA_UNMETERED, false), wifiOnly)) {
                JobPlan.Action.Running -> if (running!!.gate.start(0)) {
                    schedule(context, wifiOnly)
                } else {
                    running.workers?.fill()
                    true
                }
                JobPlan.Action.Pending -> true
                JobPlan.Action.Schedule -> schedule(context, wifiOnly)
            }
        }

        /** Nothing is left to download: a job scheduled to start (waiting for Wi-Fi) is dropped. A running one isn't touched. */
        fun dropPending(context: Context) = synchronized(lock) {
            if (current == null) runCatching { context.getSystemService(JobScheduler::class.java).cancel(JOB_ID) }
        }

        /** Schedules the job (replacing any, which stops it if it's running). False when Android refused. */
        private fun schedule(context: Context, unmetered: Boolean): Boolean = synchronized(lock) {
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, DownloadJob::class.java))
                .setUserInitiated(true)
                .setRequiredNetworkType(if (unmetered) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                .setExtras(PersistableBundle().apply {
                    putBoolean(EXTRA_UNMETERED, unmetered)
                    putLong(EXTRA_STAMP, System.nanoTime())
                })
                .build()
            val ok = runCatching { context.getSystemService(JobScheduler::class.java).schedule(info) == JobScheduler.RESULT_SUCCESS }
                .onFailure { android.util.Log.w(TAG, "download job refused", it) }
                .getOrDefault(false)
            // What Android lists as pending now is this new job, to be counted on.
            if (ok) ended = false
            ok
        }

        private fun stopIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(context, 3, Intent(context, StopDownloads::class.java), PendingIntent.FLAG_IMMUTABLE)
    }
}

/** Which of a download job's runs Android is stopping. */
internal object JobRuns {
    /** The run [onStopJob][DownloadJob.onStopJob] was called for: the live one with [stamp]; null when there's none. */
    fun <R> stopping(runs: List<R>, stamp: Long, stampOf: (R) -> Long, stopped: (R) -> Boolean): R? =
        runs.firstOrNull { !stopped(it) && stampOf(it) == stamp }
}

/** What [DownloadJob.ensure] does, given the running job and the scheduled one (whether each is for Wi-Fi only; null: none). */
internal object JobPlan {
    enum class Action {
        /** The running job takes the songs on. */
        Running,
        /** The scheduled job will, when its network is there. */
        Pending,
        /** A new job (replacing one for the wrong network). */
        Schedule,
    }

    fun of(running: Boolean?, pending: Boolean?, wifiOnly: Boolean): Action = when {
        running != null -> if (running == wifiOnly) Action.Running else Action.Schedule
        pending != null && pending == wifiOnly -> Action.Pending
        else -> Action.Schedule
    }
}

/** The download notification's Stop, while [DownloadJob] runs: cancels every download. */
class StopDownloads : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Plus.downloads.cancelAll()
    }
}
