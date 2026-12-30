package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

class LiveSelectionTest {
    private val club = Club.PREMIUM
    private val now = System.currentTimeMillis()
    private val driver = LiveRow("12", "Alex", "07A")
    private val board = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "7", received = now)

    @Test fun requiresOneExactKartNumberOnAFreshUnfinishedBoard() {
        val monitor = RaceMonitor()
        val feed = monitor.feeds.getValue(club)
        monitor.selectKart(club, " №  ")
        check(monitor.display == null)
        monitor.selectKart(club, "  # 07a ")
        val waiting = monitor.display as WaitingKart
        check(waiting.kart == "07a")
        check(waiting.match(null, now) == null)
        check(waiting.match(board.copy(rows = listOf(driver.copy(kart = "7a"))), now) == null)
        check(waiting.match(board.copy(rows = listOf(driver, driver.copy(id = "13", kart = "07a"))), now) == null)
        check(waiting.match(board.copy(state = BoxPhase.FINISHED), now) == null)
        check(waiting.match(board.copy(disconnected = true), now) == null)
        check(waiting.match(board.copy(expiresAt = now), now) == null)
        check(waiting.match(board, now + 90_001) == null)
        val grid = board.copy(state = BoxPhase.WAITING)
        feed.board = grid
        monitor.selectKart(club, " № 07a ")
        val selected = monitor.display as DisplayTarget
        check(selected.resolve(board) == driver && feed.mine == null)
        check(selected.resolve(board.copy(raceID = "8")) == null)
        check(selected.resolve(board.copy(localHeatKey = "reused")) == null)
    }

    @Test fun lateMatchesCannotReplaceAnotherSelectionOrReopenAClosedDisplay() = runBlocking {
        val monitor = RaceMonitor()
        monitor.feeds.getValue(Club.REVO).board = board
        monitor.selectKart(club, "07a")
        val request = monitor.display as WaitingKart
        val feed = monitor.feeds.getValue(club)
        feed.board = board
        monitor.selectKart(club, "12")
        withTimeout(1_000) { monitor.awaitKart(request) }
        check(monitor.display == WaitingKart(club, "12"))
        monitor.display = null
        withTimeout(1_000) { monitor.awaitKart(request) }
        check(monitor.display == null)
    }

    @Test fun displayActionsRecheckTheDriverAndClubAtTapTime() {
        val monitor = RaceMonitor()
        val original = DisplayTarget(club, board, driver)
        monitor.feeds.getValue(Club.REVO).board = board
        check(!monitor.openDisplay(original))
        val feed = monitor.feeds.getValue(club)
        feed.board = board.copy(rows = listOf(driver.copy(name = "Sam")))
        check(!monitor.openDisplay(original))
        feed.board = board.copy(raceID = "8")
        check(!monitor.openDisplay(original))
        val passing = driver.copy(laps = 1, position = 2)
        feed.board = board.copy(rows = listOf(passing))
        check(monitor.openDisplay(original))
        check((monitor.display as DisplayTarget).driver == passing)
    }

    @Test fun favoriteNeedsAnIdentityAndCannotMergeConflictingProfiles() {
        fun result(id: Long?, person: String?, venue: Club = club): LiveDriverResult {
            val row = driver.copy(publicId = id, person = person)
            return LiveDriverResult(DisplayTarget(venue, board.copy(rows = listOf(row)), row), person)
        }
        val known = PilotRow(41, "17", driver.name, favorite = true)
        val rows = listOf(known)
        check(result(null, null).favoritePilot(rows) == null)
        check(result(41, null).favoritePilot(rows) == known)
        check(result(null, "17").favoritePilot(rows) == known)
        check(result(41, "18").favoritePilot(rows) == null)
        check(result(42, "17").favoritePilot(rows) == null)
        check(result(41, "17").favoritePilot(rows + known.copy(id = 43)) == null)
        check(result(42, null, Club.DRIVE).favoritePilot(rows) == PilotRow(42, null, driver.name))
        check(result(null, "18").favoritePilot(rows) == PilotRow(null, "18", driver.name))
        check(result(41, "17", Club.PRIMO).favoritePilot(rows) == null)
    }
}
