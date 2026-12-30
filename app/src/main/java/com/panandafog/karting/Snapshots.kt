package com.panandafog.karting

import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

// UI-thread snapshots. Capacity limits retained keys and weight limits large pages.
internal class Snapshots<K : Any, V : Any>(
    private val capacity: Int,
    private val lifetime: Long = 10 * 60_000L,
    private val budget: Int = Int.MAX_VALUE,
    private val weight: (V) -> Int = { 1 },
    private val now: () -> Long = SystemClock::elapsedRealtime
) {
    init { require(capacity > 0 && lifetime > 0 && budget > 0) }

    private data class Item<V>(val at: Long, val value: V, val cost: Int)
    private val items = LinkedHashMap<K, Item<V>>(capacity, .75f, true)
    private val pending = mutableMapOf<K, CompletableDeferred<V?>>()
    private var size = 0L

    operator fun get(key: K): V? {
        val item = items[key] ?: return null
        if (now() - item.at in 0 until lifetime) return item.value
        evict(key)
        return null
    }

    operator fun set(key: K, value: V) {
        evict(key)
        val cost = weight(value).coerceAtLeast(1)
        if (cost <= budget) {
            items[key] = Item(now(), value, cost)
            size += cost
            while (items.size > capacity || size > budget) evict(items.keys.first())
        }
        pending.remove(key)?.complete(value)
    }

    fun remove(key: K) {
        evict(key)
        pending.remove(key)?.cancel()
    }

    private fun evict(key: K) {
        size -= items.remove(key)?.cost ?: 0
    }

    suspend fun refresh(key: K, load: suspend () -> V): V {
        currentCoroutineContext().ensureActive()
        // Concurrent screens can share the request. If the initiating screen
        // goes away, a remaining reader takes over using its own coroutine.
        while (true) {
            val running = pending[key] ?: break
            running.await()?.let { return it }
        }
        val request = CompletableDeferred<V?>()
        pending[key] = request
        try {
            val value = load()
            currentCoroutineContext().ensureActive()
            if (pending[key] === request) this[key] = value
            // An edit may have supplied a newer value, or logout cancelled it.
            return checkNotNull(request.await())
        } catch (error: Throwable) {
            if (pending.remove(key, request)) {
                if (error is CancellationException && !currentCoroutineContext().isActive) request.complete(null)
                else request.completeExceptionally(error)
            }
            throw error
        }
    }
}

internal data class RankingKey(val club: Club, val karts: Boolean, val days: Int)
internal object PublicSnapshots {
    val rankings = Snapshots<RankingKey, List<Record>>(12, budget = 6000, weight = { it.size })
    val kartSamples = Snapshots<Pair<Club, Int>, List<KartPage>>(8, lifetime = 90_000,
        budget = 4 * 1024 * 1024, weight = { samples -> samples.sumOf { it.raw.length * 2 } })
    val profiles = Snapshots<Pair<Club, Long>, List<PilotProfile>>(16, budget = 4000,
        weight = { rows -> rows.sumOf { it.heats.size } })
    val primoKarts = Snapshots<Int, List<PrimoKart>>(4, budget = 5000,
        weight = { rows -> rows.sumOf { it.runs.size } })
    val primoGroups = Snapshots<Unit, List<PrimoGroup>>(1, budget = 2000,
        weight = { groups -> groups.sumOf { it.rows.size } })
}

internal fun <T> Load<T>.afterFailure(): Load<T> =
    if (this is Load.Ready) copy(stale = true) else Load.Error

// A snapshot can fill the screen immediately, but never suppresses a refresh.
@Composable
internal fun <K : Any, T> cachedList(
    cache: Snapshots<K, List<T>>, key: K, attempt: Any, load: suspend () -> List<T>
): Load<T> {
    var state by remember(cache, key) {
        mutableStateOf<Load<T>>(cache[key]?.let { Load.Ready(it) } ?: Load.Loading)
    }
    val request = LocalPageRefresh.current
    LaunchedEffect(cache, key, attempt) {
        if (state !is Load.Ready) state = Load.Loading
        val result = read { request.duringRefresh { cache.refresh(key, load) } }
        state = if (result == Load.Error) state.afterFailure() else result
    }
    return state
}
