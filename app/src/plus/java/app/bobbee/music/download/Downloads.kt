package app.bobbee.music.download

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.bobbee.music.online.OnlineProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Stops a running download so it waits to carry on later, rather than cancelling it: there's no Wi-Fi for it, or
 * Android stopped the downloads ([why], for the log).
 */
internal class Paused(val why: String = "no Wi-Fi") : CancellationException("Paused")

/**
 * The download queue, kept in downloads.db so it outlives the app: [DownloadService] works through it, two songs at a
 * time, with a notification, while the app is closed too. Progress is kept in memory (it changes many times a second).
 */
class Downloads(private val context: Context, private val scope: CoroutineScope, private val graph: app.bobbee.music.AppGraph) {
    private val db = DownloadDatabase.create(context)
    internal val dao = db.downloads()
    val settings = DownloadSettings(context, scope)

    init {
        // Downloads go over the network they may use: with "Only on Wi-Fi", the Wi-Fi network itself (see Net.network).
        Net.network = { if (!settings.prefs.value.wifiOnly) null else unmetered() ?: throw NoWifi() }
    }

    val jobs: StateFlow<List<JobEntity>> = dao.jobs().stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The sets songs were queued in, by id. */
    val groups: StateFlow<Map<Long, GroupEntity>> = dao.groups().map { g -> g.associateBy { it.id } }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private val lists = PlaylistAdd(graph, dao)

    /** How far each running job is, 0..1. */
    val progress = MutableStateFlow<Map<Long, Float>>(emptyMap())

    /** Saved YouTube songs: video id → its saved copy (the newest, when there are several formats). */
    val saved: StateFlow<Map<String, SavedEntity>> = dao.saved()
        .map { rows -> rows.sortedBy { it.at }.associateBy { it.videoId } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Running downloads: which run claimed each, and which were paused (see [RunningSongs]). */
    private val songs = RunningSongs()

    /** Running jobs, so one can be cancelled on its own. Added to only under [lock]. */
    internal val running: Map<Long, Job> get() = songs.byJob

    /** Taken to start a job and to cancel one, so a cancel can't fall between a job being claimed and it running. */
    private val lock = Mutex()

    /** Set by [resume]: jobs left half done are put back to waiting before any is claimed. */
    private var reset: Job? = null

    /** Jobs left half done when the app was stopped wait again; then the service runs if there's anything to do. */
    fun resume() {
        val reset = scope.launch { dao.resetUnfinished() }
        this.reset = reset
        scope.launch {
            reset.join()
            if (dao.activeCount() > 0) startService()
        }
        scope.launch {
            // Changes only: the first saved value isn't one (it would read as a change from the stand-in's "off").
            settings.prefs.filter { it.loaded }.map { it.wifiOnly }.distinctUntilChanged().drop(1).collect { on ->
                // Android 14 and later: the job is for the wrong network now, so it's replaced (songs on mobile data stop
                // and wait for Wi-Fi; songs waiting for Wi-Fi go now). Before 14: carry on if it was waiting for Wi-Fi.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    if (dao.activeCount() > 0) startService()
                } else if (!on && waitingForWifi.value) carryOn()
            }
        }
    }

    // ------------------------------------------------------------------------------------------- waiting for Wi-Fi

    /** Downloads are waiting for Wi-Fi ("Only on Wi-Fi", on mobile data): nothing runs, and Android says when it comes. */
    val waitingForWifi = MutableStateFlow(false)

    /**
     * While they wait: the phone is on Wi-Fi, but one marked metered (a phone's hotspot, say), which "Only on Wi-Fi"
     * doesn't count, so the reason says so (see [wifiReason]).
     */
    val onMeteredWifi = MutableStateFlow(false)
    private var netWatch: android.net.ConnectivityManager.NetworkCallback? = null
    private val connectivity get() = context.getSystemService(android.net.ConnectivityManager::class.java)

