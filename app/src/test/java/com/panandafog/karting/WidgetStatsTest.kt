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
            "races":2,"memberships":[],"fields":{"firstName":"","name":"","alias":""}}"""))
        val stats = WidgetStats.box(Club.PREMIUM, profile)
        assertEquals("0", stats.wins)
        assertEquals("2", stats.races)
        assertFalse(stats.encode().contains("account-99"))
        assertFalse(stats.encode().contains("Private"))
    }

    @Test fun primoUsesLatestRaceAndLogoutDropsTheNumbers() {
        val stats = WidgetStats.primo(JSONObject("""{"lastBestLap":21234,"lapCount":"9","races":"1","nickname":"private"}"""))
        assertEquals("21.234", stats.best)
        assertEquals("9", stats.laps)
        assertEquals(Club.PRIMO, stats.club)
        assertFalse(WidgetStats.decode(WidgetStats(Club.PRIMO).encode())!!.hasStats)
        assertNull(WidgetStats.decode("bad data"))
    }
}
