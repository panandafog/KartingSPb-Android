package com.panandafog.karting

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

// Offline checks for the packaged ARM64 Swift bridge and Android's own SQLite and JSON implementations.
@RunWith(AndroidJUnit4::class)
class ProfileAnalyticsTest {
    private val track = Club.PREMIUM

    @Test fun archivedParticipantsAndLiveMetadataSurviveTheArm64Bridge() {
        val roster = track.decodeRoster(710, """{"id":710,"drivers":[{"id":17,"name":"Pilot","display_name":"Рысь"}]}""")
        val data = RosterIndex().apply { record(710, roster) }.snapshot()
        val restored = RosterIndex().apply { restore(data) }
        check(track.filterPilots(restored.rows, "рысь").single().id == 17L)
        val current = PilotRow(17, null, "Updated")
        check(track.matchPilotHistory(listOf(current), "рысь", restored.rows) == listOf(current))
        check(restored.rows.none { it.person != null })
        val html = """<h2>Pilot</h2><table><tbody><tr><td><a href="/tracks/premium/heats/710">Heat</a></td>
            <td><a href="/tracks/premium/karts/4">Kart 04</a></td><td>32.500</td><td>Jan 1, 10:00</td></tr></tbody></table>"""
        val bytes = checkNotNull(NativeArchive.profile(html.encodeToByteArray(), 17L, track.key))
        check(PilotProfile.decode(org.json.JSONObject(bytes.decodeToString())).heats.single().kartId == 4L)
        TimingStream(track.key, direct = false).use { stream ->
            val board = checkNotNull(stream.apply("""{"id":710,"mode":1,"elapsed":62000,"pitlaneKarts":[5,8]}"""))
            check(board.pitlaneKarts == listOf(5, 8) && board.ranking == LiveOrder.BEST_LAP)
            check(board.progressReading(board.received)?.value == "1:02")
            check(stream.apply("""{"id":711}""")!!.pitlaneKarts.isEmpty())
        }
    }

    @Test fun historicalLeaderboardAndPointsUseSeparateDataOnDevice() = runBlocking {
        val data = DirectoryRankings(track)
        val record = """[{"position":1,"participant":"Pilot","personId":123,"score":"30.210","kart":"7","date":"1970-01-01T00:00:00Z"}]"""
        data.load(100_000_000L, false, emptyMap(), { slice, _ ->
            if (slice.points) record.replace("123", "234") else record
        }) {}
        check(!data.partial && data.best("123")[DirectoryWindow.YEAR]?.ms == 30210)
        check(data.best("234").isEmpty() && data.supplementary().isNotEmpty())
    }

    @Test fun primoWithoutDriverNamesKeepsKartLapsOnArm64() {
        val html = """<h1>Заезд</h1><p class="session-sub">Track — <time datetime="2026-01-03T08:30:00.000Z"></time></p>
            <h2>Final classification</h2><div><table>
            <tr><th>Pos.</th><th>Kart</th><th>Driver</th><th>Best lap</th></tr>
            <tr><td>1</td><td>7</td><td> </td><td>29.105</td></tr>
            <tr><td>2</td><td>9</td><td></td><td>30.206</td></tr></table></div>"""
        val replay = """{"frames":[{"rows":[
            {"kart_no":"9","driver":null,"last_lap":"30.206","laps":3},
            {"kart_no":"7","last_lap":"29.105","laps":2}]}]}"""
        val rows = Primo.parseResults(18, html, replay)
        check(rows.map { it.kart } == listOf("7", "9") && rows.all { it.name.isEmpty() })
        check(rows.map { it.laps.single().milliseconds } == listOf(29105, 30206))
        check(rows.all { it.anonymous } && PrimoRecognition.searchable(rows, emptyMap()).isEmpty())
    }

    @Test fun lookupDistinguishesNamesFromArchiveAndClubNumbers() {
        val known = PilotRow(52, null, "Рысь")
        val member = PilotRow(null, "52", "Другой")
        val rows = listOf(known, member)
        check(track.filterPilots(rows, "#0052") == listOf(known))
        check(track.filterPilots(rows, "рысь") == listOf(known))
        check(PilotChoices().connect(PilotRow(52, null, ""), member) == null)
        val race = PersonalRace("r1", "Sprint", "", null, null)
        val roster = protocolRoster(track, race.id) {
            """{"id":"r1","participants":[{"id":"a","alias":"Лётчик","personId":52,"position":1}]}"""
        }
        check(ProtocolIndex(listOf(race), mapOf(race.id to roster)).matches("летч").single().race == race)
    }

    @Test fun profileGraphAndWinnerListUseTheSameMonth() {
        fun race(id: String, date: String) = PersonalRace(id, "Heat", "", "30.123", 2,
            LocalDateTime.parse(date), "Pilot $id", id)
        val races = listOf(race("1", "2026-03-01T00:00"), race("2", "2026-02-28T23:59"))
        val runs = races.map(::ProgressRun)
        val latest = track.progress(runs, "month", null)
        val previous = track.progress(runs, "month", checkNotNull(latest.previous))
        for ((period, expected) in listOf(latest to races.first(), previous to races.last())) {
            check(period.points.single().run.id == expected.id && period.races == 1)
            val filtered = WinnerSelection(period.selected(races), expected.winnerPersonId)
            check(filtered.races == listOf(expected) && filtered.winners.size == 1)
        }
    }

    @Test fun myResultAndSelectedLapUseTheParsedProtocol() {
        val race = PersonalRace("101", "Heat", "", "32.001", 1)
        val session = """[{"id":"a","position":1},{"id":"b","position":2}]"""
        val times = listOf(32001, 32501, 33001, 34001)
        val laps = times.mapIndexed { index, ms ->
            """{"participantId":"a","lapNumber":${index + 1},"LapTimeMs":$ms}"""
        }.joinToString(prefix = "[", postfix = "]")
        val drivers = PersonalResults.drivers(track.key, race, session, null, laps)
        val summary = checkNotNull(race.myResult(drivers))
        val pace = checkNotNull(summary.pace)
        check(summary.position == 1 && pace.median == 32751 && pace.nearBest == 2 && pace.bestThree == 32501)
        val lines = chartLines(drivers, positions = false)
        check(lapReadings(lines, 2).single().value == 32501 && lapReadings(lines, 5).isEmpty())
    }

    @Test fun savedKartAndPeriodRankingsAgreeAfterReopeningTheDatabase() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "kart-history").toFile()
        try {
            fun lap(number: Int, kart: String?, ms: Int) = Lap(number, lapTime(ms), null, null, true, ms,
                live = LiveLapInfo(kart, null, null, null, null))
            val driver = Driver("1", "Driver", "8", "27.000", 3, null, null,
                listOf(lap(1, "#007", 31000), lap(2, null, 27000), lap(3, "8", 29500)))
            val race = LiveFinish("test", "Race", null, 200, 400, listOf(driver))
            FinishStore(directory, track).save(race)
            val db = FinishStore(directory, track)
            val saved = checkNotNull(db.kartHistory("7")).single()
            val restored = checkNotNull(db.details(saved.id))
            val recent = KartAnalysis.scores(track, 1, emptyList(), listOf(restored), now = 500)
            check(saved.best == 31000 && saved.start == 200L)
            check(recent.single { it.id == "7" }.best == saved.best)
            check(db.kartHistory("8")?.single()?.best == 29500)
            check(db.browse(null, "driver")?.single()?.id == saved.id)
        } finally {
            directory.deleteRecursively()
        }
        Unit
    }
}