    /** Whether downloads may run on the network there is now: with "Only on Wi-Fi" on, not while it's metered. */
    internal fun networkAllowed(): Boolean = !settings.prefs.value.wifiOnly || unmetered() != null

    /** Whether the phone's network now is Wi-Fi marked metered. */
    private fun meteredWifiNow(): Boolean {
        val cm = connectivity
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
        return isMeteredWifi(caps)
    }

    /** The phone's network, if it's unmetered (Wi-Fi). */
    private fun unmetered(): android.net.Network? {
        val cm = connectivity
        val network = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        return network.takeIf { caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }
    }

    /** Android 14 and later: the download job started, so nothing waits for Wi-Fi now. */
    internal fun jobStarted() {
        stopWaiting()
        cancelWifiNote()
    }

    /** Android 14 and later: the download job stopped for want of Wi-Fi with songs left, so it says so until Wi-Fi comes. */
    internal fun waitForWifiJob() {
        waitingForWifi.value = true
        watchNetwork()
        scope.launch { notifyWifi(context, dao.activeCount(), onMeteredWifi.value) }
    }

    /**
     * Songs are waiting and the network is metered: nothing runs (no service, no wake lock) until Android says the
     * phone's network is unmetered, then the downloads start again. A notification says so meanwhile.
     */
    internal fun waitForWifi() {
        waitingForWifi.value = true
        watchNetwork()
        scope.launch { notifyWifi(context, dao.activeCount(), onMeteredWifi.value) }
    }

    /**
     * While downloads wait for Wi-Fi: follows the phone's network, to say when it's a metered Wi-Fi and, before Android
     * 14 (where nothing else will), to carry on once it's unmetered.
     */
    private fun watchNetwork() {
        onMeteredWifi.value = meteredWifiNow()
        synchronized(this) {
            if (netWatch != null) return
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                    meteredWifi(isMeteredWifi(caps))
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    ) carryOn()
                }

