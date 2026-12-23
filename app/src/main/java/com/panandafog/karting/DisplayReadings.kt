package com.panandafog.karting

import com.panandafog.karting.DisplayField.*
import java.util.Locale
import kotlin.math.abs

internal enum class Tint { NORMAL, ACCENT, FASTER, SLOWER }

internal data class Reading(
    val field: DisplayField,
    val value: String,
    val tint: Tint = Tint.NORMAL,
    val label: Int = field.label,
    val gapLaps: Int? = null
)

internal class DisplayReadings(private val board: Board, private val row: LiveRow, private val now: Long) {
    val finished = board.state == BoxPhase.FINISHED
    val current = board.fresh(now)
    val status = when {
        finished -> null
        board.disconnected -> R.string.reconnect
        !current -> R.string.stale
        board.state == BoxPhase.PAUSED -> R.string.paused
        board.state == BoxPhase.STOPPED -> R.string.stopped
        else -> null
    }

    private fun progress(): Reading? {
        if (!current || finished) return null
        board.remaining?.let { return Reading(PROGRESS, it.toString(), label = R.string.laps_left) }
        val tick = if (board.state == BoxPhase.RUNNING) (now - board.received).coerceAtLeast(0) / 1000 else 0L
        val seconds = board.seconds?.let { (it - tick).coerceAtLeast(0) } ?: board.elapsed?.plus(tick) ?: return null
        return Reading(PROGRESS, String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60),
            label = if (board.seconds == null) R.string.elapsed_time else R.string.time_left)
    }

    fun read(field: DisplayField): Reading? {
        fun time(value: Int?) = value?.takeIf { it > 0 }?.let { Reading(field, lapTime(it)) }
        fun gap(ms: Int?, laps: Int?) = ms?.let { Reading(field, "+" + lapTime(it)) }
            ?: laps?.let { Reading(field, "", gapLaps = it) }
        fun difference(ms: Int) = Reading(field, (if (ms < 0) "−" else "+") + lapTime(abs(ms)),
            if (ms < 0) Tint.FASTER else if (ms > 0) Tint.SLOWER else Tint.NORMAL)
        return when (field) {
            POSITION -> row.position?.let { Reading(field, "P$it", Tint.ACCENT) }
            LAST -> time(row.last)
            BEST -> time(row.best)
            PREVIOUS -> time(row.previous)
            AVERAGE -> time(row.average)
            DELTA -> row.delta?.let(::difference)
            TO_BEST -> if (row.last != null && row.best != null) difference(row.last - row.best) else null
            PROGRESS -> progress()
            LEADER -> gap(row.gap, row.gapLaps)
            AHEAD -> gap(row.interval, row.intervalLaps)
            KART -> row.kart?.let { Reading(field, it, Tint.ACCENT) }
            LAPS -> if (row.hasLapCount) Reading(field, row.laps.toString()) else null
            PITS -> row.pits?.let { Reading(field, it.toString()) }
            RACE_BEST -> time(board.fastest)
            RACE_DELTA -> if (row.best != null && board.fastest != null) difference(row.best - board.fastest) else null
        }
    }

    fun visible(fields: List<DisplayField>): List<Reading> = fields.mapNotNull(::read).ifEmpty {
        if (finished) (DisplayLayout.FINISH.defaults + listOf(LAST, LAPS, KART)).mapNotNull(::read).take(4)
        else emptyList()
    }
}
