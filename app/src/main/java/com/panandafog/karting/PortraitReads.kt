package com.panandafog.karting

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

// Shared by all profile, calendar and heat requests within one optional lookup.
internal class PortraitReads(private var remaining: Int) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PortraitReads>

    @Synchronized fun take(): Boolean {
        if (remaining <= 0) return false
        remaining--
        return true
    }
}

internal class PortraitArchive(private val now: () -> Long = System::currentTimeMillis) {
    private val resume = mutableMapOf<String, Long>()
    private val slot = Mutex()
    private var nextRead = 0L
    private val pages = Snapshots<String, ByteArray>(32, lifetime = 120_000L,
        budget = 2 * 1024 * 1024, weight = { it.size }, now = now)

    @Synchronized fun pause(host: String, retryAfter: String?) {
        val time = now()
        val seconds = retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        val until = when {
            seconds != null -> time + seconds.coerceAtMost((Long.MAX_VALUE - time) / 1000) * 1000
            retryAfter != null -> runCatching {
                ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }.getOrNull()
            else -> null
        }
        resume[host] = maxOf(resume[host] ?: 0L, until ?: (time + 60_000L))
    }

    @Synchronized private fun paused(host: String) = (resume[host] ?: 0L) > now()

    // Only public, optional reads use this cache. User-driven refreshes always go to the server.
    suspend fun load(host: String, key: String, budget: PortraitReads, fetch: () -> ByteArray): ByteArray =
        slot.withLock {
            currentCoroutineContext().ensureActive()
            pages[key]?.let { return@withLock it }
            if (paused(host) || !budget.take()) throw IOException("Portrait lookup paused")
            // Serialise misses across clubs to avoid bursts when several rows appear together.
            delay((nextRead - now()).coerceIn(0L, 300L))
            if (paused(host)) throw IOException("Portrait lookup paused")
            nextRead = now() + 300L
            val result = fetch()
            if (result.isNotEmpty()) pages[key] = result
            result
        }
}
