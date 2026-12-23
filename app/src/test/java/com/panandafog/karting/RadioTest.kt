package com.panandafog.karting

import org.junit.Test

class RadioTest {
    private val driver = LiveRow("12", "A", "3", 1, 2, 33000, 33025, person = "101")
    private val board = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "7", received = 1000)
    private val options = RadioOptions(enabled = true)
    private val target = DisplayTarget(Club.PREMIUM, board, driver)

    @Test fun noReplayOrDuplicateFinish() {
        val radio = LapRadio(Club.PREMIUM)
        check(radio.step(board, driver, options) == null)
        val next = driver.copy(laps = 3, last = 32700, best = 32700)
        val lap = board.copy(remaining = 1, received = 34000)
        check(radio.step(lap, next, options) == RadioCue(false, true, 33025, 1))
        check(radio.step(lap, next, options) == null)
        val finish = lap.copy(state = BoxPhase.FINISHED)
        check(radio.step(finish, next, options)?.finish == true)
        check(radio.step(finish, next, options) == null)
    }

    @Test fun silenceWhenDisabledPausedOrReconnected() {
        val radio = LapRadio(Club.PREMIUM)
        check(!RadioOptions().enabled && RadioOptions().headphones && RadioOptions().background)
        check(radio.step(board, driver, RadioOptions()) == null)
        check(radio.step(board, driver, options) == null)
        check(radio.step(board.copy(state = BoxPhase.PAUSED), driver.copy(laps = 3), options) == null)
        check(radio.step(board.copy(received = 92000), driver.copy(laps = 4), options) == null)
        check(radio.step(board.copy(received = 93000), driver.copy(laps = 5), options.copy(frequency = 2)) == null)
    }

    @Test fun disconnectAndScopeChanges() {
        val tracker = RaceTracker(target)
        check(board.trackable(1001) && !board.copy(state = BoxPhase.FINISHED).trackable(1001))
        check(tracker.update(board.copy(disconnected = true), 1010) == RaceUpdate.LOST)
        check(tracker.update(board, 92000) == RaceUpdate.LOST)
        check(tracker.update(board, 2000) == RaceUpdate.CURRENT)
        check(tracker.update(board.copy(raceID = "9"), 2001) == RaceUpdate.END)
        check(tracker.update(board.copy(rows = listOf(driver.copy(kart = "8"))), 2002) == RaceUpdate.END)
        check(tracker.update(board.copy(rows = listOf(driver.copy(person = "102"))), 2002) == RaceUpdate.END)
        check(tracker.update(board.copy(state = BoxPhase.FINISHED), 2003) == RaceUpdate.FINISH)
    }
}
