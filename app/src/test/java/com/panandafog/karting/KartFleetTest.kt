package com.panandafog.karting

import org.junit.Test

class KartFleetTest {
    private val club = Club.PREMIUM
    private val now = 1_800_000_000L
    private val person = "63000000000000001"

    private fun saved(start: Long, kart: String?, ms: Int, id: String? = person): LiveFinish {
        val lap = Lap(1, lapTime(ms), "1", null, true, ms,
            live = LiveLapInfo(kart, null, null, null, null))
        val driver = Driver("1", "Rocket", "99", "20.000", 1, null, null, listOf(lap), person = id)
        return LiveFinish("heat-$start", "Final", start, start + 5, start + 300, listOf(driver))
    }

    private fun page(start: Long) = """{"track":"premium","id":7,"runs":[],
        "heats":[{"archive":81,"title":"Final","date":$start,"ms":31000,"driver":"Rocket"}]}"""

    @Test fun pilotRecordsKeepExactIdsAndSeparateAnonymousDrivers() {
        val raw = """[{"position":1,"participant":"Rocket","personId":$person,
             "kart":"007","score":"30.210","date":"2026-03-01T22:04:00Z"},
             {"position":2,"participant":"Rocket","personId":0,"kart":"-","score":"31.000"},
             {"position":3,"participant":"Rocket","score":"DNF"}]"""
        val rows = BoxRank.decode(club, raw)
        check(rows.size == 2 && rows[0].rank == 1 && rows[0].ms == 30210 && rows[0].person == person)
        check(rows[0].kart == "7" && rows[0].date != null)
        check(rows[1].person == null && rows[1].kart == null)
        check(runCatching { BoxRank.decode(Club.DRIVE, raw) }.isFailure)
        check(runCatching { BoxRank.decode(club, "{}") }.isFailure)
    }

    @Test fun recordsDoNotCountAsRacesAndDuplicateHeatsCountOnce() {
        val start = now - 3600
        val live = listOf(saved(start + 35, "07", 30500), saved(start + 1200, "7", 32000))
        val scores = KartAnalysis.scores(club, 1, listOf(page(start)), live, now)
        val metrics = scores.single()
        check(metrics.id == "7" && metrics.count == 2 && metrics.average == 31250)
        check(metrics.heats.first().finish == live.last())
        check(metrics.heats.last().archive == 81L && metrics.heats.last().ms == 30500)
        val published = listOf(BoxRank(1, "Rocket", person, "7", 29000, start),
            BoxRank(2, "Alex", null, "8", 29500, null))
        val rows = KartAnalysis.combine(listOf(Record("7", "31.000", true, 7)), published, scores, setOf(7L))
        check(rows.size == 2 && rows.first().best == 29000 && rows.first().average == 31250)
        check(rows.last().best == 29500 && rows.last().average == null && rows.last().metrics == null)
    }

    @Test fun filterPeriodsAndNeverInferTheKartFromTheFinalBoard() {
        val live = listOf(saved(now - 500, "7", 31000), saved(now - 500, "07", 30000),
            saved(now - 86401, "3", 29000), saved(now - 500, null, 22000), saved(now - 1, "4", 28000))
        val results = KartAnalysis.scores(club, 1, emptyList(), live, now)
        val kart = results.single()
        check(kart.id == "7" && kart.best == 30000 && kart.count == 1)
        check(KartAnalysis.scores(club, 7, emptyList(), live, now).map { it.id } == listOf("3", "7"))
        val row = KartAnalysis.combine(listOf(Record("7", "28.000", true, 7)), emptyList(), results, emptySet()).single()
        check(row.missing && row.best == 28000 && row.average == null)
    }

    @Test fun partialRefreshRetainsOnlyMissingMembersOfTheSameFleet() {
        val old = listOf(KartPage(1, "old"), KartPage(2, "kept"), KartPage(4, "retired"))
        val fresh = listOf(KartPage(1, "new"), KartPage(3, "new"))
        check(KartAnalysis.refreshedPages(setOf(1, 2, 3), old, fresh) == fresh + old[1])
        val records = listOf(Record("1", "28.001", true, 1), Record("1", "29.100", true, 1))
        check(KartAnalysis.combine(records, emptyList(), emptyList(), emptySet()).single().best == 28001)
    }

