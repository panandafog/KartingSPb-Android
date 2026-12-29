package com.panandafog.karting

import org.junit.Test

class EngineerCautionTest {
    private val t = 1_800_000_000_000L
    private val grid = Board("Heat", listOf(LiveRow("1")), null, state = BoxPhase.SNAPSHOT,
        received = t, streamId = 1, raceID = "7")

    private fun passing(offset: Long, yellow: Boolean = true) = grid.copy(
        state = BoxPhase.RUNNING, received = t + offset, lastPassing = t + offset,
        yellowLapAt = if (yellow) t + offset else null)

    @Test fun onlyAnnouncesTheFirstMarkedPassingUntilAnUnmarkedLap() {
        val caution = EngineerCaution()
        check(!caution.update(grid, t))
        check(caution.update(passing(1000), t + 1000))
        check(!caution.update(passing(1000), t + 1100))
        check(!caution.update(passing(2000), t + 2000))
        check(!caution.update(passing(1500, false).copy(received = t + 2100), t + 2100))
        check(!caution.update(passing(2500), t + 2500))
        check(!caution.update(passing(3000, false), t + 3000))
        check(caution.update(passing(4000), t + 4000))
    }

    @Test fun suppressesInitialAndMismatchedYellowAndHonoursFreshnessWindow() {
        val caution = EngineerCaution()
        check(!caution.update(passing(0), t))
        check(!caution.update(passing(1000), t + 1000))
        check(!caution.update(passing(2000).copy(yellowLapAt = t + 1000), t + 2000))
        for (lag in listOf(-3001L, -3000L, 15_000L, 15_001L)) {
            val fresh = EngineerCaution()
            check(!fresh.update(grid, t))
            val lap = passing(5000).copy(received = t + 5000 + lag)
            check(fresh.update(lap, lap.received) == (lag in -3000L..15_000L))
        }
    }

    @Test fun suppressesPauseResumeReconnectAndHeatBoundary() {
        for (interruption in listOf(grid.copy(state = BoxPhase.PAUSED), grid.copy(state = BoxPhase.FINISHED),
            grid.copy(disconnected = true), grid.copy(expiresAt = t), grid.copy(rows = emptyList()))) {
            val caution = EngineerCaution()
            check(!caution.update(grid, t))
            check(!caution.update(interruption, t))
            check(!caution.update(passing(1000), t + 1000))
        }
        for (frame in listOf(passing(1000).copy(streamId = 2), passing(1000).copy(raceID = "8"),
            passing(1000).copy(localHeatKey = "new"), passing(90_000))) {
            val caution = EngineerCaution()
            check(!caution.update(grid, t))
            check(!caution.update(frame, frame.received))
        }
    }

    @Test fun computesOnlySameLapAdjacentIntervalsAndUpdatesCachedStandings() {
        TimingStream("premium", direct = true).use { state ->
            val frame = """{"S":1,"T":1,"D":[{"D":11,"P":1,"L":3},
                {"D":12,"P":2,"L":3,"G":"+0.845"},{"D":13,"P":3,"L":3,"G":"+1.251"},
                {"D":14,"P":4,"L":2,"G":"+1 круг"}]}"""
            val board = checkNotNull(state.apply(frame))
            check(board.rows.map { it.ahead } == listOf(null, 845, 406, null))
            check(board.rows.map { it.behind } == listOf(845, 406, null, null))
            check(board.yellowLapAt == null)
            check(checkNotNull(state.apply(frame)).rows[1].behind == 406)
            check(checkNotNull(state.apply(frame.replace("+1.251", "+1.352"))).rows[1].behind == 507)
            val tie = checkNotNull(state.apply(frame.replace("\"P\":3", "\"P\":2")))
            check(tie.rows.all { it.ahead == null && it.behind == null })
        }
    }

    @Test fun aQualifyingGapIsNotAnIntervalEvenWithEqualLapCounts() {
        TimingStream("drive", direct = false).use { state ->
            val frame = """{"id":7,"mode":0,"drivers":[
                {"driver":{"id":11},"position":1,"laps":[{"number":3,"time":32123}]},
                {"driver":{"id":12},"position":2,"laps":[{"number":3,"time":32343,"gapTime":320}]}]}"""
            val race = checkNotNull(state.apply(frame))
            check(race.rows.map { it.ahead } == listOf(null, 320))
            check(race.rows.map { it.behind } == listOf(320, null))
            val qualifying = checkNotNull(state.apply(frame.replace("\"mode\":0", "\"mode\":1")))
            check(qualifying.rows.all { it.ahead == null && it.behind == null })
        }
    }

    @Test fun primoUsesPublishedIntervalsAndSuppressesLapDeficits() {
        TimingStream("primo", direct = false).use { state ->
            val grid = """grid||<tr data-id="r1" data-pos="1"><td data-type="laps">2</td></tr>""" +
                """<tr data-id="r2" data-pos="2"><td data-type="laps">2</td>""" +
                """<td data-type="int" data-id="gap">+0.734</td></tr>"""
            val race = checkNotNull(state.apply("init|r\n" + grid))
            check(race.rows.map { it.ahead } == listOf(null, 734))
            check(race.rows.map { it.behind } == listOf(734, null))
            val lapped = checkNotNull(state.apply("gap||+1 lap"))
            check(lapped.rows.all { it.ahead == null && it.behind == null })
            val qualifying = checkNotNull(state.apply("init|q\n" + grid))
            check(qualifying.rows.all { it.ahead == null && it.behind == null })
        }
    }
}
