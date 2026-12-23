package com.panandafog.karting

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data object Error : Load<Nothing>
    data class Ready<T>(val items: List<T>) : Load<T>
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
    private var request: Job? = null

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
        club = value
        preferences.edit().putString("club", value.key).apply()
        race = null
        driver = null
        results = Load.Loading
        reload()
    }

    fun older() {
        val cursor = next ?: return
        val current = (history as? Load.Ready)?.items ?: return
        if (loadingMore) return
        val target = club
        loadingMore = true
        moreFailed = false
        request = viewModelScope.launch {
            try {
                val page = Archive.races(target, cursor)
                history = Load.Ready((current + page.races).distinctBy { it.id })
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
        race = value
        reload()
    }

    fun laps(value: Driver) { driver = value }

    fun back() {
        if (driver != null) {
            driver = null
        } else {
            request?.cancel()
            race = null
            results = Load.Loading
        }
    }

    fun reload() {
        request?.cancel()
        loadingMore = false
        val selected = race
        val target = club
        request = viewModelScope.launch {
            if (selected == null) {
                history = Load.Loading
                next = null
                moreFailed = false
                history = fetch {
                    val page = Archive.races(target)
                    next = page.next
                    page.races
                }
            } else {
                results = Load.Loading
                results = fetch { Archive.results(target, selected.id) }
            }
        }
    }

    private suspend fun <T> fetch(load: suspend () -> List<T>): Load<T> = try {
        Load.Ready(load())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Load.Error
    }
}
