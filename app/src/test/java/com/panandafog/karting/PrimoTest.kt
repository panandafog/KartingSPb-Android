package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Test

class PrimoTest {
    private val club = Club.PRIMO
    private val table = """<div><table><tr><th>Driver</th><th>Kart</th><th>Best lap</th></tr>
        <tr><td>A</td><td>12</td><td>29.030</td></tr></table></div>"""
    private val date = """<p class="session-sub">Track — <time dateTime="2026-01-03T08:30:00.000Z"></time></p>"""

    @Test fun onlyNumberedPrimoKartsCanOpenAndAlreadyOpenOnesAreExcluded() {
        for (invalid in listOf(null, "", "SR5 R", "KID", "SR5", "SR5ne", "TRN", "–", "0", "-1", "+7", "2147483648")) {
            check(primoKartNumber(invalid) == null)
        }
        for (label in listOf("7", "07", "#7", "№ 07")) {
            check(primoKartNumber(label) == 7)
            check(primoKartNumber(label, setOf(7, 9)) == null)
        }
        check(primoKartNumber("8", setOf(7, 9)) == 8)
    }

    @Test fun comparePublishedSectorsAcrossTheNativeBridge() {
        val html = """<h1>Race</h1>$date<h2>Final classification</h2><div><table>
            <tr><th>Driver</th><th>Kart</th><th>S4</th><th>S5</th></tr>
            <tr><td>A</td><td>12</td><td>6.200</td><td>5.710</td></tr>
            <tr><td>B</td><td>13</td><td>6.100</td><td>5.800</td></tr></table></div>"""
        val replay = """{"frames":[{"rows":[{"kart_no":"12","driver":"A","last_lap":"29.030","s5":"5.900","laps":3}]}]}"""
        val drivers = Primo.parseResults(18, html, replay)
        val published = publishedSectors(drivers).toMap()
        check(published.keys == setOf(4, 5))
        check(published[4]?.first() == ChartReading(1, 6100))
        check(published[5]?.first() == ChartReading(0, 5710))
        check(sectorIndices(drivers) == listOf(4))
        check(chartLines(drivers, false, 4).single().values == mapOf(3 to 5900))
    }

    @Test fun archiveReplayAndKartRanking() {
        check(!club.usesBox && !club.requests.directLive)
        check(club.requests.archive(0, 1700000000).url.endsWith("?to=2023-11-14"))
        check(club.requests.archive(18).url == "https://kart-center.com/en/results/primo-karting/18")
        check(runCatching { club.requests.profile(18) }.isFailure)
        val html = "<h1>Race</h1>$date<h2>Final classification</h2>$table"
        val replay = """{"frames":[{"rows":[{"kart_no":"12","driver":"A","last_lap":"29.030","position":2,
            "s1":"9.301","s3":"9.008","laps":3}]}]}"""
        val driver = Primo.parseResults(18, html, replay).single()
        check(driver.publicId == null && driver.best == "29.030")
        check(driver.laps.single().sectors == listOf(9301, null, 9008))
        check(Primo.parseResults(18, html, null).single().laps.isEmpty())
        val history = """<h3><a href="/en/results/primo-karting/18">Race</a></h3>$date$table"""
        val page = Primo.kartPage(1700000000, history)
        val run = PrimoKartRun(page.getJSONArray("runs").getJSONObject(0))
        check(run.race.id == 18L && run.kart == 12 && run.pilot == "A" && run.time == 29030)
        check(primoKartNumber(driver.kart) == run.kart)
        check(primoKartNumber(Primo.parseResults(18, html, null).single().kart) == run.kart)
        val older = Primo.kartPage(1700000000, history, page)
        check(older.getJSONArray("runs").length() == 0)
        check(!older.has("url") && older.getJSONArray("rows").getJSONObject(0).getInt("count") == 1)
    }

