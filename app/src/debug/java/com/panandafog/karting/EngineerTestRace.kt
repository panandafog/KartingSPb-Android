package com.panandafog.karting

import android.os.SystemClock
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

// Waiting and racing use different collectors. They must observe the same heat and clock.
internal class EngineerTestRace(
    val title: String,
    val delayMs: Long = 0L,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    private val created = clock()
    private val id = "test-" + UUID.randomUUID()
    private val startSeconds = (System.currentTimeMillis() + delayMs) / 1000

    fun boards(): Flow<Board> = flow {
        while (true) {
            val elapsed = clock() - created
            val frame = board(elapsed, System.currentTimeMillis())
            emit(frame)
            if (frame.state == BoxPhase.FINISHED) break
            // Skip missed ticks after sleep. Never queue a backlog of old announcements.
            val next = (elapsed / 1000 + 1) * 1000
            delay(next - (clock() - created))
        }
    }

    fun board(elapsedMs: Long, now: Long): Board {
        if (elapsedMs < delayMs) {
            return Board(title, emptyList(), null, phase = BoxPhase.WAITING, raceID = id, received = now)
        }
        val sinceStart = elapsedMs - delayMs
        val elapsed = (sinceStart / 1000).coerceAtMost(720).toInt()
        val finished = elapsed == 720
        // Same 29 s / 31 s pattern as the iPhone's twelve-minute test.
        val odd = elapsed % 60 >= 29
        val laps = elapsed / 60 * 2 + if (odd) 1 else 0
        val crossing = now - sinceStart + (elapsed / 60 * 60 + if (odd) 29 else 0) * 1000L
        val previous = if (laps < 2) null else if (odd) 31_000 else 29_000
        val row = LiveRow(
            id = "test-driver", name = "TEST", kart = "17", position = 1, laps = laps,
            last = if (laps == 0) null else if (odd) 29_000 else 31_000,
            best = if (laps == 0) null else 29_000, previous = previous, publishedPrevious = previous,
            lapStart = if (finished) null else crossing, passing = crossing,
            duration = if (finished) null else if (odd) 31_000L else 29_000L
        )
        return Board(
            title, listOf(row), crossing, phase = if (finished) BoxPhase.FINISHED else BoxPhase.RUNNING,
            raceID = id, received = now, started = startSeconds, fastest = row.best,
            remaining = 24 - laps, seconds = 720 - elapsed, elapsed = elapsed, supportsLapProgress = true
        )
    }
}
