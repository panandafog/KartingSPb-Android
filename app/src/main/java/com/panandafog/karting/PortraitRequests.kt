package com.panandafog.karting

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.ConcurrentHashMap

// Waiting belongs to a visible row. Once started, the account owns the request
// so another row can reuse it even if the first row scrolls off screen.
internal class PortraitRequests<K : Any, V>(private val scope: CoroutineScope, limit: Int) {
    private val slots = Semaphore(limit)
    private val active = ConcurrentHashMap<K, Deferred<V>>()

    suspend fun load(key: K, fetch: suspend () -> V): V {
        currentCoroutineContext().ensureActive()
        active[key]?.let { return it.await() }
        slots.acquire()
        val task = scope.async(start = CoroutineStart.LAZY) { fetch() }
        val existing = active.putIfAbsent(key, task)
        if (existing != null) {
            task.cancel()
            slots.release()
            return existing.await()
        }
        task.invokeOnCompletion {
            active.remove(key, task)
            slots.release()
        }
        task.start()
        return task.await()
    }
}
