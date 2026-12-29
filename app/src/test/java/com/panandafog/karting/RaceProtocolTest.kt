package com.panandafog.karting

import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class RaceProtocolTest {
    @Test fun archiveReportKeepsRaceAndDriverDetailsSeparate() {
        val html = """<script class="race-data">{"id":42,"name":"Race","startedAt":"1 Jan 2026, 12:00",
            "raceLabel":"Race","direction":1,"weather":{"temperature":"20","description":"clear sky"},
            "hasStints":true,"drivers":[{"id":11,"name":"Alex","displayName":"Alias","crew":"Team","kart":"7"},
                {"id":12,"name":"Alex"}],
            "laps":[[{"time":"32.120","p":"P2","g":"+0.3","ig":"+0.1","kind":"race","stintNumber":1,"stintEnd":true},null],
                [{"time":"45.000","kind":"pit","stintNumber":2},null]],
            "stats":[{"name":"Best","values":["32.120",null],"deltas":["+0.2",null]},
                {"name":"S1 Avg","values":["32.500", null]}],
            "pits":[{"lap":2,"driverId":11,"driverName":"Alex","karts":"7 → 8","time":"12:30:00","pitlane":"5.4"}],
            "bestLap":{"lap":1,"driver":0,"time":"32.120"}}</script>"""
        val bytes = checkNotNull(NativeArchive.parse(html.encodeToByteArray(), 42, Club.PREMIUM.key, 0, false))
        val drivers = Archive.decodeDrivers(bytes.decodeToString())
        val first = drivers.first()
        val report = checkNotNull(first.details.report)
        check(report === drivers.last().details.report && report.source?.endsWith("/42") == true)
        check(report.metadata.any { it.value == "20" } && report.highlights.single().value == "Alias")
        check(first.details.pits.single().change == "7 → 8" && drivers.last().details.pits.isEmpty())
        check(first.details.crew == "Team" && first.details.bestNumber == 1)
        check(first.details.facts.single().comparison == "+0.2")
        check(first.details.stints.single().facts.single().value == "32.500")
        val lap = first.laps.first().details
        check(lap.gap == "+0.3" && lap.interval == "+0.1" && lap.stint == 1 && lap.labels.size == 2)
        check(chartLines(drivers, false).single().values == mapOf(1 to 32120))
        check(chartLines(drivers, false, includeMarked = true).single().values[2] == 45000)
    }

    @Test fun activityBoxRetainsBestNumberTimestampAndMissingProtocolState() {
        val race = PersonalRace("r", "Race", "", null, null)
        val session = """[{"id":"a","alias":"Alex","position":1}]"""
        val laps = """[{"participantId":"a","lapNumber":1,"LapTimeMs":32001,"kartNumber":"5",
            "position":1,"startTime":"2026-03-01T22:04:00Z"}]"""
        fun details(data: String?) = PersonalResults.drivers(Club.PREMIUM.key, race, session, null, data).single()
        val driver = details(laps)
        check(driver.details.bestNumber == 1 && driver.details.report?.unavailable == false)
        check(driver.laps.single().details.recorded != null)
        check(details(null).details.report?.unavailable == true)
    }

    @Test fun kartChronoStartAndFlagsSurviveButPostFinishLapsDoNotAffectComparison() {
        val bytes = ByteBuffer.allocate(52 * 3).order(ByteOrder.LITTLE_ENDIAN)
        fun record(number: Int, position: Int, ms: Int, flags: Int) {
            val offset = 52 * number
            bytes.putInt(offset + 4, number).putInt(offset + 8, number).putInt(offset + 16, position)
                .putInt(offset + 32, ms).putInt(offset + 44, flags)
        }
        record(0, 3, 0, 2)
        record(1, 2, 32100, 4)
        bytes.putInt(52 + 12, 2).putInt(52 + 48, 8100)
        record(2, 1, 30000, 16)
        val encoded = Base64.getEncoder().encodeToString(bytes.array())
        val html = """<script>var jsCompetitors = {"1":{"name":"Pilot","laps":1,"binary_laps":"$encoded"}};</script>
            <div id="dataRow" competitorId="1"><div id="best_lap_time">32.100</div></div>"""
        val json = checkNotNull(NativeArchive.parse(html.encodeToByteArray(), 75, Club.DRIVE.key, 0, true))
        val drivers = Archive.decodeDrivers(json.decodeToString())
        val laps = drivers.single().laps
        check(laps.first().details.start && laps[1].details.raceLap == 2)
        check("Жёлтый флаг" in laps[1].details.labels && "После финиша" in laps.last().details.labels)
        check(chartLines(drivers, true).single().values == mapOf(0 to 3, 1 to 2))
        check(chartLines(drivers, false, 3).single().values == mapOf(1 to 8100))
        check(chartLines(drivers, false, includeMarked = true).single().values == mapOf(1 to 32100))
    }

    private val timed = Lap(1, "32.000", "P2", null, true, 32000, sectors = listOf(10100, null, 9800))
    private fun driver(vararg laps: Lap) = Driver("1", "Pilot", "2", null, null, null, null, laps.toList())

    @Test fun classificationStillLeadsToTheKartWhenThereIsNoReplay() {
        val classified = driver().copy(publicId = 5)
        for (source in listOf(Provider.ARCHIVE, Provider.KART_CENTER, Provider.ACTIVITY_BOX, Provider.SAVED_LIVE)) {
            check(classified.hasKartDetails(source))
            check(classified.copy(kart = null, bestKart = "4").hasKartDetails(source))
            check(!classified.copy(kart = "–").hasKartDetails(source))
        }
        check(!classified.copy(kart = "SR5 R").hasKartDetails(Provider.KART_CENTER))
    }

    @Test fun onlyTrueStartsGetPositionZeroAndMissingLapsStayMissing() {
        val missing = Lap(0, "–", "P3", null, false, 0)
        val start = missing.copy(details = LapDetails(start = true))
        val deleted = timed.copy(number = 2, counted = false)
        val drivers = listOf(driver(start, missing.copy(position = "P4"), timed, deleted, timed.copy(number = 3)))
        check(chartLines(drivers, true).single().values == mapOf(0 to 3, 1 to 2, 3 to 2))
        check(chartLines(drivers, false, includeMarked = true).single().values == mapOf(1 to 32000, 3 to 32000))
        check(bestReadings(chartLines(drivers, false)).single().lap == 1)
    }

    @Test fun compareOnlyPublishedSectorsAndKeepPartialReadingsOffTimeChart() {
        val partial = Lap(2, "–", null, null, false, 0, false, listOf(9000), details = LapDetails(sectorOnly = true))
        val marked = timed.copy(pace = false, milliseconds = 30000, sectors = listOf(8500))
        val drivers = listOf(driver(timed, marked, partial), driver(partial))
        check(canChart(drivers.last()) && sectorIndices(drivers) == listOf(0, 2))
        check(chartLines(drivers, false, 0, true).first().values == mapOf(1 to 10100, 2 to 9000))
        check(chartLines(drivers, false, 1).isEmpty())
        check(chartLines(drivers, false, 2).single().values == mapOf(1 to 9800))
        check(chartLines(drivers, false, includeMarked = true).single().values == mapOf(1 to 32000))
    }

    @Test fun finalSectorsAreNotAssignedToIndividualLaps() {
        fun row(value: String) = driver().copy(details = DriverDetails(facts = listOf(ResultFact("S1", value, null))))
        val drivers = listOf(row("10.000"), row("9.987"), row("–"))
        check(chartLines(drivers, false, 0).isEmpty())
        check(publishedSectors(drivers).single().second == listOf(ChartReading(1, 9987), ChartReading(0, 10000)))
    }

    @Test fun selectedReadingsUseTheExactCrossingAndDoNotFillGaps() {
        val marked = timed.copy(pace = false, milliseconds = 28000, sectors = listOf(8100), position = "P4")
        val later = timed.copy(number = 3, milliseconds = 31000, live = LiveLapInfo("8", 350, null, 130, null))
        val drivers = listOf(driver(timed, marked, later), driver(timed.copy(position = "P1")))
        val times = chartLines(drivers, false, includeMarked = true)
        check(lapReadings(times, 1).map { it.index } == listOf(0, 1))
        check(lapReadings(times, 1).first().result === timed)
        check(lapReadings(times, 2).isEmpty())
        check(lapReadings(times, 3) == listOf(ChartReading(0, 31000, later)))
        check(bestReadings(times).first().result?.live?.kart == "8")
        val positions = lapReadings(chartLines(drivers, true), 1)
        check(positions.map { it.value } == listOf(1, 4))
        check(positions.last().result === marked)
    }

    @Test fun partialPrimoCrossingHasOnlyItsActualSectors() {
        val partial = timed.copy(counted = false, pace = false, position = null,
            sectors = listOf(0, null, 6400, null, 5300), details = LapDetails(sectorOnly = true))
        val drivers = listOf(driver(partial))
        check(sectorIndices(drivers) == listOf(2, 4))
        check(chartLines(drivers, false, includeMarked = true).isEmpty())
        check(chartLines(drivers, true).isEmpty())
        check(lapReadings(chartLines(drivers, false, sector = 4), 1).single().result?.chartTime == null)
    }
}
