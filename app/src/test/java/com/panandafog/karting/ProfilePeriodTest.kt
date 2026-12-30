package com.panandafog.karting

import java.time.LocalDateTime
import java.util.Locale
import org.junit.Test

class ProfilePeriodTest {
    private fun epoch(date: String) = LocalDateTime.parse(date).atZone(ProgressRun.moscow).toEpochSecond()

    @Test fun personalHistoryIncludesUntimedRacesInStatsButOnlyTimedOnesOnTheChart() {
        fun race(id: String, date: String?, time: String?, rank: Int?) =
            PersonalRace(id, "Heat", "", time, rank, date?.let(LocalDateTime::parse))
        val races = listOf(
            race("a", "2026-03-01T00:00", "30.000", 1),
            race("b", "2026-02-28T23:59", "29.555", 3),
            race("c", "2026-02-28T17:10", null, 2),
            race("d", "2026-02-01T00:00", "30.555", 6),
            race("e", null, "27.100", 1)
        )
        val runs = races.map(::ProgressRun)
        val march = Club.PREMIUM.progress(runs, "month", null)
        check(march.selected(races).map { it.id } == listOf("a") && march.wins == 1)
        val feb = Club.PREMIUM.progress(runs, "month", march.previous)
        check(feb.selected(races).map { it.id } == listOf("b", "c", "d"))
        check(feb.races == 3 && feb.days == 2 && feb.wins == 0 && feb.podiums == 2)
        check(feb.points.map { it.run.id } == listOf("d", "b") && feb.best == 29555)
        check(feb.start == epoch("2026-02-01T00:00") && feb.end == march.start)
        val all = Club.PREMIUM.progress(runs, "all", feb.start)
        check(all.selected(races) == races && all.races == 5 && all.intervals.isEmpty())
    }

    @Test fun archiveUsesPopulatedMoscowWeeksAndPreservesCurrentWeekAfterFetchingOlderHeats() {
        fun heat(id: Long, date: String) = PilotHeat(id, "Heat", "", "7", "30.000", epoch(date))
        val heats = listOf(heat(1, "2026-01-19T00:00"), heat(2, "2026-01-04T23:59"), heat(3, "2025-12-29T00:00"))
        fun query(items: List<PilotHeat>, start: Long?) = Club.DRIVE.progress(items.map(::ProgressRun), "week", start)
        val week = query(heats, null)
        check(week.intervals.map { it.start } == listOf(epoch("2025-12-29T00:00"), epoch("2026-01-19T00:00")))
        check(week.start == week.intervals.last().start && week.previous == week.intervals.first().start)
        check(week.intervals.first().label("week", Locale.US) == "29.12.25 – 04.01.26")
        val expanded = heats + heat(4, "2025-11-02T09:00")
        val earlier = query(expanded, week.previous)
        check(earlier.selected(expanded).map { it.id } == listOf(2L, 3L))
        check(earlier.next == week.start && earlier.previous == epoch("2025-10-27T00:00"))
        val refreshed = query(heats.take(1), earlier.start)
        check(refreshed.start == week.start && refreshed.selected(heats.take(1)) == heats.take(1))
    }

    @Test fun pilotPageUsesEverySourceEvenWhenARaceHasNoPersonalLapTime() {
        val id = PilotRow(190, "3", "Pilot")
        val personal = PersonalRace("p", "Personal", "", "22.888", 2,
            LocalDateTime.parse("2025-04-04T10:00"), winnerPersonId = "3")
        val race = PilotHeat(19L, "Archive", "", null, "32.202", epoch("2025-04-04T11:00"))
        val finish = PilotResult(finish = 7L, title = "Live", date = "", timestamp = epoch("2025-04-04T12:00"),
            best = "31.210", kart = "9", position = 3)
        val history = pilotHistory(id, listOf(race), listOf(personal), emptyMap(),
            listOf(finish, finish.copy(finish = 8L, timestamp = epoch("2024-12-31T23:59"), best = "29.010")))
        val year = Club.REVO.progress(history.map { it.progress }, "year", null)
        check(year.selected(history).map { it.key } == listOf("f:7", "a:19", "b:p"))
        check(year.races == 3 && year.wins == 1 && year.podiums == 2 && year.position == 2.0)
        check(year.best == 31210 && year.points.map { it.run.id } == listOf("a:19", "f:7"))
    }

    @Test fun firstObservationDatesAHeatWithoutMergingItWithAnotherStartInTheSameMinute() {
        val midnight = epoch("2026-03-01T00:00")
        val archive = PilotHeat(19L, "Archive", "", null, "32.202", midnight)
        val observed = PilotResult(finish = 7L, title = "Live", date = "", timestamp = null,
            best = "31.210", kart = "9", position = 3, firstSeen = midnight + 10)
        val confirmed = observed.copy(finish = 8L, timestamp = midnight - 20, firstSeen = midnight + 15)
        val history = pilotHistory(PilotRow(190, "3", "Pilot"), listOf(archive), emptyList(), emptyMap(),
            listOf(confirmed, observed))
        check(history.map { it.key } == listOf("f:7", "a:19", "f:8"))
        val day = Club.PREMIUM.progress(history.map { it.progress }, "day", null)
        check(day.start == midnight && day.selected(history) == history.take(2))
        check(day.points.map { it.run.id } == listOf("a:19", "f:7") && day.best == 31210)
    }

    @Test fun primoUsesTheActualTrackAndKartIdentifiersEvenWithIdenticalDisplayNames() {
        fun series(track: String, kart: String) = PrimoTrend(org.json.JSONObject()
            .put("trackID", track).put("kartID", kart).put("trackName", "Track").put("kartName", "Kart")
            .put("points", org.json.JSONArray()))
        check(series("1", "3").seriesID != series("2", "3").seriesID)
        check(series("1", "3").seriesID != series("1", "4").seriesID)
    }

    @Test fun noDatesAndEmptyInputsDoNotInventRaceDates() {
        val runs = listOf(ProgressRun("x", null, "20.222", "Heat", 4))
        val all = Club.PRIMO.progress(runs, "all", null)
        check(all.selected(runs) == runs && all.points.single().ms == 20222)
        val undated = Club.PRIMO.progress(runs, "day", null)
        check(undated.intervals.isEmpty() && undated.selected(runs).isEmpty())
        val empty = Club.PREMIUM.progress(emptyList(), "year", null)
        check(empty.races == 0 && empty.indices?.isEmpty() == true && empty.points.isEmpty())
    }

    @Test fun aDirectArchiveLookupNeverSavesTheNumericHintAsName() {
        val byNumber = PilotRow(123, null, "#123")
        val profile = PilotProfile("Actual name", 3, 32, emptyList())
        check(byNumber.withArchiveName(null).name.isEmpty())
        check(byNumber.withArchiveName(profile).name == profile.name)
        val member = byNumber.copy(person = "345", name = "Club nickname")
        check(member.withArchiveName(profile) == member)
    }
}
