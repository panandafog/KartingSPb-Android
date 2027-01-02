package com.panandafog.karting

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object WidgetUpdates {
    private val locks = Club.entries.associateWith { Mutex() }
    private val running = mutableSetOf<WidgetQuery>()
    private val lastFinish = mutableMapOf<Club, Pair<String, Long>>()

    fun redraw(context: Context, club: Club) {
        WidgetStore(context).all().filter { it.club == club }.forEach { render(context, it) }
    }

    // Both first placement and reconfiguration should show an empty *loading*
    // state while we are still finding out whether this club has a linked profile.
    fun bind(context: Context, instance: WidgetInstance) {
        val result = WidgetStore(context).read(instance.query)
        val refresh = instance.kind != WidgetKind.ACTIONS && result?.fresh(instance.query, Instant.now().epochSecond) != true
        render(context, instance, result, pending = refresh && result == null)
        if (refresh) schedule(context, instance.club)
    }

    fun render(context: Context, instance: WidgetInstance,
               snapshot: WidgetResult? = WidgetStore(context).read(instance.query), pending: Boolean = false) {
        val result = snapshot?.shown(instance.options.limit)
        val loading = pending || instance.query in running
        val data = result?.copy(loading = loading) ?: WidgetResult(WidgetStats(instance.club), 0, loading = loading)
        renderStats(context, instance, data)
    }

    // Only the first add, a user refresh or a detected finish schedules a job.
    // No periodic scanning of the clubs or background Live connections.
    fun schedule(context: Context, club: Club, manual: WidgetInstance? = null, finish: Boolean = false, retry: Boolean = false) {
        if (manual != null && (manual.club != club || manual.query in running)) return
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val jobId = if (manual != null) 100_000 + manual.id else 7300 + club.ordinal * 4 + when {
            retry -> 3
            finish -> 2
            else -> 0
        }
        // A running job has already taken its list of queries. If a widget is
        // reconfigured while it runs, queue a follow-up for the new selection.
        val nextId = if (!finish && manual == null && running.any { it.club == club } &&
            scheduler.getPendingJob(jobId) != null) jobId + 1 else jobId
        val queued = scheduler.getPendingJob(nextId)
        if (queued != null && (manual == null || queued.extras.getString("query") == manual.query.key)) return
        val extras = PersistableBundle().apply {
            putString("club", club.key)
            manual?.let {
                putInt("widget", it.id)
                putString("query", it.query.key)
            }
            putBoolean("finish", finish)
            putBoolean("retry", retry)
        }
        val delay = when {
            retry -> 60_000L
            finish -> 10_000L
            else -> 0L
        }
        val job = JobInfo.Builder(nextId, ComponentName(context, WidgetRefreshService::class.java))
            .setExtras(extras)
            .setMinimumLatency(delay)
            .setOverrideDeadline(delay + if (manual != null) 0 else 4_000L)
            .build()
        // Android limits the number of pending jobs an application may create.
        val scheduled = try {
            scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
        } catch (_: IllegalStateException) {
            false
        }
        if (!scheduled) {
            redraw(context, club)
        } else if (manual != null) {
            // Show feedback even if Android delays binding the service. Keep the saved result.
            render(context, manual, pending = true)
        }
    }

    fun finished(context: Context, club: Club, board: Board) {
        if (board.state != BoxPhase.FINISHED || board.disconnected) return
        val id = "${board.heatKey}/${board.actualStart}/${board.title}"
        val now = Instant.now().epochSecond
        val previous = lastFinish[club]
        if (previous != null && previous.first == id && now - previous.second in 0..600) return
        lastFinish[club] = id to now
        if (WidgetStore(context).all().any { it.club == club && it.kind != WidgetKind.ACTIONS }) {
            schedule(context, club, finish = true)
        }
    }

    // The launcher, a refresh button and the visible app can request the same data at once.
    suspend fun refresh(
        sessions: ClubSessions, club: Club, force: Boolean, book: PilotBook? = null,
        warm: Boolean = false, finish: Boolean = false, manual: WidgetInstance? = null
    ): Boolean = locks.getValue(club).withLock {
        val app = sessions.app
        val store = WidgetStore(app)
        val instances = store.all().filter { it.club == club }
        val queries = instances.map { it.query }.filter { it.feed != WidgetFeed.ACTIONS }.toMutableSet()
        if (manual != null) queries.retainAll(setOf(manual.query))
        if (warm) queries += WidgetQuery(club, WidgetFeed.PROFILE, WidgetPeriod.ALL)
        val owner = store.generation(club)
        val source = WidgetSources(sessions, club, force, book)
        var changed = false
        for (query in queries.sortedBy { it.feed.ordinal }) {
            currentCoroutineContext().ensureActive()
            if (owner != store.generation(club)) break
            val previous = store.read(query)
            val now = Instant.now().epochSecond
            if (!force && previous?.fresh(query, now) == true) continue
            // A finish changes personal results and rankings. Rebuilding the entire
            // fleet on every finish would generate one additional request per kart.
            if (finish && query.feed == WidgetFeed.KARTS && previous?.fresh(query, now) == true) continue
            running.add(query)
            try {
                if (previous == null || force && !finish) {
                    instances.filter { it.query == query }.forEach { render(app, it) }
                }
                val result = loadWidgetResult(query, previous) { source.load(query, previous) }
                currentCoroutineContext().ensureActive()
                val saved = store.publish(query, owner, result, source.persistent || query.feed == WidgetFeed.KARTS)
                if (saved && !result.failed && query.feed in listOf(WidgetFeed.PROFILE, WidgetFeed.PRIMO_RACES) &&
                    previous?.stats != result.stats) changed = true
            } finally {
                running.remove(query)
                // A reconfiguration or navigation may have changed the club while fetching.
                if (instances.isNotEmpty()) store.all().filter { it.query == query }.forEach { render(app, it) }
            }
        }
        changed
    }

    // A visible profile can have fresher results than the widget. Also handle the
    // case where the normal cache declined to retain an oversized history.
    fun cached(context: Context, book: PilotBook, primo: PrimoAccount, history: BoxWidgetHistory) {
        val store = WidgetStore(context)
        val club = book.club
        val target = book.target
        val query = WidgetQuery(club, WidgetFeed.PROFILE, WidgetPeriod.ALL)
        val previous = store.read(query)
        val snapshot = when {
            target != null -> {
                val profile = book.account.cachedMember(target) ?: return
                val rows = book.account.historyPages[target] ?: book.personalRaces.takeIf { it.isNotEmpty() }
                if (rows == null && previous?.stats?.samples?.isNotEmpty() == true) return
                history.stats(profile, rows)
            }
            club == Club.PRIMO -> {
                val data = primo.directory?.profilePages?.get(PrimoProfileKey(null)) ?: return
                WidgetStats.primo(data, WidgetStats.MAX)
            }
            book.myArchiveId != null -> {
                val profile = PublicSnapshots.profiles[club to requireNotNull(book.myArchiveId)]?.firstOrNull() ?: return
                WidgetStats.archive(club, profile, limit = WidgetStats.MAX)
            }
            else -> return
        }
        if (snapshot == previous?.stats || query in running || previous?.failed == true) return
        val complete = snapshot.samples.isNotEmpty() || snapshot.races == "0"
        val persistent = when {
            target != null -> book.account.remembered(target)
            club == Club.PRIMO -> primo.saved
            else -> true
        }
        store.publish(query, store.generation(club), WidgetResult(snapshot, if (complete) Instant.now().epochSecond else 0), persistent)
        redraw(context, club)
    }
}

