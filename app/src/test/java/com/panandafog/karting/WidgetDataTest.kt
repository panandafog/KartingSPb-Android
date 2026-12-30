package com.panandafog.karting

import java.io.IOException
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WidgetDataTest {
    private val now = 1_800_000_000L
    private val day = 86_400L

    @Test fun rollingPeriodCountsAllEligibleRacesWhileTheChartUsesTheLastFour() {
        val profile = BoxProfile(JSONObject("""{"name":"Sample","personId":"driver","first":9,"races":30,
            "memberships":[],"fields":{"firstName":"","name":"","alias":""}}"""))
        fun race(i: Int) = PersonalRace(i.toString(), null, "", if (i == 6) null else "32.00$i",
            if (i % 2 == 0) 1 else 4, LocalDateTime.ofInstant(java.time.Instant.ofEpochSecond(now - i * day), ProgressRun.moscow))
        val history = (0..9).map(::race) + race(2) + race(10).copy(start = null) +
            race(11).copy(start = race(0).start!!.plusHours(1))
        val result = WidgetStats.box(Club.PULKOVO, profile, history, WidgetPeriod.WEEK, now, 4)
        assertEquals("8", result.races)
        assertEquals("4", result.wins)
        assertEquals("32.000", result.best)
        assertEquals(listOf(32003, 32002, 32001, 32000), result.samples.map { it.ms })
        assertEquals(-3, result.change)
        assertTrue(result.samples.last().matches(ProgressRun(race(0))))
        assertFalse(result.samples.last().matches(ProgressRun(race(0).copy(position = 4))))
        assertFalse(result.samples.last().matches(ProgressRun(race(1))))
        val clean = WidgetStats.box(Club.PULKOVO, profile, (0..5).map(::race), WidgetPeriod.WEEK, now, 4)
        assertEquals("3", clean.wins)
        assertEquals("3", clean.podiums)
        assertFalse(WidgetPeriod.DAY.includes(null, now))
        assertTrue(WidgetPeriod.DAY.includes(now - day, now))
        assertFalse(WidgetPeriod.DAY.includes(now - day - 1, now))
        assertFalse(WidgetPeriod.DAY.includes(now + 1, now))
    }

    @Test fun formUsesOnlyTheTwoLatestSetsOfFourRaces() {
        val samples = listOf(10, 100000, 32400, 32800, 32900, 33100, 32000, 32400, 32500, 32700)
            .mapIndexed { i, ms -> WidgetSample(ms, "$i") }
        val stats = WidgetStats(Club.DRIVE, samples = samples)
        assertEquals(WidgetForm(32800, 32400), stats.form)
        assertEquals(-400, stats.form?.delta)
        assertEquals("−0.400", widgetDelta(-400))
        assertEquals("+0.209", widgetDelta(209))
        assertNull(stats.copy(lapSeries = true).form)
        assertNull(stats.copy(samples = samples.take(7)).form)
    }

    @Test fun primoComparesOnlyRacesInTheLatestClass() {
        fun series(kart: String, delta: Long) = PrimoTrend(JSONObject("""{
            "trackID":"1","kartID":"$kart","points":[{"id":"a","startedAt":${now - delta},"milliseconds":31001},
            {"id":"b","startedAt":${now - delta - day},"milliseconds":31112},{"id":"c","startedAt":null,"milliseconds":30000}]}"""))
        val stats = WidgetStats.primoRaces(listOf(series("A", day), series("B", 0)), WidgetPeriod.DAY, now)
        assertEquals("B", stats.category)
        assertFalse(stats.lapSeries)
        assertEquals("2", stats.races)
        assertEquals(listOf(31112, 31001), stats.samples.map { it.ms })
        assertEquals(stats, WidgetStats.decode(stats.encode()))
    }

    @Test fun rankingNeverGuessesByNicknameOrFabricatesTheLeadersGap() {
        val rows = listOf(BoxRank(1, "same", "abc", null, 30005, null),
            BoxRank(8, "same", "def", null, 30507, null))
        assertEquals(WidgetRank(8, 30507, 502), WidgetRank.box(rows, "def"))
        assertNull(WidgetRank.box(rows, "same"))
        assertNull(WidgetRank.box(rows.drop(1), "def")?.gap)
        val first = listOf(BestTime(1, "same", "29.885", null, null))
        val other = listOf(BestTime(12, "same", "30.003", null, "wrong"))
        assertNull(WidgetRank.primo(first, other, "me"))
        val rank = WidgetRank.primo(first, other + BestTime(15, "same", "31.087", null, "me"), "me")
        assertEquals(WidgetRank(15, 31087, 1202), rank)
        assertEquals(4, rank?.copy(previous = 19)?.gain)
        assertEquals(-2, rank?.copy(previous = 13)?.gain)
        val records = listOf(Record("pilot", "30.101", false, 1), Record("pilot", "31.200", false, 2))
        assertEquals(WidgetRank(2, 31200, 1099), WidgetRank.archive(records, 2))
        assertNull(WidgetRank.archive(records, 3))
    }

    @Test fun adjustedKartPicksRespectQualityAndNeverCompareTwoUnrelatedFleets() {
        fun entry(number: Int, pace: Double, group: Int = 0, drivers: Int = 4): KartEntry {
            val metrics = KartMetrics("$number", null, null, emptyList(), group, pace, 5, drivers,
                KartMethod.BALANCED, emptyList(), null, emptyList())
            return KartEntry("$number", 30000, emptyList(), null, metrics, false)
        }
        val rows = listOf(entry(5, -2.0, 3), entry(6, -1.5, 3), entry(7, -1.0, drivers = 2),
            entry(1, 0.1), entry(2, -0.5), entry(3, -0.3), entry(4, 0.2))
        assertEquals(listOf("2", "3", "1"), WidgetKart.adjusted(rows, 3).map { it.number })
        assertEquals(listOf("7", "2", "3"), WidgetKart.adjusted(rows, 1).map { it.number })
        assertTrue(WidgetKart.adjusted(rows, 10).isEmpty())
        fun kart(number: Int, mean: Int, count: Int) = PrimoKart(number, 30000, mean, count, emptyList())
        val picks = WidgetKart.primo(listOf(kart(5, 0, 1), kart(3, 30000, 0), kart(9, 31200, 2), kart(6, 31100, 5)))
        assertEquals(listOf("6", "9"), picks.map { it.number })
    }

    @Test fun failedRefreshDoesNotReplaceTheLastValidResultOrItsTimestamp() = runBlocking {
        val query = WidgetQuery(Club.PREMIUM, WidgetFeed.PROFILE, WidgetPeriod.ALL)
        val saved = WidgetResult(WidgetStats(query.club, best = "31.769", linked = true), now)
        val fallback = loadWidgetResult(query, saved) { throw IOException() }
        assertEquals(saved.copy(failed = true), fallback)
        assertFalse(fallback.fresh(query, now + 1))
        assertTrue(saved.fresh(query, now + query.ttl - 1))
        assertFalse(saved.fresh(query, now + query.ttl))
        assertFalse(saved.fresh(query, now - 1))
        val restored = loadWidgetResult(query, fallback) { saved.copy(updated = now + 60) }
        assertEquals(now + 60, restored.updated)
        assertFalse(restored.failed)
        val missing = loadWidgetResult(query.copy(club = Club.DRIVE), saved) { throw IOException() }
        assertFalse(missing.stats.hasStats)
        assertTrue(missing.failed)
        try {
            loadWidgetResult(query, saved) { throw CancellationException() }
            fail("A cancelled request cannot publish")
        } catch (_: CancellationException) { }
    }

    @Test fun unavailableKartPageDoesNotChangeTheExistingPodium() = runBlocking {
        val query = WidgetQuery(Club.PRIMO, WidgetFeed.KARTS, WidgetPeriod.WEEK)
        val saved = WidgetResult(WidgetStats(Club.PRIMO), now, karts = listOf(WidgetKart("15", null, 30100, 4)))
        val updated = loadWidgetResult(query, saved) { saved.copy(karts = emptyList(), failed = true) }
        assertEquals(saved.copy(failed = true), updated)
        assertEquals(updated, WidgetResult.decode(updated.encode(), Club.PRIMO))
        assertNull(WidgetResult.decode(updated.encode(), Club.REVO))
        assertNull(WidgetResult.decode("{}", Club.PRIMO))
    }

    @Test fun dashboardAndPrimoRankingFiltersRemainSeparate() {
        val obj = JSONObject("""{"track":{"selected":"2"},"kart":{"selected":"0"},"gender":{"selected":"0"},
            "period":{"selected":"10","options":[{"label":"Неделя","id":"7"},{"label":"Today","id":"1"}]}}""")
        assertEquals("7", primoWidgetFilters(obj, WidgetPeriod.WEEK)?.value("period"))
        assertEquals("1", primoWidgetFilters(obj, WidgetPeriod.DAY)?.value("period"))
        assertEquals("10", primoWidgetFilters(obj, WidgetPeriod.ALL)?.value("period"))
        assertNull(primoWidgetFilters(obj, WidgetPeriod.YEAR))
        assertEquals("10", obj.getJSONObject("period").value("selected"))
    }

    @Test fun primoUsesPublishedCalendarBoundsAndResetsRankChangeWhenThePeriodTurnsOver() {
        val filters = JSONObject("""{"track":{"selected":"2"},"kart":{"selected":"0"},"gender":{"selected":"0"},
            "period":{"selected":"20","options":[{"id":"40;2026/12/21;2026/12/27"},
            {"id":"40;2026/12/28;2027/01/03"},{"id":"10;2027/01/01;2027/12/31"},
            {"id":"20;2027/01/01;2027/03/31"},{"id":"30;2027/01/01;2027/01/31"},{"id":"0"}]}}""")
        val date = java.time.LocalDate.of(2027, 1, 1)
        fun value(period: WidgetPeriod) = primoWidgetFilters(filters, period, date)?.value("period")
        assertEquals("40;2026/12/28;2027/01/03", value(WidgetPeriod.WEEK))
        assertEquals("30;2027/01/01;2027/01/31", value(WidgetPeriod.MONTH))
        assertEquals("20;2027/01/01;2027/03/31", value(WidgetPeriod.QUARTER))
        assertEquals("10;2027/01/01;2027/12/31", value(WidgetPeriod.YEAR))
        assertEquals("0", value(WidgetPeriod.ALL))
        assertNull(primoWidgetFilters(filters, WidgetPeriod.WEEK, date.plusDays(3)))
        val at = date.atStartOfDay(ProgressRun.moscow).toEpochSecond()
        val saved = WidgetResult(WidgetStats(Club.PRIMO), at - 5)
        val query = WidgetQuery(Club.PRIMO, WidgetFeed.RANK, WidgetPeriod.MONTH)
        assertFalse(saved.fresh(query, at))
        assertTrue(saved.fresh(query.copy(period = WidgetPeriod.WEEK), at))
    }
}
