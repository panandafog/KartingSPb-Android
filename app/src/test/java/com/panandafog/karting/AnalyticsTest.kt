package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class AnalyticsTest {
    private val club = Club.PREMIUM

    @Test fun progressUsesCalendarPeriodsAndChronologicalPoints() {
        val runs = listOf(ProgressRun("c", 108005, "32.441", "C", 3),
            ProgressRun("b", 108000, "31.210", "B", 1), ProgressRun("a", 200, "35.110", "A"))
        val day = club.progress(runs, "day", null)
        check(day.races == 2 && day.days == 1 && day.mean == 31826 && day.best == 31210)
        check(day.position == 2.0 && day.wins == 1 && day.podiums == 2)
        check(day.points.map { it.run.id } == listOf("b", "c"))
        val earlier = club.progress(runs, "day", day.previous)
        check(earlier.next == day.start && earlier.position == null && earlier.races == 1)
        check(club.progress(runs, "all", null).days == 2)
    }

    @Test fun podiumUsesPublishedPositionsInDisplayOrder() {
        val drivers = listOf("P3", "4", "1", "DNF", "2")
        check(podiumOrder(drivers) { it } == listOf("2", "1", "P3"))
        check(podiumOrder(drivers.drop(1)) { it }.isEmpty())
        check(podiumOrder(drivers + "3") { it }.isEmpty())
        check(podiumOrder(listOf(null, "–", "2", "3")) { it }.isEmpty())
    }

    @Test fun compareProtocolRows() {
        val race = PersonalRace("r", "Race", "", null, null)
        val session = """[{"id":"a","position":1},{"id":"b","position":2}]"""
        val laps = """[{"participantId":"a","lapNumber":1,"LapTimeMs":32001},{"participantId":"a","lapNumber":2,"LapTimeMs":34001},
            {"participantId":"b","lapNumber":1,"LapTimeMs":31000},{"participantId":"b","lapNumber":2,"LapTimeMs":31500}]"""
        val roster = PersonalResults.drivers(club.key, race, session, null, laps)
        check(roster.first().pace == DriverPace(1, 1751, 33001, 2, 1, null))
        check(roster.last().pace == DriverPace(0, 0, 31250, 2, 2, null))
    }

    @Test fun rankOnlyKartsDrivenByTheSamePilot() {
        val date = ZonedDateTime.now(ProgressRun.moscow).minusHours(1)
            .format(DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US))
        fun sample(kart: Long, driver: Long, ms: Int): String {
            val html = """<h4>Kart $kart</h4><table><tbody><tr><td>${lapTime(ms)}</td>
                <td><a href="/tracks/premium/drivers/$driver">A</a></td>
                <td><a href="/tracks/premium/heats/$kart">Heat</a></td><td>$date</td></tr></tbody></table>"""
            return checkNotNull(NativeArchive.kartSample(html.encodeToByteArray(), kart, club.key)).decodeToString()
        }
        check(club.requests.kartProfile(1, 14).contains("/karts/1?m=times&p=14d"))
        val samples = listOf(sample(1, 3, 30000), sample(2, 3, 29000), sample(3, 4, 25000))
        val fleet = KartAnalysis.scores(club, 14, samples)
        check(fleet.first().heats.single().driverId == 3L)
        check(fleet.first().average == 30000 && fleet.first().count == 1)
        check(fleet.map { it.percent } == listOf(1.0, -1.0, null))
        check(fleet.first().drivers == 1 && fleet.first().method == KartMethod.BALANCED)
        val classic = KartAnalysis.scores(club, 14, samples, method = KartMethod.CLASSIC)
        check(classic.map { it.percent } == listOf(1.7, -1.7, null))
        val recent = KartAnalysis.scores(club, 14, samples, method = KartMethod.RECENT)
        check(recent.map { it.percent } == fleet.map { it.percent })
        val records = listOf(Record("1", "30.000", true, 1), Record("2", "29.000", true, 2))
        val window = KartCardRequest("1", records, compareFleet = true)
        val cached = listOf(KartPage(1, samples[0]), KartPage(3, samples[2]))
        check(window.missing(cached, retry = false).map { it.id } == listOf(2L))
        check(window.missing(cached, retry = true) == records)
        val current = window.merge(cached, listOf(KartPage(2, samples[1])))
        check(current.map { it.id }.toSet() == setOf(1L, 2L))
        val switched = KartAnalysis.scores(club, 7, current.map { it.raw })
        check(switched.map { it.percent } == listOf(1.0, -1.0))
        check(switched.first().matches.single().opponent == "2")
        val direct = KartCardRequest("1", records, compareFleet = false)
        check(direct.missing(emptyList(), retry = false) == listOf(records.first()))
        check(KartCardRequest("8", records, compareFleet = true).records.single().id == 8L)
        check(runCatching { KartAnalysis.scores(Club.REVO, 14, samples) }.isFailure)
    }

    @Test fun publicKartSample() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        runBlocking {
            val karts = PublicTiming.ranking(club, true, 14)
            val samples = KartAnalysis.load(club, 14, karts)
            println("Karts " + karts.size + " profiles " + samples.size + " averages " +
                samples.count { it.average != null } + " adjusted " + samples.count { it.percent != null })
            check(samples.any { it.average != null })
            val week = PublicTiming.ranking(club, true, 7)
            val number = week.firstOrNull { it.kart && it.id > 0 }?.id?.toString() ?: return@runBlocking
            val request = KartCardRequest(number, week, compareFleet = false)
            val pages = KartAnalysis.pages(club, 7, request.missing(emptyList(), retry = false))
            val metrics = KartAnalysis.scores(club, 7, pages.map { it.raw })
            val card = KartAnalysis.combine(request.records, emptyList(), metrics, pages.map { it.id }.toSet())
            check(card.single().number == number && !card.single().missing)
            println("Weekly kart card: " + metrics.single { it.id == number }.count + " races")
        }
    }
}
