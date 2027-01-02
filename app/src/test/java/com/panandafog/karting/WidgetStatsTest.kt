package com.panandafog.karting

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WidgetStatsTest {
    @Test fun archiveUsesFastestValidLapWithoutSavingTheDriver() {
        val heats = listOf("1:01.002", "31.403", "—").mapIndexed { index, best ->
            PilotHeat(index.toLong(), "", "", null, best)
        }
        val stats = WidgetStats.archive(Club.DRIVE, PilotProfile("private", 3, 42, heats))
        assertEquals("31.403", stats.best)
        assertEquals("42", stats.laps)
        assertFalse(stats.encode().contains("private"))
        assertEquals(stats, WidgetStats.decode(stats.encode()))
    }

    @Test fun boxKeepsZeroWinsAndOmitsCredentials() {
        val profile = BoxProfile(JSONObject("""{"name":"Private","personId":"account-99","first":0,"best":"32.120",
            "races":2,"second":1,"third":1,"memberships":[],"fields":{"firstName":"","name":"","alias":""}}"""))
        val start = java.time.LocalDateTime.of(2026, 5, 6, 18, 30)
        val race = PersonalRace("private-race", null, "", "32.120", 2, start)
        val stats = WidgetStats.box(Club.PREMIUM, profile, listOf(race, race, race.copy(id = "2", start = start.minusHours(1))))
        assertEquals("2", stats.podiums)
        assertEquals(listOf("06.05  17:30", "06.05  18:30"), stats.samples.map { it.label })
        assertFalse(stats.encode().contains("private-race"))
        assertEquals(stats, WidgetStats.decode(stats.encode()))
        assertEquals("0", stats.wins)
        assertEquals("2", stats.races)
        assertFalse(stats.encode().contains("account-99"))
        assertFalse(stats.encode().contains("Private"))
    }

    @Test fun missingHistoryRetainsOnlyTheSamePilotsSeriesAndAnEmptyPageClearsIt() {
        fun member(person: String, races: Int = 2) = BoxProfile(JSONObject("""{"name":"Private","personId":"$person",
            "best":"32.120","races":$races,"memberships":[],"fields":{"firstName":"","name":"","alias":""}}"""))
        val start = java.time.LocalDateTime.of(2026, 5, 6, 18, 30)
        val results = listOf(PersonalRace("a", null, "", "32.120", 2, start),
            PersonalRace("b", null, "", "32.340", 3, start.plusHours(1)))
        val history = BoxWidgetHistory(Club.PREMIUM)
        assertTrue(history.stats(member("A"), null).samples.isEmpty())
        val loaded = history.stats(member("A"), results)
        assertEquals(2, loaded.samples.size)
        val summary = history.stats(member("A", 3), null)
        assertEquals(loaded.samples, summary.samples)
        assertEquals("3", summary.races)
        assertFalse(summary.encode().contains("Private"))
        assertTrue(history.stats(member("B"), null).samples.isEmpty())
        history.stats(member("B"), results)
        assertTrue(history.stats(member("B"), emptyList()).samples.isEmpty())
        assertTrue(history.stats(member("B"), null).samples.isEmpty())
        history.stats(member("B"), results)
        assertTrue(history.stats(member("B", 0), null).samples.isEmpty())
        assertTrue(BoxWidgetHistory(Club.PREMIUM).stats(member("A"), null).samples.isEmpty())
    }

    @Test fun invalidBoxTimesAreNotPersonalBests() {
        for (time in listOf("0.000", "—")) {
            val profile = BoxProfile(JSONObject("""{"name":"Sample","personId":"1","best":"$time",
                "memberships":[],"fields":{"firstName":"","name":"","alias":""}}"""))
            assertNull(WidgetStats.box(Club.PREMIUM, profile).best)
        }
    }

    @Test fun primoUsesLatestRaceAndLogoutDropsTheNumbers() {
        val stats = WidgetStats.primo(JSONObject("""{"lastBestLap":21234,"lapCount":"9","races":"1","nickname":"private"}"""))
        assertEquals("21.234", stats.best)
        assertEquals("9", stats.laps)
        assertEquals(Club.PRIMO, stats.club)
        assertFalse(WidgetStats.decode(WidgetStats(Club.PRIMO).encode())!!.hasStats)
        assertNull(WidgetStats.decode("bad data"))
    }

    @Test fun trendIsBoundedChronologicalAndBackwardsCompatible() {
        val laps = (10 downTo 1).map { JSONObject().put("number", it).put("milliseconds", 32000 + it) }
        val stats = WidgetStats.primo(JSONObject().put("lastLaps", org.json.JSONArray(laps + laps.first())))
        assertEquals(8, stats.samples.size)
        assertEquals("#3", stats.samples.first().label)
        assertEquals("#10", stats.samples.last().label)
        assertEquals("32.007", stats.average)
        assertEquals(stats, WidgetStats.decode(stats.encode()))
        assertTrue(WidgetStats.decode("""{"club":"${Club.DRIVE.key}","best":"33.005"}""")!!.samples.isEmpty())
    }

    @Test fun archiveUsesOneBestPerHeatAndMoscowTime() {
        val heats = listOf(PilotHeat(2, "", "", "5", "32.900", 3600),
            PilotHeat(1, "", "", "7", "31.403", 0), PilotHeat(2, "", "", "5", "32.600", 3600))
        val stats = WidgetStats.archive(Club.DRIVE, PilotProfile("private", 2, 42, heats))
        assertEquals(listOf(31403, 32600), stats.samples.map { it.ms })
        assertEquals("01.01  03:00", stats.samples.first().label)
        assertEquals(stats, WidgetStats.decode(stats.encode()))
    }
}