class WidgetRefreshService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val club = Club.entries.firstOrNull { it.key == params.extras.getString("club") } ?: return false
        val manual = params.extras.getInt("widget").takeIf { it > 0 }?.let { id ->
            val kind = WidgetKind.installed(this, id) ?: return false
            WidgetStore(this).instance(id, kind).takeIf { it.club == club && it.query.key == params.extras.getString("query") }
                ?: return false
        }
        val finish = params.extras.getBoolean("finish")
        val retry = params.extras.getBoolean("retry")
        jobs[params.jobId] = scope.launch {
            val sessions = ClubSessions.acquire(application)
            try {
                val updated = WidgetUpdates.refresh(sessions, club, force = finish || manual != null,
                    finish = finish, manual = manual)
                // A timing service can publish the final protocol a little later.
                if (!updated && finish && !retry) {
                    WidgetUpdates.schedule(application, club, finish = true, retry = true)
                }
            } finally {
                sessions.release()
                if (jobs.remove(params.jobId, coroutineContext[Job])) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return false
    }

    override fun onDestroy() {
        jobs.clear()
        scope.cancel()
        super.onDestroy()
    }
}

@Composable
internal fun SyncClubStats(books: Map<Club, PilotBook>, selected: Club, sessions: ClubSessions) {
    val context = LocalContext.current.applicationContext
    val book = books.getValue(selected)
    val primo = sessions.primo
    val history = remember(book) { BoxWidgetHistory(selected) }
    val owner = book.account.sessionScope(selected)
    val archive = if (book.signedIn) null else book.myArchiveId
    val directory = if (selected == Club.PRIMO) primo.directory else null
    val profile = if (book.account.club == book.target) book.account.profile else null
    var resume by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resume++ }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (owner === book.account.sessionScope(selected)) WidgetUpdates.cached(context, book, primo, history)
    }
    val restoring = primo.saved && primo.directory == null && primo.busy
    LaunchedEffect(book, archive, directory, profile, book.personalRaces, resume, restoring) {
        val instances = WidgetStore(context).all()
        instances.forEach { WidgetUpdates.render(context, it) }
        delay(600)
        val clubs = instances.map { it.club }.toSet() + selected
        for (club in clubs) launch {
            val pilot = books.getValue(club)
            if (club == Club.PRIMO && restoring) return@launch
            val warm = club == selected && (pilot.signedIn || pilot.myArchiveId != null || directory != null)
            if (warm || instances.any { it.club == club && it.kind != WidgetKind.ACTIONS }) {
                WidgetUpdates.refresh(sessions, club, force = false, book = pilot, warm = warm)
            }
        }
    }
}