    @Test fun liveAdjustmentNeedsTheSameConfirmedDriver() {
        val live = listOf(saved(now - 1800, "11", 30000), saved(now - 1200, "12", 29000),
            saved(now - 600, "13", 24000, null))
        val rows = KartAnalysis.scores(club, 7, emptyList(), live, now)
        check(rows.map { it.percent } == listOf(1.0, -1.0, null))
        check(rows.map { it.drivers } == listOf(1, 1, null))
        val pair = rows[0].matches.single()
        check(pair.opponent == "12" && pair.losses == 1 && pair.gapMS == 1000)
        check(pair.earlier == OrderSplit(1, 1000) && pair.later == null && !pair.reversal)
        check(rows[1].matches.single().later == OrderSplit(1, -1000))
        check(rows[2].matches.isEmpty())
        val classic = KartAnalysis.scores(club, 7, emptyList(), live, now, KartMethod.CLASSIC)
        check(classic.map { it.percent } == listOf(1.7, -1.7, null))
        check(rows[0].comparisons == 1 && rows[0].group == rows[1].group)
        check(runCatching { KartAnalysis.scores(club, 3, emptyList(), live, now) }.isFailure)
    }

    @Test fun recentMethodReflectsAReversalWithoutCountingOneDriverTwice() {
        val earlier = now - 6 * 86400
        val live = listOf(saved(earlier - 1800, "11", 30000), saved(earlier - 1200, "12", 29000),
            saved(now - 1800, "11", 29000), saved(now - 1200, "12", 30000))
        val balanced = KartAnalysis.scores(club, 7, emptyList(), live, now)
        val recent = KartAnalysis.scores(club, 7, emptyList(), live, now, KartMethod.RECENT)
        check(balanced.all { it.percent == 0.0 })
        check(checkNotNull(recent.first().percent) < 0 && checkNotNull(recent.last().percent) > 0)
        check(recent.all { it.drivers == 1 && it.comparisons == 2 })
    }

    @Test fun directComparisonSeparatesOrdersWithoutCountingTheSameDriverTwice() {
        val day = now - 86400
        val live = listOf(saved(day - 1800, "11", 30000), saved(day - 1200, "12", 29000),
            saved(now - 1800, "12", 31000), saved(now - 1200, "11", 30000))
        val match = KartAnalysis.scores(club, 7, emptyList(), live, now).first().matches.single()
        check(match.drivers == 1 && match.ties == 1 && match.gapMS == 0)
        check(match.reversal && match.earlier?.gapMS == 1000 && match.later?.gapMS == -1000)
    }

    @Test fun filteringRequiresDifferentDriversRatherThanMoreVisits() {
        fun ranking(repeat: Boolean): List<KartEntry> {
            val live = (1..3).flatMap { day ->
                val t = now - day * 86400
                val id = if (repeat) person else day.toString()
                listOf(saved(t - 1800, "11", 30000, id), saved(t - 1200, "12", 29000, id))
            }
            val metrics = KartAnalysis.scores(club, 7, emptyList(), live, now)
            check(metrics.all { it.comparisons == 3 })
            return KartAnalysis.combine(emptyList(), emptyList(), metrics, emptySet())
        }
        val single = ranking(true)
        check(KartAnalysis.rankedByPace(single, 1).map { it.number } == listOf("12", "11"))
        check(KartAnalysis.rankedByPace(single, 3).isEmpty())
        check(KartAnalysis.rankedByPace(ranking(false), 3).map { it.number } == listOf("12", "11"))
    }

    @Test fun trendsRequireOptInAndDoNotAlterRanks() {
        val today = (now + 10800) / 86400 * 86400 - 10800
        val live = listOf(6, 5, 3, 2).flatMap { day ->
            (1..9).map { slot ->
                val t = today - day * 86400 + slot * 1200
                val rows = (1..4).mapNotNull { kart ->
                    val pilot = slot - kart
                    if (pilot !in 0..5) return@mapNotNull null
                    saved(t, kart.toString(), if (kart == 1 && day <= 3) 29700 else 30000,
                        (pilot + 1).toString()).drivers.single()
                }
                LiveFinish("test-$t", "Race", t, t, t + 300, rows)
            }
        }
        val normal = KartAnalysis.scores(club, 7, emptyList(), live, now)
        val enabled = KartAnalysis.scores(club, 7, emptyList(), live, now, trends = true)
        check(normal.all { it.trend == null } && normal == enabled.map { it.copy(trend = null) })
        val result = checkNotNull(enabled.first { it.id == "1" }.trend)
        check(result.daysPerWindow == 3 && result.peers.map { it.heats } == listOf(20, 16, 12))
        check(result.change == PaceShift(-1.0, 6, 6, 3, 3))
    }

    @Test fun uncertainOverlapCannotInflateTheSample() {
        val start = now - 3600
        val saved = saved(start + 600, "7", 30000).copy(start = null)
        val row = KartAnalysis.scores(club, 1, listOf(page(start)), listOf(saved), now).single()
        check(row.count == 1 && row.best == 30000 && row.average == 31000)
    }
}
