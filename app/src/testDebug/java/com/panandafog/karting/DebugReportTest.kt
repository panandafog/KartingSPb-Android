package com.panandafog.karting

import org.json.JSONObject
import org.junit.Test

class DebugReportTest {
    private val report = DebugReport(28)
    private val club = Club.PREMIUM

    @Test fun driverCheckUsesOnlyUnambiguousRowsAndRedactsAllIdentifiers() {
        val row = Driver("P2", "private name", "private kart", "34.567", 3, null, null, emptyList(),
            publicId = 987654321, person = "private member")
        val raw = row.copy(publicId = null, person = null)
        val pilot = ProtocolPilot(row.name, row.person, 2, 34567)
        check(DriverProbe.locate(row, listOf(raw.copy(position = "P3"), raw)) == 1)
        check(DriverProbe.locate(row, listOf(raw, raw)) == null)
        check(DriverProbe.locate(row, listOf(raw.copy(best = "32.333"))) == null)
        fun report(displayed: Driver, roster: List<ProtocolPilot>, ranked: Driver?) = DriverProbe.report(
            club, displayed, raw, roster, row.publicId, ranked, null, emptyList(), emptyMap(), "private owner")
        val output = report(row, listOf(pilot), row)
        check("PROFILE_LINKED" in output)
        check(listOf("private", "987654321", "34.567", "34567").none { it in output })
        check("AMBIGUOUS_ROSTER" in report(raw, listOf(pilot, pilot), null))
        check("CONFLICT" in report(row, listOf(pilot), row.copy(person = "private other")))
        check("ARCHIVE_ONLY" in report(raw, listOf(pilot.copy(position = 3)), null))
    }

    @Test fun liveContainsOnlyOperationalFields() {
        val board = Board("private heat", listOf(
            LiveRow("private key", "private driver", "private kart", last = 34567, person = "private ID"),
            LiveRow("private alias", publicId = 987654321)
        ), null, phase = BoxPhase.RUNNING, raceID = "private race", received = 1000)
        val info = report.live(club, board, 6000, display = false, identified = true)
        check("private" !in info && "34567" !in info && "987654321" !in info)
        check("Frame age (s): 5" in info && "fresh: true" in info)
        check("With public ID: 1, with provider ID: 1" in info)
        check(liveSource(club, board) == Provider.ACTIVITY_BOX)
        check(liveSource(club, board.copy(phase = null)) == Provider.ARCHIVE)
        check(liveSource(Club.PRIMO, board) == Provider.APEX)
    }

    @Test fun distinguishesMissingStaleAndDisconnectedBoards() {
        val board = Board("", emptyList(), null, received = 1000)
        fun status(value: Board?) = report.live(club, value, 100000, display = true, identified = false)
        check("Waiting for first frame" in status(null))
        check("Disconnected: false, fresh: false" in status(board))
        check("Disconnected: true, fresh: false" in status(board.copy(disconnected = true, received = 99999)))
    }

    @Test fun resultsOmitNamesIdsAndTimings() {
        val lap = Lap(1, "private time", null, null, false, 34567, sectors = listOf(12345))
        val row = Driver("1", "private name", "private kart", null, 1, null, null, listOf(lap),
            publicId = 987654321, person = "private person")
        val info = report.results(club, Provider.ARCHIVE, listOf(row))
        check(listOf("private", "987654321", "34567", "12345").none { it in info })
        check("With sector data: 1" in info)
    }

    @Test fun publishedSectorAndObservedPaceUseCountsOnly() {
        val details = DriverDetails(facts = listOf(ResultFact("S1", "15.432", null)))
        val lap = Lap(1, "31.000", null, null, true, 31000, live = LiveLapInfo("22", null, null, null, null))
        val driver = Driver("1", "private", null, null, null, null, null, listOf(lap),
            pace = DriverPace(0, 0, 31000, 2, 2, null), details = details)
        val info = report.results(club, Provider.SAVED_LIVE, listOf(driver))
        check("With pace: 1, observed laps: 1" in info && "With sector data: 1" in info)
        check("private" !in info && "15.432" !in info && "31000" !in info)
    }

    @Test fun profileLinksAreCountedWithoutPrintingIdentities() {
        val pilot = PilotRow(987654321, "private key", "private name", "private alias")
        val result = report.pilot(club, pilot, listOf(pilot, PilotRow(null, "private ID", "private name")))
        check("987654321" !in result && "private" !in result)
        check("Directory size: 2" in result && "Linked profiles: 1" in result)
    }

    @Test fun catalogueIncludesOnlyKnownRouteFlags() {
        val venue = BoxClub("premium", 0, JSONObject().put("venue", "private venue"))
        val routes = JSONObject().put("ranking.recordsV2", "private URL").put("private route", "private data")
        val session = JSONObject().put("routes", routes).put("scannedCode", "private code")
        val result = report.catalogue(club, BoxSession(venue, JSONObject().put("session", session)))
        check("private" !in result && "ranking.recordsV2: true" in result && "orders.listV2: false" in result)
    }
}
