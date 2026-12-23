package com.panandafog.karting

import org.junit.Test

class PilotTest {
    private val laps = listOf(1, 2, 4).map { Lap(it, lapTime(32000 + it), if (it == 2) null else "P1", null, true, 32000 + it) }
    private val driver = Driver("1", "Pilot", "14", null, 3, null, null, laps)

    @Test fun profileBridge() {
        val json = """{"name":"A","races":2,"laps":7,"heats":[{"id":2,"date":"01.12","name":"Race","milliseconds":33200}]}"""
        val profile = PilotProfile.decode(org.json.JSONObject(json))
        check(profile.heats.single().id == 2L && profile.heats.single().best == "33.200")
        check(profile.races == 2 && profile.laps == 7)
    }

    @Test fun avoidAmbiguousLinks() {
        val full = driver.copy(best = "32.001", laps = (1..4).map { Lap(it, lapTime(32000 + it), null, null, true, 32000 + it) })
        val archive = full.copy(publicId = 5)
        fun matched(vararg candidates: Driver, aligned: List<Int> = emptyList()) =
            PilotLinks.link(Club.REVO, listOf(full), listOf(candidates.toList()), aligned).single().publicId
        check(matched(archive) == 5L)
        check(matched(archive, archive.copy(publicId = 6)) == null)
        check(matched(archive.copy(laps = laps)) == null)
        check(matched(archive.copy(laps = laps), aligned = listOf(0)) == 5L)
        check(matched(archive.copy(name = "Other", laps = laps), aligned = listOf(0)) == null)
        check(matched(archive.copy(kart = "8")) == null)
        check(matched(archive.copy(laps = full.laps.reversed())) == null)
        check(PilotLinks.link(Club.REVO, listOf(full, full), listOf(listOf(archive)), emptyList()).all { it.publicId == null })
        check(PilotLinks.link(Club.REVO, listOf(full), listOf(listOf(archive), listOf(archive)), emptyList()).single().publicId == null)
        val row = LiveRow("4", "A", "8", 1, 3, 30025, 30032)
        val board = Board("", listOf(row.copy(publicId = 44)), null, raceID = "51")
        fun live(driver: LiveRow) = PilotLinks.liveId(Club.PREMIUM, driver, Board("", listOf(driver), null, raceID = "ab"), board)
        check(live(row) == 44L)
        check(live(row.copy(kart = "4")) == null)
        check(live(row.copy(last = 30033)) == null)
    }

    @Test fun preserveMissingLapsAndPositions() {
        check(chartLines(listOf(driver), true).single().values == mapOf(1 to 1, 4 to 1))
        check(chartLines(listOf(driver), false).single().values == mapOf(1 to 32001, 2 to 32002, 4 to 32004))
    }
}
