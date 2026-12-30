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
