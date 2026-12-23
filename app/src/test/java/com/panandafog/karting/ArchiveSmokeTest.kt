package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

class ArchiveSmokeTest {
    @Test fun loadPublicRaces() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        runBlocking {
            for (club in Club.entries) {
                val page = Archive.races(club)
                val races = page.races
                check(races.isNotEmpty() && races.distinctBy { it.id }.size == races.size)
                val race = races.first { it.count == null || it.count >= 2 }
                val drivers = Archive.results(club, race.id)
                val laps = drivers.sumOf { it.laps.size }
                println("$club races=${races.size} drivers=${drivers.size} laps=$laps next=${page.next != null}")
                check(drivers.isNotEmpty() && laps > 0)
                if (club == Club.PREMIUM && page.next != null) {
                    val older = Archive.races(club, page.next)
                    check(older.races.any { old -> races.none { it.id == old.id } })
                }
            }
        }
    }
}
