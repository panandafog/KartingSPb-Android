package com.panandafog.karting

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.runBlocking
import org.junit.Test

class EngineerTestRaceTest {
    private val now = 1_800_000_000_000L

    @Test fun delayedStartHasNoPilotUntilTheMinuteBoundary() {
        val race = EngineerTestRace("Test", 60_000) { 0L }
        val waiting = race.board(59_999, now + 59_999)
        check(waiting.state == BoxPhase.WAITING && waiting.rows.isEmpty())
        check(waiting.fresh(waiting.received) && !waiting.canSelectVoice(waiting.received))
        val start = race.board(60_000, now + 60_000)
        check(waiting.sameHeat(start) && start.trackable(start.received))
        check(start.rows.single().laps == 0 && start.lastPassing == start.received)
        check(race.board(779_999, now + 779_999).rows.single().laps == 23)
        check(race.board(780_000, now + 780_000).state == BoxPhase.FINISHED)
    }

    @Test fun replayKeepsItsOriginAndSkipsMissedTicks() = runBlocking {
        var uptime = 10_000L
        val race = EngineerTestRace("Test", 60_000) { uptime }
        val frames = race.boards()
        val waiting = frames.first()
        check(waiting.rows.isEmpty())
        uptime += 60_000
        val start = frames.first()
        check(start.rows.single().laps == 0)
        uptime += 155_000
        val latest = frames.first()
        check(start.sameHeat(latest) && latest.rows.single().laps == 5)
        uptime += 600_000
        val result = frames.single()
        check(result.state == BoxPhase.FINISHED && result.rows.single().laps == 24)
        check(!start.sameHeat(EngineerTestRace("Test") { uptime }.boards().first()))
    }

    @Test fun everyClubTracksAllCrossingsAndFinishesExactlyOnce() {
        val race = EngineerTestRace("Test") { 0L }
        fun frame(ms: Long) = race.board(ms, now + ms)
        val start = frame(0)
        val row = start.rows.single()
        check(start.trackable(now) && row.kart == "17" && row.last == null && row.best == null)
        check(row.publicId == null && row.person == null && row.lapFraction(now + 14_500) == .5f)
        for (club in Club.entries) {
            val tracker = RaceTracker(DisplayTarget(club, start, row))
            val radio = LapRadio(club)
            val options = RadioOptions()
            check(radio.step(start, row, options) == null)
            var elapsed = 0L
            for (lap in 1..24) {
                val duration = if (lap % 2 == 1) 29_000 else 31_000
                elapsed += duration
                val before = frame(elapsed - 1)
                check(before.rows.single().laps == lap - 1)
                val board = frame(elapsed)
                val finished = lap == 24
                val expected = if (finished) RaceUpdate.FINISH else RaceUpdate.CURRENT
                check(tracker.update(board, board.received) == expected)
                val driver = tracker.driver
                check(driver.laps == lap && driver.last == duration && driver.best == 29_000)
                check(driver.crossedSince(before.rows.single(), club))
                check(board.seconds == 720 - (elapsed / 1000).toInt())
                check(board.remaining == 24 - lap && (driver.lapStart == null) == finished)
                check(radio.step(board, driver, options)?.finish == finished)
                check(radio.step(board, driver, options) == null)
            }
            check(elapsed == 720_000L)
        }
    }
}
