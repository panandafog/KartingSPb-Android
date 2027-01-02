package com.panandafog.karting

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// One cutoff for all requests, in seconds since the epoch. Only the labelled lap windows
// contribute to a driver's records. Points and short slices widen the list of identities.
internal enum class DirectoryWindow(val from: Int, val to: Int, val label: Int?) {
    ALL(0, 0, R.string.pilot_all_time),
    FORTNIGHT(14, 0, R.string.fortnight),
    MONTH(30, 14, R.string.pilot_days_14_30),
    QUARTER(90, 30, R.string.pilot_days_30_90),
    YEAR(365, 90, R.string.pilot_days_90_365),
    TODAY(1, 0, null),
    WEEK_BEFORE_TODAY(7, 1, null)
}

internal data class DirectorySlice(val window: DirectoryWindow, val points: Boolean = false) {
    val recordWindow get() = window.takeIf { !points && it.label != null }
    fun start(cutoff: Long) = if (window == DirectoryWindow.ALL) null else cutoff - window.from * 86400L
    fun end(cutoff: Long) = if (window == DirectoryWindow.ALL) null else cutoff - window.to * 86400L

    companion object {
        val plan = DirectoryWindow.entries.map { DirectorySlice(it) } +
            DirectoryWindow.entries.map { DirectorySlice(it, points = true) }
    }
}

internal class DirectoryRankings(private val club: Club) {
    private val lock = Mutex()
    private var cutoff = 0L
    private var attemptedAt = 0L
    // A caller can leave the screen between a successful read and publication.
    private var dirty = false
    private val responses = linkedMapOf<DirectorySlice, String>()
    private val times = mutableMapOf<DirectoryWindow, List<BoxRank>>()
    var loading by mutableStateOf(false)
        private set
    var partial by mutableStateOf(false)
        private set

    fun lapRecords() = responses.filterKeys { it.recordWindow != null }.values.toList()
    fun supplementary() = responses.filterKeys { it.recordWindow == null }.values.toList()

    fun best(person: String): Map<DirectoryWindow, BoxRank> = DirectoryWindow.entries.mapNotNull { window ->
        times[window]?.filter { it.person == person }?.minByOrNull { it.ms }?.let { window to it }
    }.toMap()

    suspend fun load(
        now: Long, refresh: Boolean, existing: Map<DirectoryWindow, String>,
        read: suspend (DirectorySlice, Long) -> String, publish: suspend () -> Unit
    ) = lock.withLock {
        val current = cutoff > 0 && now - cutoff in 0 until 600
        if (!dirty && !refresh && current && (responses.size == DirectorySlice.plan.size ||
                    (attemptedAt > 0 && now - attemptedAt in 0 until 60))) return@withLock
        if (!current || (refresh && !partial)) {
            cutoff = now
            attemptedAt = 0L
            dirty = false
            responses.clear()
            times.clear()
        }
        loading = true
        var failures = 0
        suspend fun publishPending() {
            if (!dirty) return
            publish()
            dirty = false
        }
        try {
            for (slice in DirectorySlice.plan) {
                currentCoroutineContext().ensureActive()
                if (slice in responses) continue
                try {
                    val raw = existing[slice.window]?.takeUnless { slice.points } ?: read(slice, cutoff)
                    if (raw.length + responses.values.sumOf { it.length } > 4 * 1024 * 1024) break
                    val rows = withContext(Dispatchers.Default) { BoxRank.decode(club, raw) }
                    responses[slice] = raw
                    slice.recordWindow?.let { times[it] = rows }
                    failures = 0
                    dirty = true
                } catch (e: CancellationException) { throw e }
                catch (_: RateLimited) { break }
                catch (_: Rejected) { break }
                catch (_: Exception) { if (++failures >= 3) break }
                if (slice.window == DirectoryWindow.YEAR && !slice.points) publishPending()
            }
            publishPending()
            attemptedAt = now
        } finally {
            partial = dirty || responses.size < DirectorySlice.plan.size
            loading = false
        }
    }
}
