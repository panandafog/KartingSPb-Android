package com.panandafog.karting

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Error : Load<Nothing>
    data class Ready<T>(val items: List<T>, val stale: Boolean = false) : Load<T>
}

class RacesModel(app: Application) : AndroidViewModel(app) {
    private val preferences = app.getSharedPreferences("navigation", 0)
    var club by mutableStateOf(Club.entries.find { it.key == preferences.getString("club", null) } ?: Club.PREMIUM)
        private set
    var next by mutableStateOf<Long?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var moreFailed by mutableStateOf(false)
        private set
    var history by mutableStateOf<Load<Race>>(Load.Loading)
        private set
    var race by mutableStateOf<Race?>(null)
        private set
    var results by mutableStateOf<Load<Driver>>(Load.Loading)
        private set
    var driver by mutableStateOf<Driver?>(null)
        private set
    private var historyRequest: Job? = null
    private var raceRequest: Job? = null
    private val pages = Snapshots<Club, Page>(Club.entries.size, budget = 2000, weight = { it.races.size })
    internal val heats = Snapshots<Pair<Club, Long>, List<Driver>>(16, budget = 8000,
        weight = { drivers -> drivers.sumOf { 1 + it.laps.size } })
    private var historyAt = 0L
    private var paginated = false

    fun refreshIfNeeded() {
        if (race == null && historyRequest?.isActive != true &&
            (history == Load.Error || android.os.SystemClock.elapsedRealtime() - historyAt >= 30_000)) reload()
    }

    init { reload() }

    fun openLive(value: Club) {
        if (value != club) select(value)
        else if (race != null) {
            driver = null
            back()
        }
    }

    fun select(value: Club) {
        if (club == value) return
        raceRequest?.cancel()
        history = Load.Loading
        historyAt = 0L
        paginated = false
        club = value
        preferences.edit { putString("club", value.key) }
        race = null
        driver = null
        results = Load.Loading
        reload()
    }

    fun older() {
        val cursor = next ?: return
        val current = (history as? Load.Ready)?.items ?: return
        if (loadingMore || historyRequest?.isActive == true) return
        val target = club
        loadingMore = true
        moreFailed = false
        historyRequest = viewModelScope.launch {
            try {
                val page = Archive.races(target, cursor)
                paginated = true
                history = Load.Ready((current + page.races).distinctBy { it.id }, (history as? Load.Ready)?.stale == true)
                next = page.next
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                moreFailed = true
            } finally {
                if (coroutineContext[Job]?.isActive == true) loadingMore = false
            }
        }
    }

    fun open(value: Race) {
        results = Load.Loading
        race = value
        reload()
    }

    fun laps(value: Driver) { driver = value }

    fun back() {
        if (driver != null) {
            driver = null
        } else {
            raceRequest?.cancel()
            race = null
            results = Load.Loading
        }
    }

    suspend fun refreshHistory() {
        if (race != null) return
        reload()
        historyRequest?.join()
    }

    fun reload() {
        val selected = race
        val target = club
        if (selected == null) {
            historyRequest?.cancel()
            loadingMore = false
            moreFailed = false
            val previous = history as? Load.Ready
            val cached = pages[target]
            history = previous ?: cached?.let { Load.Ready(it.races) } ?: Load.Loading
            if (previous == null) next = cached?.next
            historyRequest = viewModelScope.launch {
                val fresh = read {
                    val page = pages.refresh(target) { Archive.races(target) }
                    historyAt = android.os.SystemClock.elapsedRealtime()
                    val merged = if (paginated && previous != null) page.withOlder(previous.items) else null
                    if (merged == null) {
                        paginated = false
                        next = page.next
                    }
                    merged ?: page.races
                }
                history = if (fresh == Load.Error) history.afterFailure() else fresh
            }
        } else {
            raceRequest?.cancel()
            val key = target to selected.id
            results = heats[key]?.let { Load.Ready(it) } ?: results
            raceRequest = viewModelScope.launch {
                val fresh = read { heats.refresh(key) { Archive.results(target, selected.id) } }
                results = if (fresh == Load.Error) results.afterFailure() else fresh
            }
        }
    }
}
// Preserve previously paged rows only if the new first page still overlaps them.
internal fun Page.withOlder(previous: List<Race>): List<Race>? {
    if (next == null || races.isEmpty()) return null
    val anchor = previous.indexOfFirst { it.id == races.last().id }
    if (anchor < 0 || anchor == previous.lastIndex) return null
    return (races + previous.drop(anchor + 1)).distinctBy { it.id }
}
