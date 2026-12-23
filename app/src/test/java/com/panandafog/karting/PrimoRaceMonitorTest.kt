package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import org.junit.Test

class PrimoRaceMonitorTest {
    private val pilot = PrimoPilot("87901", "Blue")
    private val row = LiveRow("r12", " BLUE ", "7", 2, 4)
    private val heat = Board("Heat", listOf(row), null, raceID = "alpha", state = BoxPhase.RUNNING)
    private val target = PrimoLiveTarget(heat, row)

    @Test fun lookupUsesOnlyThePublishedRowAndMember() = runBlocking {
        check(PilotLinks.primo(heat, pilot) == row)
        val member = target.lookupMember {
            check(it.header("Cookie") == null)
            val form = it.body as FormBody
            check(form.value(1) == "D#-999#D12.P#1#D12.INF")
            "D12.INF#<info id='r12' center='51' member='87901'/>"
        }
        check(PilotLinks.primo(heat, pilot, target, member) == row)
        check(PilotLinks.primo(heat, pilot, target, "12") == null)
        check(PilotLinks.primo(heat, pilot, target, null) == null)
        check(PilotLinks.primo(heat.copy(raceID = "beta"), pilot, target, member) == null)
        check(PilotLinks.primo(heat.copy(rows = listOf(row.copy(id = "r13"))), pilot, target, member) == null)
    }

    @Test fun sameNameIsNotEvidence() {
        val conflict = heat.copy(rows = listOf(row, row.copy(id = "r22", name = "Blue")))
        check(PilotLinks.primo(conflict, pilot) == null)
        check(PilotLinks.primo(conflict, pilot, target, pilot.member) == null)
        check(PilotLinks.primo(heat.copy(raceID = null), pilot) == null)
        check(PilotLinks.primo(heat, PrimoPilot("87901", "Other")) == null)
        val display = DisplayTarget(Club.PRIMO, heat, row, pilot)
        check(display.resolve(heat.copy(rows = listOf(row.copy(name = "Other")))) == null)
        check(display.resolve(heat.copy(rows = listOf(row.copy(kart = "4")))) == null)
    }

    @Test fun radioUsesRealCrossingsWithoutACounter() {
        val options = RadioOptions(enabled = true)
        val radio = LapRadio(Club.PRIMO)
        val first = row.copy(laps = 0, last = 30000, passing = 1000, hasLapCount = false)
        val second = first.copy(last = 29000, passing = 30000)
        check(radio.step(heat, first, options) == null)
        check(radio.step(heat, first.copy(lapStart = 20000), options) == null)
        check(radio.step(heat, second, options) != null)
        check(radio.step(heat, second, options) == null)
    }

    @Test fun noAnnouncementsAfterBoardReset() {
        TimingStream("primo", false).use { stream ->
            val grid = """grid||<tr><th data-type="dr">Name</th><th data-type="lap">Laps</th></tr><tr data-id="r12" data-pos="1"><td>Blue</td><td data-id="l">2</td></tr>"""
            val start = requireNotNull(stream.apply("init|r\n" + grid + "\ndyn1|countdown|90000"))
            check(start.trackable(System.currentTimeMillis()))
            val tracker = RaceTracker(DisplayTarget(Club.PRIMO, start, start.rows.single(), pilot))
            val radio = LapRadio(Club.PRIMO)
            val options = RadioOptions(enabled = true)
            check(radio.step(start, tracker.driver, options) == null)
            val next = requireNotNull(stream.apply("l||3\nr12|*|28302"))
            check(tracker.update(next, System.currentTimeMillis()) == RaceUpdate.CURRENT)
            check(tracker.driver.last == 28302 && tracker.driver.passing != null)
            check(radio.step(next, tracker.driver, options) != null)
            check(radio.step(next, tracker.driver, options) == null)
            val reset = requireNotNull(stream.apply("init|n"))
            check(tracker.update(reset, System.currentTimeMillis()) == RaceUpdate.END)
        }
    }
}
