package com.panandafog.karting

// A yellow marking belongs to one completed lap. Never infer a track-wide
// flag from a slow lap, a pause, or the first snapshot after a reconnect.
internal class EngineerCaution {
    private var previous: Board? = null
    private var lastPassing: Long? = null
    private var underYellow = false

    fun update(board: Board, now: Long): Boolean {
        if (board.heartbeat) return false
        val old = previous
        if (old != null && board.received < old.received) return false
        if (!board.fresh(now) || board.rows.isEmpty() || !board.running()) {
            previous = null
            return false
        }
        previous = board
        val stamp = board.lastPassing
        val reset = old == null || !old.sameHeat(board) || old.streamId != board.streamId ||
            board.received - old.received >= 90_000L
        return passing(stamp, stamp != null && board.yellowLapAt == stamp, now, reset)
    }

    fun passing(passing: Long?, yellow: Boolean, now: Long, reset: Boolean): Boolean {
        if (reset) {
            lastPassing = passing
            underYellow = yellow
            return false
        }
        if (passing == null || passing <= (lastPassing ?: 0L)) return false
        val announce = yellow && !underYellow && now - passing in -3_000L..15_000L
        lastPassing = passing
        underYellow = yellow
        return announce
    }

    private fun Board.running() = when (state) {
        BoxPhase.RUNNING, BoxPhase.WARMUP, BoxPhase.SNAPSHOT -> true
        else -> false
    }
}
