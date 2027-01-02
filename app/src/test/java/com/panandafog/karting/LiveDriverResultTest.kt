package com.panandafog.karting

import org.junit.Test

class LiveDriverResultTest {
    private val row = LiveRow("12", "Alex", "8", 3, 5, 33200, 33400)
    private val board = Board("Heat", listOf(row), null, phase = BoxPhase.RUNNING, raceID = "7", received = 1000)
    private val selected = LiveDriverResult(DisplayTarget(Club.PREMIUM, board, row), null)

    @Test fun publicIdWithoutALinkStillUsesTheConfirmedRacePortrait() {
        val public = row.copy(publicId = 24)
        val pilot = PilotRow(24, null, row.name)
        val portraits = mapOf(LivePortrait(public) to "123")
        check(public.portraitPerson(null, emptyList(), portraits) == "123")
        check(public.portraitPerson(null, listOf(pilot), portraits) == "123")
        check(public.copy(kart = "2").portraitPerson(null, listOf(pilot), portraits) == null)
        val linked = listOf(pilot.copy(person = "234"))
        check(public.portraitPerson(null, linked, portraits) == "234")
        check(public.portraitPerson("345", linked, portraits) == "345")
        check(public.copy(person = "456").portraitPerson("345", linked, portraits) == "456")
    }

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

    @Test fun partialPacketsCannotEraseIdentityLapOrStartEvidence() {
        val confirmed = row.copy(person = "17", publicId = 24, laps = 8)
        val withIds = board.copy(rows = listOf(confirmed), actualStart = 400, received = 2000)
        val linked = checkNotNull(selected.update(withIds, emptyMap()))
        val partial = board.copy(rows = listOf(row.copy(laps = 0, hasLapCount = false)), received = 3000)
        val result = checkNotNull(linked.update(partial, emptyMap()))
        fun next(driver: LiveRow = confirmed, start: Long = 400) =
            result.update(board.copy(rows = listOf(driver), actualStart = start, received = 4000), emptyMap())
        check(next(confirmed.copy(person = "99")) == null)
        check(next(confirmed.copy(publicId = 25)) == null)
        check(next(confirmed.copy(laps = 6)) == null)
        check(next(start = 700) == null)
        check(next(confirmed.copy(laps = 9))?.target?.driver?.laps == 9)
    }

    @Test fun kartBeforeDriverNameCanBeFilledInOnce() {
        val grid = LiveRow("kart:8", kart = "8")
        val waiting = board.copy(rows = listOf(grid), state = BoxPhase.WAITING)
        val target = checkNotNull(WaitingKart(Club.PREMIUM, "8").match(waiting, waiting.received))
        fun running(name: String) = board.copy(rows = listOf(grid.copy(name = name, laps = 1)))
        val first = checkNotNull(LiveDriverResult(target, null).update(running("Alex"), emptyMap()))
        check(first.target.driver.name == "Alex")
        check(first.update(running("Sam"), emptyMap()) == null)
    }

    @Test fun displayKeepsConfirmedFinishTimesAcrossOpeningAndRepeatedPackets() {
        val last = board.copy(state = BoxPhase.FINISHED, received = System.currentTimeMillis(),
            rows = listOf(row.copy(last = null, best = null)))
        val result = checkNotNull(selected.update(last, emptyMap()))
        check(result.target.driver.best == row.best && result.target.driver.last == row.last)
        val monitor = RaceMonitor()
        monitor.feeds.getValue(Club.PREMIUM).board = last
        check(monitor.openDisplay(result.target))
        val display = monitor.display as DisplayTarget
        check(display.driver.best == row.best)
        val duplicate = checkNotNull(result.update(last.copy(received = last.received + 1), emptyMap()))
        check(duplicate.target.driver.last == row.last)
        val newLap = last.copy(rows = listOf(last.rows.single().copy(laps = row.laps + 1)))
        check(checkNotNull(selected.update(newLap, emptyMap())).target.driver.last == null)
    }
}
