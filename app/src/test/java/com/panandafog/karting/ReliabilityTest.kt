package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.io.IOException

class ReliabilityTest {
    private val heat = Board("Heat", emptyList(), null)

    @Test fun timingTimesOutBothBeforeAndAfterTheFirstPacket() = runBlocking {
        for (sendFirst in listOf(false, true)) {
            var closed = false
            val frames = flow {
                try {
                    if (sendFirst) emit(heat)
                    awaitCancellation()
                } finally { closed = true }
            }
            val received = mutableListOf<Board>()
            val error = runCatching {
                withTimeout(3_000) {
                    frames.withFrameTimeout(if (sendFirst) 1_000 else 60, 60).toList(received)
                }
            }.exceptionOrNull()
            check(error is IOException && closed)
            check(received.size == if (sendFirst) 1 else 0)
        }
    }

    @Test fun cancellingAConsumerClosesTheStreamWithoutRetry() = runBlocking {
        var closed = false
        val frames = flow {
            try {
                emit(heat)
                awaitCancellation()
            } finally { closed = true }
        }
        check(frames.withFrameTimeout(1_000, 1_000).first() == heat)
        check(closed)
        check(flowOf(heat, heat).withFrameTimeout(1_000).count() == 2)
    }

    @Test fun repeatedRunningBoardsCannotKeepStaleLapsFresh() = runBlocking {
        val row = LiveRow("12", "Alex", "4", laps = 1)
        val first = Board("Rental", listOf(row), null, phase = BoxPhase.RUNNING, raceID = "7", received = 1000)
        val late = first.copy(received = 96_000)
        val change = late.copy(rows = listOf(row.copy(laps = 2)))
        val end = change.copy(state = BoxPhase.FINISHED)
        val output = flowOf(first, late, change, end).withFrameTimeout(1000, 1000).toList()
        check(output == listOf(first, change, end))
        check(!output.first().fresh(late.received) && output[1].fresh(late.received))
        for (phase in listOf(BoxPhase.WAITING, BoxPhase.PAUSED, BoxPhase.FINISHED, BoxPhase.STOPPED)) {
            val idle = first.copy(phase = phase, state = phase)
            check(flowOf(idle, idle.copy(received = 96_000)).withFrameTimeout(1000, 1000).count() == 2)
        }
    }

    @Test fun repeatedShortReconnectsCannotRenewAnOldLap() = runBlocking {
        val row = LiveRow("12", "Alex", "4", laps = 2, last = 32000)
        val first = Board("Rental", listOf(row), null, phase = BoxPhase.RUNNING, raceID = "7", received = 1000, streamId = 1)
        val replay = first.copy(received = 36_000, streamId = 2)
        val third = first.copy(received = 71_000, streamId = 3)
        val latest = flowOf(first, replay, third).guardReplays().last()
        check(latest.fresh(third.received))
        check(!latest.fresh(96_000))
        val change = third.copy(rows = listOf(row.copy(laps = 3)), received = 99_000)
        check(flowOf(first, replay, third, change).guardReplays().last() == change)
    }

    @Test fun idlePollsOnlyKeepTheTimeoutAliveWhileWaiting() = runBlocking {
        val row = LiveRow("12", "Alex", "4", laps = 2)
        val active = Board("Rental", listOf(row), null, state = BoxPhase.RUNNING, raceID = "7", received = 1000)
        val ping = Board("", emptyList(), null, state = BoxPhase.WAITING, heartbeat = true)
        val clear = ping.copy(heartbeat = false)
        val output = flowOf(ping, ping, active, ping, ping, clear, ping).withFrameTimeout(1000, 1000).toList()
        check(output == listOf(ping, ping, active, clear, ping))
    }

    @Test fun reconnectingAnUnnumberedRaceCannotRefreshTheSameTimedLapOrRestoreTheOldTarget() = runBlocking {
        val packet = """{"S":1,"N":"Rental","D":[{"D":12,"N":"Alex","P":1,"K":"4","T":33012,"L":3}]}"""
        fun read() = TimingStream("premium", direct = true).use { checkNotNull(it.apply(packet)) }
        val first = read().copy(received = 1000)
        val replay = read().copy(received = 99_000, localHeatKey = "local:Rental:99")
        val boards = flowOf(first, replay).guardReplays().toList()
        val latest = boards.last()
        check(latest.localHeatKey == replay.localHeatKey && !first.sameHeat(latest))
        check(!latest.fresh(replay.received))
        val next = replay.copy(rows = listOf(replay.rows.single().copy(laps = 1)))
        check(flowOf(first, next).guardReplays().last() == next)
    }

    @Test fun reconnectCannotReviveAnUnchangedStaleRace() = runBlocking {
        val row = LiveRow("12", "Alex", "4", laps = 2, last = 32000, previous = 33000, lapStart = 1000)
        val first = Board("Rental", listOf(row), 1000, phase = BoxPhase.RUNNING, raceID = "7", received = 1000, streamId = 1)
        val offline = Board("", emptyList(), null, disconnected = true, received = 96_000)
        val replay = first.copy(rows = listOf(row.copy(previous = null, lapStart = null)),
            lastPassing = null, received = 100_000, streamId = 2)
        val change = replay.copy(rows = listOf(row.copy(laps = 3)), received = 101_000)
        val boards = flowOf(first, offline, replay, change).guardReplays().toList()
        check(boards[1].disconnected)
        check(!boards[2].fresh(replay.received))
        check(boards[3].fresh(change.received))
        for (next in listOf(replay.copy(raceID = "8"), replay.copy(state = BoxPhase.FINISHED),
            replay.copy(phase = null), replay.copy(rows = listOf(row.copy(position = 2))))) {
            check(flowOf(first, offline, next).guardReplays().last() == next)
        }
    }

    @Test fun boundedResponsesAcceptTheLimitWithOrWithoutDeclaredLength() {
        val bytes = byteArrayOf(1, 2, 3)
        check(bytes.inputStream().readBounded(-1, 3).contentEquals(bytes))
        check(bytes.toResponseBody().bounded(3).bytes().contentEquals(bytes))
        check(runCatching { bytes.inputStream().readBounded(-1, 2) }.exceptionOrNull() is IOException)
        check(runCatching { bytes.inputStream().readBounded(10, 4) }.exceptionOrNull() is IOException)
        check(runCatching { bytes.toResponseBody().bounded(2) }.exceptionOrNull() is IOException)
    }
}