    @Test fun anonymousPrimoRowsPreserveTimesWithoutCreatingProfiles() {
        val unnamed = """<tr><td>1</td><td>12</td><td></td><td>29.030</td></tr>"""
        val named = """<tr><td>2</td><td>10</td><td>A</td><td>30.001</td></tr>"""
        fun grid(rows: String) = """<div><table><thead><tr><th>Pos.</th><th>Kart</th><th>Driver</th><th>Best lap</th></tr></thead>
            <tbody>$rows</tbody></table></div>"""
        fun heat(rows: String) = "<h1>Race</h1>$date<h2>Final classification</h2>" + grid(rows)
        val replay = """{"frames":[{"rows":[
            {"kart_no":"12","driver":null,"last_lap":"29.030","position":1,"s2":"9.007","laps":2},
            {"kart_no":"10","driver":"A","last_lap":"30.001","position":2,"laps":1},
            {"kart_no":"11","last_lap":"28.111","position":1,"laps":1}]}]}"""
        val drivers = Primo.parseResults(18, heat(unnamed + named), replay)
        val driver = drivers.single { it.kart == "12" }
        check(driver.name.isEmpty() && driver.anonymous && driver.publicId == null && driver.person == null)
        val lap = driver.laps.single()
        check(lap.milliseconds == 29030 && lap.number == 2 && lap.sectors[1] == 9007)
        check(drivers.single { it.kart == "10" }.laps.single().milliseconds == 30001)
        check(PrimoRecognition.searchable(drivers, emptyMap()) == setOf("2"))
        val duplicate = Primo.parseResults(18, heat(unnamed + unnamed), replay)
        check(duplicate.size == 2 && duplicate.all { it.laps.isEmpty() })
        val mixed = Primo.parseResults(18, heat(unnamed + named.replace(">10<", ">12<")), replay)
        check(mixed.all { it.laps.isEmpty() })
        val conflict = replay.replace("\"kart_no\":\"10\"", "\"kart_no\":\"12\"")
        check(Primo.parseResults(18, heat(unnamed), conflict).single().laps.isEmpty())
        val restart = """{"frames":[{"rows":[{"kart_no":"12","last_lap":"29.030","laps":2}]},
            {"rows":[{"kart_no":"12","last_lap":"28.500","laps":1}]}]}"""
        check(Primo.parseResults(18, heat(unnamed), restart).single().laps.isEmpty())
        check(Primo.parseResults(18, heat(unnamed), null).single().best == "29.030")
        val history = """<h3><a href="/en/results/primo-karting/18">Race</a></h3>$date""" + grid(unnamed + named)
        val raw = checkNotNull(NativeArchive.parse(history.encodeToByteArray(), 0, club.key, 0, false))
        val race = org.json.JSONObject(raw.decodeToString()).getJSONArray("races").getJSONObject(0)
        check(race.getInt("count") == 2)
        check(race.getJSONObject("primo").getJSONArray("rows").objects().mapNotNull { it.value("name") } == listOf("A"))
        val runs = Primo.kartPage(1700000000, history).getJSONArray("runs").objects().map(::PrimoKartRun)
        check(runs.single { it.kart == 12 }.let { it.pilot == null && it.time == 29030 })
    }

    @Test fun apexFramesAndPollingAreScoped() {
        check(club.requests.subscription.isEmpty())
        check(club.requests.socket().url.host == "live-data.apex-timing.com")
        TimingStream("primo", false).use { stream ->
            val poll = stream.poll(null)
            check(poll.getString("url").contains("port=8304"))
            val response = stream.poll("1@42@init|r\ntitle1||Race")
            check(response.getString("url").contains("index=42"))
            check(stream.apply(response.getString("payload"))?.title == "Race")
            val grid = """grid||<tr><th data-type="dr">Name</th><th data-type="lap">Laps</th></tr><tr data-id="r9" data-pos="1"><td>A</td><td data-id="l">2</td></tr>"""
            check(stream.apply(grid)?.rows?.single()?.publicId == null)
            check(stream.apply("l||3")!!.rows.single().laps == 3)
            check(stream.apply(stream.poll("1@42@REFRESH_BROWSER").getString("payload"))!!.rows.isEmpty())
        }
    }

    @Test fun publicPrimoSmoke() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        runBlocking {
            val board = withTimeout(35_000) { LiveHub.liveBoards(club).first() }
            println("live state=${board.state} drivers=${board.rows.size}")
            check(!board.disconnected)
            val page = Archive.races(club)
            println("heats=${page.races.size}")
            val heat = page.races.first { (it.count ?: 0) > 1 }
            val drivers = Archive.results(club, heat.id)
            val laps = drivers.flatMap { it.laps }
            println("drivers=${drivers.size} laps=${laps.size} sectors=${laps.count { it.sectors.any { s -> s != null } }}")
            check(drivers.isNotEmpty() && laps.isNotEmpty())
            page.next?.let {
                val next = Archive.races(club, it)
                println("older=${next.races.size}")
                check(next.races.none { old -> page.races.any { old.id == it.id } })
            }
            val groups = Primo.records()
            println("groups=${groups.size} records=${groups.sumOf { it.rows.size }}")
            check(groups.isNotEmpty())
            val karts = Primo.karts(14)
            println("karts=${karts.size}")
            check(karts.isNotEmpty() && karts.all { it.best > 0 && it.count > 0 && it.average >= it.best })
            check(karts.all { kart -> kart.count == kart.runs.size && kart.runs.minOf { it.time } == kart.best })
            println("kart histories=" + karts.sumOf { it.runs.size })
        }
    }
}
