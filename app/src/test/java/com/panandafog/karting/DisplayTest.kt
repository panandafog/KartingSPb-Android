package com.panandafog.karting

import com.panandafog.karting.DisplayField.*
import org.junit.Test

class DisplayTest {
    private val row = LiveRow("12", "A", "3", 1, 2, 33000, 33025, previous = 33200, delta = -175)
    private val race = Board("Heat", listOf(row), null, phase = BoxPhase.RUNNING, received = 1000, seconds = 66)

    @Test fun layoutsAndCustomFields() {
        check(DisplayLayout.driving.size == 8 && DisplayLayout.FINISH !in DisplayLayout.driving)
        for (layout in DisplayLayout.entries) {
            check(layout.defaults.all { it in layout.choices })
            check(layout.defaults.distinct() == layout.defaults)
            val fields = layout.defaults.reversed()
            check(layout.decode(fields.joinToString(",") { it.name }) == fields)
            check(layout.decode("") == layout.defaults)
        }
        check(DisplayLayout.SPLIT.defaults.assign(0, DELTA) == listOf(DELTA, LAST))
        check(DisplayLayout.SPLIT.decode("BEST,BEST") == DisplayLayout.SPLIT.defaults)
        check(DisplayLayout.SPLIT.decode("BEST,RACE_BEST") == DisplayLayout.SPLIT.defaults)
        check(DisplayLayout.FINISH.decode("BEST,LAPS,PROGRESS,LAST") == DisplayLayout.FINISH.defaults)
    }

    @Test fun skipsMissingReadingsAndShowsFinishFallback() {
        val live = DisplayReadings(race, row, 2000)
        check(live.visible(listOf(AHEAD, LEADER, PITS)).isEmpty())
        check(live.read(DELTA)?.tint == Tint.FASTER && live.read(TO_BEST)?.value == "+0.025")
        check(live.read(PREVIOUS)?.value == "33.200")
        val end = DisplayReadings(race.copy(state = BoxPhase.FINISHED, fastest = 32900), row, 3000)
        check(end.finished && end.read(PROGRESS) == null)
        check(end.read(RACE_DELTA)?.value == "+0.100")
        check(end.visible(listOf(PITS, AHEAD, LEADER, AVERAGE)).map { it.field } ==
            listOf(POSITION, BEST, RACE_BEST, LAST))
    }

    @Test fun progressFreezesOnPauseAndDisappearsWhenStale() {
        fun read(board: Board, now: Long = 8000) = DisplayReadings(board, row, now).read(PROGRESS)?.value
        check(read(race) == "0:59")
        check(read(race.copy(state = BoxPhase.PAUSED)) == "1:06")
        check(read(race.copy(remaining = 4)) == "4")
        check(read(race.copy(seconds = null, elapsed = 120)) == "2:07")
        check(read(race, 70_000) == "0:00")
        check(read(race, 100_000) == null && read(race.copy(disconnected = true)) == null)
    }

    @Test fun sourcePreferenceOnlyChangesBoxClubs() {
        for (club in Club.entries) {
            check(club.requests.directLive(true) == club.usesBox)
            check(!club.requests.directLive(false))
        }
    }

    @Test fun previousLapComesFromTheSameHeat() = TimingStream("premium", direct = true).use { state ->
        val frame = """{"S":1,"T":1,"D":[{"D":12,"P":2,"K":"4","T":33012,"L":2}]}"""
        state.apply(frame)
        val next = frame.replace("33012", "33001").replace("\"L\":2", "\"L\":3")
        val pilot = state.apply(next)!!.rows.single()
        check(pilot.previous == 33012 && pilot.delta == -11)
        check(state.apply(next.replace("\"T\":1", "\"T\":2"))!!.rows.single().previous == null)
    }
}
