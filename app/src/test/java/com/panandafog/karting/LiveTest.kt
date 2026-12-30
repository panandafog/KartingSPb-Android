package com.panandafog.karting

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveTest {
    @Test fun boardShowsPublishedMetadataAndClearsItOnTheNextHeat() {
        TimingStream("premium", direct = false).use { state ->
            val board = checkNotNull(state.apply("""{"id":91,"mode":0,"elapsed":75000,"pitlaneKarts":[4,-2,7,4]}"""))
            check(board.ranking == LiveOrder.POSITION)
            check(board.pitlaneKarts == listOf(4, 7))
            check(board.elapsed == 75)
            check(state.apply("""{"id":91,"mode":1}""")!!.ranking == LiveOrder.BEST_LAP)
            val next = checkNotNull(state.apply("""{"id":92}"""))
            check(next.ranking == null && next.pitlaneKarts.isEmpty() && next.elapsed == null)
        }
    }

    @Test fun raceClockAndFreshnessKeepTimingEventsSeparateFromLocalObservations() {
        val board = Board("Heat", emptyList(), 9000L, received = 10000L, phase = BoxPhase.RUNNING, seconds = 66)
        check(board.progressReading(12000L)?.value == "1:04")
        check(board.copy(state = BoxPhase.PAUSED).progressReading(12000L)?.value == "1:06")
        check(board.copy(seconds = null, elapsed = 119).progressReading(12000L)?.value == "2:01")
        check(board.copy(remaining = 4).progressReading(12000L)?.label == R.string.laps_left)
        check(board.progressReading(120000L) == null)
        check(board.copy(disconnected = true).progressReading(12000L) == null)
        check(board.copy(state = BoxPhase.FINISHED).progressReading(12000L) == null)
        check(board.latestTiming == LiveTimestamp(R.string.passing, 9000L))
        check(board.copy(lastSession = 9500L).latestTiming == LiveTimestamp(R.string.live_session_event, 9500L))
        check(board.copy(observedLap = true).latestTiming?.label == R.string.live_lap_observed)
        check(board.copy(observedLap = true, lastSession = 8000L).latestTiming?.at == 8000L)
        check(board.copy(lastPassing = null).latestTiming == null)
    }

    @Test fun directFrames() = TimingStream("premium", direct = true).use { state ->
        check(state.apply("ping") == null)
        val frame = """{"S":1,"T":1,"D":[{"D":12,"P":2,"K":"4","T":33012,"L":2},{"D":11,"P":1}]}"""
        val board = checkNotNull(state.apply(frame))
        check(board.rows.first().position == 1 && board.rows.last().last == 33012)
        check(board.rows.all { it.publicId == null } && board.lastPassing == null)
        check(state.apply(frame.replace("\"L\":2", "\"L\":3"))!!.lastPassing != null)
        check(state.apply(frame.replace("\"T\":1", "\"T\":2"))!!.lastPassing == null)
        check(state.apply("{}")!!.phase == BoxPhase.WAITING)
    }

    @Test fun liveClubs() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        val api = ActivityBox(JSONObject(File("../core/.build/checkouts/KartingCore/Resources/ActivityBoxVenues.json").readText()))
        runBlocking {
            for (club in api.clubs) {
                val endpoint = api.liveEndpoint(api.start(club))
                val frame = withTimeout(12000) { endpoint.boards().first() }
                println("${club.key} direct=${frame.phase} drivers=${frame.rows.size}")
            }
        }
    }
}
