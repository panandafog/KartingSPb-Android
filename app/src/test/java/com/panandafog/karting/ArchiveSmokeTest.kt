package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.json.JSONObject

class ArchiveSmokeTest {
    @Test fun loadPublicDirectory() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        runBlocking {
            for (club in Club.entries.filter { it != Club.PRIMO }) {
                val url = club.requests.archive(0, publicCatalog = true).url
                val html = PublicReads.load(club, url).decodeToString()
                val request = JSONObject().put("operation", "recent").put("html", html)
                val page = JSONObject(club.directory(request))
                val pilots = page.getJSONArray("rows").objects().map(PilotRow::decode)
                println("$club pilots=${pilots.size} next=${page.has("next")}")
                check(pilots.isNotEmpty() && pilots.all { it.id != null })
                // Open by number alone, as if the selected racer were absent from the local directory.
                val id = checkNotNull(archivePilotId(pilots.first().id.toString()))
                val profile = PublicTiming.profile(club, id)
                check(PilotRow(id, null, "").withArchiveName(profile).name.isNotBlank())
                println("$club directProfile=true races=${profile.heats.size}")
                val heats = page.getJSONArray("heats")
                val firstRows = (0 until minOf(3, heats.length())).firstNotNullOfOrNull { index ->
                    club.publicRoster(heats.getLong(index)).takeIf { it.isNotEmpty() }
                }
                check(!firstRows.isNullOrEmpty() && firstRows.all { it.id != null && it.name.isNotBlank() })
                println("$club public roster=${firstRows.size} linked karts=${profile.heats.count { it.kartId != null }}")
            }
        }
    }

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
