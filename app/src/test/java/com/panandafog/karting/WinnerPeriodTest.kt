package com.panandafog.karting

import java.time.LocalDateTime
import org.junit.Test

class WinnerPeriodTest {
    private fun race(id: String, date: String?, person: String?, name: String? = "Blue") =
        PersonalRace(id, null, "", null, null, date?.let { LocalDateTime.parse(it) }, name, person)

    private val races = listOf(
        race("new", "2026-03-02T00:00", "12", "Green"),
        race("unknown", "2026-03-02T00:01", null),
        race("sunday", "2026-03-01T23:59", "13"),
        race("earlier", "2026-02-25T10:00", "13"),
        race("undated", null, "12", "Blue")
    )

    @Test fun winnerCountsAndRacesShareTheSameMoscowPeriodEvenWithoutLapTimes() {
        val runs = races.map(::ProgressRun)
        val week = Club.PREMIUM.progress(runs, "week", null)
        val current = WinnerSelection(week.selected(races), null)
        check(current.winners.single().person == "12" && current.winners.single().wins == 1)
        check(current.missing == 1 && current.races.map { it.id } == listOf("new", "unknown"))
        val previous = Club.PREMIUM.progress(runs, "week", checkNotNull(week.previous))
        val earlier = WinnerSelection(previous.selected(races), "12")
        check(earlier.selected == null && earlier.winners.single().wins == 2)
        check(earlier.races.map { it.id } == listOf("sunday", "earlier"))
    }

    @Test fun allTimeIncludesUndatedRacesAndUsesTheLatestNameForTheSameId() {
        val reversed = races.reversed()
        val all = Club.PREMIUM.progress(reversed.map(::ProgressRun), "all", null)
        val view = WinnerSelection(all.selected(reversed), "12")
        check(view.winners.map { it.person to it.wins } == listOf("12" to 2, "13" to 2))
        check(view.selected?.name == "Green")
        check(view.races.map { it.id } == listOf("undated", "new"))
    }

    @Test fun aWinnerFilterNeverIncludesNamesakesOrRowsWithoutANamedWinner() {
        val view = WinnerSelection(listOf(race("a", null, "12"), race("b", null, "13"),
            race("c", null, null), race("d", null, "12", null)), "12")
        check(view.missing == 2 && view.winners.size == 2)
        check(view.races.single().id == "a" && view.selected?.wins == 1)
    }
}
