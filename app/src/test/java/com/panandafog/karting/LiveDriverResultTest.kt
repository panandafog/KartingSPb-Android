package com.panandafog.karting

import org.junit.Test

class LiveDriverResultTest {
    private val row = LiveRow("12", "Alex", "8", 3, 5, 33200, 33400)
    private val board = Board("Heat", listOf(row), null, phase = BoxPhase.RUNNING, raceID = "7", received = 1000)
    private val selected = LiveDriverResult(DisplayTarget(Club.PREMIUM, board, row), null)

    @Test fun followsNewLapsAndFinishWithoutSwitchingHeats() {
        val next = row.copy(position = 2, laps = 6, last = 32100, best = 32100, average = 32900)
        val packet = board.copy(rows = listOf(next), received = 2000)
        val updated = checkNotNull(selected.update(packet, mapOf(LivePortrait(next) to "123")))
        check(updated.target.driver == next && updated.person == "123")
        val end = packet.copy(state = BoxPhase.FINISHED, received = 3000)
        val finished = checkNotNull(updated.update(end, emptyMap()))
        check(finished.target.initial == end && finished.person == "123")
        check(finished.update(packet.copy(received = 4000), emptyMap()) == null)
        check(updated.update(packet.copy(raceID = "8"), emptyMap()) == null)
    }

    @Test fun ignoresLostConnectionsOldPacketsAndReassignedRows() {
        check(selected.update(null, emptyMap()) == null)
        check(selected.update(board.copy(disconnected = true), emptyMap()) == null)
        check(selected.update(board.copy(received = 999), emptyMap()) == null)
        check(selected.update(board.copy(rows = emptyList()), emptyMap()) == null)
        check(selected.update(board.copy(rows = listOf(row.copy(laps = 0))), emptyMap()) == null)
        check(selected.update(board.copy(rows = listOf(row.copy(name = "Other"))), emptyMap()) == null)
        check(selected.copy(person = "123").update(board.copy(rows = listOf(row.copy(person = "456"))), emptyMap()) == null)
        check(selected.update(board.copy(received = 2000), emptyMap())?.target?.driver == row)
    }

    @Test fun publicTimingCannotSwitchToAnotherProfileOrSource() {
        val public = row.copy(publicId = 24)
        val packet = board.copy(phase = null, rows = listOf(public))
        val driver = LiveDriverResult(DisplayTarget(Club.DRIVE, packet, public), null)
        check(driver.update(packet, emptyMap())?.target?.driver == public)
        check(driver.update(packet.copy(rows = listOf(public.copy(publicId = 25))), emptyMap()) == null)
        check(driver.update(board, emptyMap()) == null)
    }
}