                override fun onLost(network: android.net.Network) = meteredWifi(false)
            }
            // The default network, as downloads use it; Android tells it at once.
            runCatching { connectivity.registerDefaultNetworkCallback(cb) }.onSuccess { netWatch = cb }
        }
    }

    private fun meteredWifi(on: Boolean) {
        if (onMeteredWifi.value == on) return
        onMeteredWifi.value = on
        if (waitingForWifi.value) scope.launch { notifyWifi(context, dao.activeCount(), on) }
    }

    private fun stopWaiting() {
        synchronized(this) {
            waitingForWifi.value = false
            onMeteredWifi.value = false
            netWatch?.let { cb -> runCatching { connectivity.unregisterNetworkCallback(cb) } }
            netWatch = null
        }
    }

    private fun carryOn() {
        scope.launch { if (dao.activeCount() > 0) startService() else { stopWaiting(); cancelWifiNote() } }
    }

    private fun cancelWifiNote() = context.getSystemService(NotificationManager::class.java).cancel(DownloadService.WAIT_ID)

    /** Starts the downloads if any are waiting (the app has come to the front, where Android always allows it). */
    fun kick() {
        scope.launch { if (dao.activeCount() > 0) startService() }
    }

    /**
     * Queues [songs] as [as_] (each once per folder while it's still waiting or running), into [folder]
     * (`Music/<name>/`, or null for by artist and album) and [list]. [set] names a playlist, album or "Download all"
     * (they show under it on the Downloads screen, and keep its order). Returns how many were queued.
     */
    suspend fun enqueue(
        songs: List<Song>,
        as_: DownloadAs,
        again: Boolean = false,
        folder: String? = null,
        list: ListChoice = ListChoice.None,
        set: String? = null,
    ): Int {
        require(folder == null || Meta.underMusic(folder)) { "Not a folder under Music: $folder" }
        // As the phone spells it, if it's there already (its storage ignores case).
        @Suppress("NAME_SHADOWING") val folder = folder?.let { withContext(kotlinx.coroutines.Dispatchers.IO) { Folders.spelt(it) } }?.takeIf { Meta.underMusic(it) } ?: folder
        val pending = dao.pendingKeys().toHashSet()
        // Each song once, at its first place in the list.
        val fresh = songs.withIndex().distinctBy { it.value.videoId }.filter { "${it.value.videoId}/${as_.format.name}/${folder.orEmpty().lowercase()}" !in pending }
        if (fresh.isEmpty()) return 0
        val playlistId = lists.target(list)
        val groupId = if (set != null || folder != null || playlistId != null) {
            dao.insertGroup(GroupEntity(name = set ?: songs.first().title, folder = folder, playlistId = playlistId, isSet = set != null, size = songs.size))
        } else null
        dao.insert(fresh.map { (i, s) ->
            JobEntity(
                videoId = s.videoId, title = s.title, artist = s.artist, thumbUrl = s.thumbUrl, durationMs = s.durationMs,
                format = as_.format.name, mp3Kbps = as_.mp3Kbps, albumName = s.album?.name, albumArtist = s.album?.artist,
                trackNo = s.album?.number, trackTotal = s.album?.total, again = again, groupId = groupId, place = i,
            )
        })
        startService()
        return fresh.size
    }

    fun retry(job: JobEntity) = scope.launch {
        dao.update(job.copy(state = JobState.Waiting.name, progress = null, note = null, retry = false, finished = null))
        startService()
    }

    /** Every failed or cancelled one that can be tried again. */
    fun retryAll() = scope.launch {
        jobs.value.filter { it.jobState == JobState.Failed && it.retry }.forEach {
            dao.update(it.copy(state = JobState.Waiting.name, progress = null, note = null, retry = false, finished = null))
        }
        startService()
    }

    /** "Download again" / "Download anyway": a song that was skipped as already there, saved afresh. */
    fun again(job: JobEntity) = scope.launch {
        dao.update(job.copy(state = JobState.Waiting.name, progress = null, note = null, again = true, found = null, finished = null))
        startService()
    }

    /** A set's failed songs that can be tried again. */
    fun retryGroup(groupId: Long) = scope.launch {
        dao.jobsOf(groupId).filter { it.jobState == JobState.Failed && it.retry }.forEach {
            dao.update(it.copy(state = JobState.Waiting.name, progress = null, note = null, retry = false, finished = null))
        }
        startService()
    }

    /** "Download skipped songs anyway": a set's songs that were already in the library, downloaded all the same. */
    fun againGroup(groupId: Long) = scope.launch {
        dao.jobsOf(groupId).filter { it.jobState == JobState.Skipped }.forEach {
            dao.update(it.copy(state = JobState.Waiting.name, progress = null, note = null, again = true, found = null, finished = null))
        }
        startService()
    }

    /** Stops a set: its waiting songs don't start, its running ones stop where they are. */
    fun cancelGroup(groupId: Long) = scope.launch {
        lock.withLock {
            dao.cancelWaitingOf(groupId, System.currentTimeMillis())
            val ids = dao.jobsOf(groupId).mapTo(HashSet()) { it.id }
            running.filterKeys { it in ids }.values.forEach { it.cancel() }
        }
        afterCancel()
    }

    /** Takes a set's finished songs off the list (their files stay). */
    fun clearGroup(groupId: Long) = scope.launch { dao.clearFinishedOf(groupId); dao.dropEmptyGroups() }

    /** A song YouTube has no stream of the format for: queued again in [format], in place of the failed one. */
    fun instead(job: JobEntity, format: DownloadFormat) = scope.launch {
        dao.update(job.copy(format = format.name, state = JobState.Waiting.name, progress = null, note = null, retry = false, finished = null))
        startService()
    }

    /** Stops [job]: a waiting one doesn't start, a running one stops where it is. */
    fun cancel(job: JobEntity) = scope.launch {
        lock.withLock {
            val run = running[job.id]
            if (run != null) {
                run.cancel()
            } else {
                // As it is now, not as the screen last showed it: it may have started, or finished, since.
                val now = dao.job(job.id) ?: return@withLock
                if (now.jobState == JobState.Waiting) {
                    dao.update(now.copy(state = JobState.Failed.name, note = "Cancelled", retry = true, finished = System.currentTimeMillis()))
                }
            }
        }
        afterCancel()
    }

    fun cancelAll() = scope.launch {
        lock.withLock {
            dao.cancelWaiting(System.currentTimeMillis())
            running.values.forEach { it.cancel() }
        }
        afterCancel()
    }

    /**
     * A cancel left nothing to download: the wait for Wi-Fi ends, and its notification goes. On Android 14 and later a
     * job scheduled to start when Wi-Fi comes is dropped too (a running one ends by itself once its songs have stopped).
     */
    private suspend fun afterCancel() {
        if (dao.activeCount() == 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) DownloadJob.dropPending(context)
            stopWaiting()
            cancelWifiNote()
        }
    }

    /**
     * Android stopped the downloads (their time is up, or it stopped the job): running ones stop and wait to carry on.
     * With [owner], only the songs that run claimed. The caller marks its run stopped first (see [RunningSongs.pause]).
     */
    internal fun pauseRunning(why: String, owner: Any? = null) = songs.pause(why, owner)

    /** Takes a finished one off the list (its file stays). */
    fun remove(job: JobEntity) = scope.launch { dao.remove(job.id); dao.dropEmptyGroups() }

    fun clearFinished() = scope.launch { dao.clearFinished(); dao.dropEmptyGroups() }

    /**
     * Starts [DownloadService]. Android can refuse: from the background (Android 12 and later, when the app was started
     * for something else, such as the widget or a headset), or once its daily time for downloads is used up (Android 15
     * and later). The jobs then wait, and a notification offers to carry on. Waits for the settings to be read first, so
     * "Only on Wi-Fi" is the saved one (at a cold start it reads as off for a moment).
     */
    private suspend fun startService(): Boolean {
        settings.loaded()
        return startNow()
    }

    private fun startNow(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startJob()
    } else if (!networkAllowed()) {
        waitForWifi()
        false
    } else try {
        stopWaiting()
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        cancelWifiNote()
        true
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException is one of these.
        notifyWaiting(context, paused = false)
        false
    } catch (e: SecurityException) {
        notifyWaiting(context, paused = false)
        false
    }

    /**
     * Android 14 and later: makes sure the download job will run (see [DownloadJob]): straight away, or once there's
     * Wi-Fi with "Only on Wi-Fi" (a notification says so meanwhile). Android only schedules it with Bobbee+ in front;
     * otherwise the songs wait, and a notification offers to carry on.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun startJob(): Boolean {
        if (!DownloadJob.ensure(context, settings.prefs.value.wifiOnly)) {
            notifyWaiting(context, paused = false)
            return false
        }
        if (networkAllowed()) {
            stopWaiting()
            cancelWifiNote()
        } else {
            waitingForWifi.value = true
            watchNetwork()
            scope.launch { notifyWifi(context, dao.activeCount(), onMeteredWifi.value) }
        }
        return true
    }

    private var rescan: Job? = null

    /**
     * Takes the next waiting job and starts it through [start] (which returns its coroutine, not yet started). It's
     * marked running before it starts, under the lock cancelling takes too, so a cancel finds either a waiting job or
     * a running one, never one in between. For [owner] (a download job's run, or null), and refused once [stopped]
     * says that run has been stopped, checked with [pauseRunning] shut out, so a song can't slip in as its run stops.
     */
    internal suspend fun claim(owner: Any? = null, stopped: () -> Boolean = { false }, start: (JobEntity) -> Job): Job? {
        reset?.join()
        return claimNext(owner, stopped, start)
    }

    private suspend fun claimNext(owner: Any?, stopped: () -> Boolean, start: (JobEntity) -> Job): Job? = lock.withLock {
        if (stopped()) return@withLock null
        val job = dao.nextWaiting() ?: return@withLock null
        dao.setState(job.id, JobState.Downloading.name, null)
        val run = songs.add(job.id, owner, stopped) { start(job) }
        if (run == null) {
            // Its run stopped just now: the song waits for the next one.
            dao.setState(job.id, JobState.Waiting.name, null)
            return@withLock null
        }
        run
    }

    /** Runs [job] to the end, recording how it went, and returns that. Cancelling marks it cancelled; [Paused] sends it back to waiting. */
    internal suspend fun run(job: JobEntity, saver: Saver): JobState {
        // This download's coroutine, which a pause marks (see [pausing]).
        val me = kotlinx.coroutines.currentCoroutineContext()[Job]
        var group: GroupEntity? = null
        var shown = JobState.Downloading
        // The stage is written as it changes; the last write is waited for, so it can't land after the outcome.
        var stageWrite: Job? = null
        // Set once the file is in the library: from then on it's done, even if a cancel comes before it's recorded.
        var published: Outcome? = null
        suspend fun record(outcome: Outcome): JobState {
            stageWrite?.join()
            val now = System.currentTimeMillis()
            // listItem as it is now: a song skipped before and downloaded anyway is already in the playlist.
            val listItem = dao.job(job.id)?.listItem ?: job.listItem
            val (state, listPath) = when (outcome) {
                is Outcome.Saved -> {
                    dao.update(job.copy(state = JobState.Done.name, title = outcome.tags.title, artist = outcome.tags.artist, note = outcome.path, progress = null, finished = now, again = false, found = null, listItem = listItem))
                    JobState.Done to outcome.path
                }
                is Outcome.Copied -> {
                    dao.update(job.copy(state = JobState.Done.name, title = outcome.tags.title, artist = outcome.tags.artist, note = outcome.path, progress = null, finished = now, again = false, found = outcome.found.name, listItem = listItem))
                    // The playlist gets the file it was copied from, as the library already knows it.
                    JobState.Done to outcome.from
                }
                is Outcome.Skipped -> {
                    dao.update(job.copy(state = JobState.Skipped.name, title = outcome.tags.title, artist = outcome.tags.artist, note = outcome.path, progress = null, finished = now, found = outcome.found.name, listItem = listItem))
                    JobState.Skipped to outcome.path
                }
            }
            if (outcome !is Outcome.Skipped) {
                // Into the library straight away (one scan for a run of downloads finishing together).
                rescan?.cancel()
                rescan = scope.launch {
                    delay(1_500)
                    graph.library.rescan()
                }
            }
            val g = group
            if (g?.playlistId != null) {
                runCatching { lists.add(job.copy(listItem = listItem), g, listPath) }
            }
            return state
        }
        try {
            // Inside the handling below, so a pause or cancel that came before it got going is still recorded.
            group = withContext(NonCancellable) {
                dao.setState(job.id, JobState.Downloading.name, null)
                job.groupId?.let { dao.group(it) }
            }
            val outcome = saver.save(job, group, settings.prefs.value.lyrics, published = { published = it }) { state, p ->
                progress.update { m -> if (p == null) m - job.id else m + (job.id to p) }
                if (state != shown) {
                    shown = state
                    val before = stageWrite
                    stageWrite = scope.launch { before?.join(); dao.setState(job.id, state.name, null) }
                }
            }
            return withContext(NonCancellable) { record(outcome) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val saved = published
                // Converting stops with an exception of its own, so the job's mark counts, not the exception.
                val paused = me?.let { songs.pausedWhy(it) } ?: (e as? Paused)?.why
                when {
                    saved != null -> record(saved)
                    paused != null -> {
                        android.util.Log.i("BobbeePlus", "download ${job.id} waits ($paused)")
                        stageWrite?.join()
                        dao.update(job.copy(state = JobState.Waiting.name, progress = null))
                    }
                    else -> {
                        stageWrite?.join()
                        dao.update(job.copy(state = JobState.Failed.name, note = "Cancelled", retry = true, progress = null, finished = System.currentTimeMillis()))
                    }
                }
            }
            throw e
        } catch (e: Throwable) {
            val paused = me?.let { songs.pausedWhy(it) }
            if (paused != null) {
                // Stopped by the pause, and it surfaced as an error (a closed stream, say): it waits, as the others do.
                android.util.Log.i("BobbeePlus", "download ${job.id} waits ($paused)")
                withContext(NonCancellable) { stageWrite?.join(); dao.update(job.copy(state = JobState.Waiting.name, progress = null)) }
                return JobState.Waiting
            }
            return failed(job, e, stageWrite)
        } finally {
            progress.update { it - job.id }
        }
    }

    /** Records why [job] failed, and returns that it did. */
    private suspend fun failed(job: JobEntity, e: Throwable, stageWrite: Job?): JobState {
        // The row says why in a line; the log keeps what it was.
        android.util.Log.w("BobbeePlus", "download ${job.id} failed: ${failureLog(e)}", e)
        if (e is NoStream) {
            stageWrite?.join()
            // Trying again won't help; the row offers the other format instead.
            dao.update(job.copy(state = JobState.Failed.name, note = e.message, retry = false, progress = null, finished = System.currentTimeMillis()))
            return JobState.Failed
        }
        stageWrite?.join()
        val p = OnlineProblem.of(e)
        // The extractor's and the network's troubles in their one-line form; Bobbee+'s own (converting, saving) as they are.
        val note = if (p == OnlineProblem.Other && e !is org.schabi.newpipe.extractor.exceptions.HttpResponseException && !e.message.isNullOrBlank()) e.message!!.take(160) else p.message
        dao.update(job.copy(state = JobState.Failed.name, note = note, retry = p.retry || p == OnlineProblem.Other, progress = null, finished = System.currentTimeMillis()))
        return JobState.Failed
    }

    /**
     * Bobbee+'s files left pending in the library by a download stopped while it was being saved (the app was closed
     * then): removed, so trying again gets the plain name rather than "Song (1)". So is what it had made of the song by
     * then, in the cache. Only while nothing is downloading.
     */
    internal fun clearPending() {
        Saver.work(context).listFiles()?.forEach { it.delete() }
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val where = "${MediaStore.MediaColumns.IS_PENDING}=1 AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?"
        val args = arrayOf(context.packageName)
        val ids = ArrayList<Long>()
        runCatching {
            val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                resolver.query(
                    collection, arrayOf(MediaStore.MediaColumns._ID),
                    Bundle().apply {
                        putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, where)
                        putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    },
                    null,
                )
            } else {
                @Suppress("DEPRECATION")
                resolver.query(MediaStore.setIncludePending(collection), arrayOf(MediaStore.MediaColumns._ID), where, args, null)
            }
            cursor?.use { while (it.moveToNext()) ids += it.getLong(0) }
        }
        ids.forEach { id -> runCatching { resolver.delete(ContentUris.withAppendedId(collection, id), null, null) } }
    }

    companion object {
        /** [e]'s class and message, then each of its causes', for the log: "a.B: message / caused by c.D: message". */
        internal fun failureLog(e: Throwable): String =
            generateSequence(e) { it.cause }.take(8).joinToString(" / caused by ") { "${it.javaClass.name}: ${it.message ?: "(no message)"}" }

        /**
         * "Downloads waiting": Android wouldn't let them run in the background ([paused] when its daily time for them ran
         * out partway). Tapping it opens Bobbee+, which carries on.
         */
        fun notifyWaiting(context: Context, paused: Boolean) {
            DownloadService.channel(context)
            val open = PendingIntent.getActivity(
                context, 2,
                Intent(context, app.bobbee.music.MainActivity::class.java).putExtra(Plus.EXTRA_OPEN_DOWNLOADS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val note = NotificationCompat.Builder(context, DownloadService.CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(if (paused) "Downloads paused" else "Downloads waiting")
                .setContentText(if (paused) "Android's time for background downloads is up for today. Tap to carry on" else "Tap to carry on")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            runCatching { context.getSystemService(NotificationManager::class.java).notify(DownloadService.WAIT_ID, note) }
        }

        /** Why downloads are waiting: for Wi-Fi, and if the phone is on a metered Wi-Fi ([metered]), that it doesn't count. */
        fun wifiReason(metered: Boolean): String = if (metered) "Waiting for Wi-Fi · this Wi-Fi is metered" else "Waiting for Wi-Fi"

        /** Whether [caps] are a Wi-Fi network's that's marked metered. */
        internal fun isMeteredWifi(caps: android.net.NetworkCapabilities) =
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

        /**
         * "Waiting for Wi-Fi": [left] songs wait for an unmetered network, and carry on by themselves when there is one;
         * [metered]: the phone is on a Wi-Fi marked metered, which doesn't count.
         */
        fun notifyWifi(context: Context, left: Int, metered: Boolean) {
            DownloadService.channel(context)
            val open = PendingIntent.getActivity(
                context, 2,
                Intent(context, app.bobbee.music.MainActivity::class.java).putExtra(Plus.EXTRA_OPEN_DOWNLOADS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val note = NotificationCompat.Builder(context, DownloadService.CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(wifiReason(metered))
                .setContentText("${if (left == 1) "1 song" else "$left songs"} to download, once you're on Wi-Fi (Settings › Downloads)")
                .setContentIntent(open)
                .setSilent(true)
                .build()
            runCatching { context.getSystemService(NotificationManager::class.java).notify(DownloadService.WAIT_ID, note) }
        }
    }
}

/**
 * The downloads running now: by job id, which run claimed each (so stopping one run stops only its songs), and which
 * a pause stopped. A song is added only while its run is still going, checked with [pause] shut out, so a song is
 * either added before a run's stop (and paused by it) or refused, never left going for a run that's over.
 */
internal class RunningSongs {
    private val songs = ConcurrentHashMap<Long, Job>()
    val byJob: Map<Long, Job> get() = songs

    /** Which run claimed each running download. */
    private val owners = ConcurrentHashMap<Job, Any>()

    /**
     * Downloads stopped by [pause] (and why), which go back to waiting however their stopping shows itself. Kept by
     * the download's own coroutine, not the job's id, so a mark left by a pause that came as a song finished can't label
     * a later cancel or failure of the same song as a pause; it goes when the coroutine does.
     */
    private val pausing = ConcurrentHashMap<Job, String>()

    /** Held while a song is added and while [pause] stops songs. */
    private val gate = Any()

    /**
     * Starts the download [start] makes (not yet started) for job [id], claimed by [owner], unless [stopped] says its
     * run is over (then null, and it isn't started).
     */
    fun add(id: Long, owner: Any?, stopped: () -> Boolean, start: () -> Job): Job? {
        val run = synchronized(gate) {
            if (stopped()) return null
            val r = start()
            songs[id] = r
            if (owner != null) owners[r] = owner
            // Started here: a pause from now on finds it running.
            r.start()
            r
        }
        run.invokeOnCompletion {
            songs.remove(id, run)
            owners.remove(run)
            pausing.remove(run)
        }
        return run
    }

    /** Stops the running downloads [owner] claimed (all, for null) so they wait again. Its run is marked stopped first. */
    fun pause(why: String, owner: Any? = null) = synchronized(gate) {
        songs.values.forEach { run ->
            if (owner == null || owners[run] === owner) {
                pausing[run] = why
                run.cancel(Paused(why))
            }
        }
    }

    /** Why [run] was paused, if it was (and forgets it). */
    fun pausedWhy(run: Job): String? = pausing.remove(run)
}
