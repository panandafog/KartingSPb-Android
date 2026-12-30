package com.panandafog.karting

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.After
import org.junit.Test

class DriveCautionInputTest {
    private val stream = Long.MAX_VALUE - 30
    private val start = 1_800_000_000_123L
    private val grid = """{"111":"A","106":0,"results":{
        "-1":{"3":5,"4":"<b>Blue</b>","6":32001,"10":32001,"13":3},
        "-2":{"3":"7","4":"Red","6":32101,"10":32101,"13":3}}}"""
    private val publicRows = """{"id":"100","rows":[
        {"id":"17","kart":"5","name":" BLUE ","best":32001,"last":32001,"laps":3},
        {"id":"13","kart":"7","name":"Red","best":32101,"last":32101,"laps":3}]}"""
    private val header = "BINLAPS:".encodeToByteArray()

    @After fun close() {
        NativeArchive.closeStream(stream)
        NativeArchive.closeStream(stream + 1)
    }

    private fun send(id: Long, input: JSONObject): JSONObject {
        val raw = checkNotNull(NativeArchive.driveCaution(input.toString().encodeToByteArray(), id))
        return JSONObject(raw.decodeToString())
    }

    private fun frame(text: String, id: Long = stream) {
        check(send(id, JSONObject().put("frame", text)).length() == 0)
    }

    // Same 52-byte little-endian fixture as the iOS race engineer.
    private fun lap(stamp: Long = start, flags: Int = 4) =
        ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(-1).putInt(7).putInt(4).putInt(4).putInt(1)
            putInt(0).putInt(0).putInt(0).putInt(28000)
            putLong(stamp).putInt(flags).putInt(0)
        }.array()

    private val heat = Board("Drive", listOf(
        LiveRow("17", "Blue", "5", 1, 3, 32001, 32001, publicId = 17),
        LiveRow("13", "Red", "7", 2, 3, 32101, 32101, publicId = 13)
    ), null, state = BoxPhase.RUNNING, raceID = "100", received = start)

    private fun crossing(offset: Long, yellow: Boolean = true) =
        DriveFrame.Laps((header + lap(start + offset, if (yellow) 4 else 0)).toByteString())

    @Test fun feedEmitsOnlyFreshTransitionsForTheSameRunningHeat() = runBlocking {
        var now = start
        var board = heat
        val frames = flow {
            emit(DriveFrame.Grid(grid))
            emit(crossing(-2000)) // replay after subscription
            now += 8000
            emit(crossing(1000, false))
            emit(crossing(2000))
            emit(crossing(2000))
            emit(crossing(3000))
            emit(crossing(4000, false))
            board = heat.copy(disconnected = true)
            emit(crossing(5000))
            board = heat
            emit(crossing(5000))
            emit(crossing(6000, false))
            emit(crossing(7000))
            emit(crossing(8000, false))
            now += 30000
            emit(crossing(9000)) // too late
            emit(crossing(30000, false))
            board = heat.copy(state = BoxPhase.FINISHED)
            emit(crossing(31000))
        }
        check(DriveCautions.warnings({ board }, { frames }, { now }).toList() == listOf(start + 2000, start + 7000))
    }

    @Test fun firstFreshFlagRequiresConfirmedDriversAndCancelsTheAuxiliaryFeed() = runBlocking {
        var now = start
        var closed = false
        fun feed() = flow {
            try {
                emit(DriveFrame.Grid(grid))
                now += 2000
                emit(crossing(1000))
            } finally { closed = true }
        }
        check(DriveCautions.warnings({ heat }, { feed() }, { now }).first() == start + 1000)
        check(closed)
        now = start
        val other = heat.copy(rows = heat.rows.map { it.copy(name = "Other") })
        check(DriveCautions.warnings({ other }, { feed() }, { now }).toList().isEmpty())
    }

    @Test fun optionalFeedFailuresAreIsolatedAndSubscriptionUsesOnlyTheTrack() = runBlocking {
        val page = """var trackId = 'circuit-112';"""
        check(DriveCautions.subscription(page) == """{"trackId":"circuit-112"}""")
        check(runCatching { DriveCautions.subscription("trackId = ''") }.isFailure)
        check(DriveCautions.warnings({ heat }, { throw IllegalStateException() }).toList().isEmpty())
    }

    @Test fun publicDriveFeedReceivesGrid() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        runBlocking {
            withTimeout(20_000) {
                DriveCautions.connect().first {
                    it is DriveFrame.Grid && runCatching { JSONObject(it.text) }.getOrNull()?.let { frame ->
                        frame.has("111") || frame.has("results") || frame.has("106")
                    } == true
                }
            }
        }
    }

    private fun packet(bytes: ByteArray = header + lap(), board: String? = publicRows, id: Long = stream): JSONObject {
        val input = JSONObject().put("packet", Base64.getEncoder().encodeToString(bytes))
        if (board != null) input.put("board", JSONObject(board))
        return send(id, input)
    }

    @Test fun requiresKnownHeatValidFramingAndACountedPassing() {
        check(packet().length() == 0)
        frame(grid)
        for (invalid in listOf(lap(), header, header + lap().dropLast(1).toByteArray(), header + lap(flags = 5))) {
            check(packet(invalid).length() == 0)
        }
        val latest = packet(header + lap(start + 2, 0) + lap() + lap(start + 5, 4 or (1 shl 20)))
        check(latest.getLong("passing") == start + 2 && !latest.getBoolean("yellow"))
        val tied = packet(header + lap() + lap(flags = 0))
        check(tied.getLong("passing") == start && tied.getBoolean("yellow") && tied.getBoolean("matched"))
    }

    @Test fun rejectsDifferentOrAmbiguousGridsButPreservesTheTimestamp() {
        frame(grid)
        for (other in listOf(null, publicRows.replace("32101", "32102"),
            publicRows.replace("13", "17"), publicRows.replace("Red", "Other"))) {
            val value = packet(board = other)
            check(value.getString("heat") == "A" && value.getLong("passing") == start)
            check(value.getBoolean("yellow") && !value.getBoolean("matched"))
        }
        check(packet().getBoolean("matched"))
        frame("""{"results":{"-1":{"6":31999}}}""")
        check(packet().getBoolean("matched")) // One board is temporarily a lap ahead.
        check(!packet(board = publicRows.replace("100", "101")).getBoolean("matched"))
    }

    @Test fun partialResultsRemovalReplacementAndSessionResetInvalidateOldLinks() {
        frame(grid)
        check(packet().getBoolean("matched"))
        frame("""{"removeCompetitors":[-1]}""")
        check(!packet().getBoolean("matched"))
        frame("""{"results":{"-1":{"3":"5","4":"Blue"}}}""")
        check(!packet().getBoolean("matched"))
        frame("""{"results":{"-1":{"6":32001}}}""")
        check(packet().getBoolean("matched"))
        frame("""{"replaceCompetitors":[{"oldCompetitorId":-2}]}""")
        check(!packet().getBoolean("matched"))
        frame(grid)
        val before = packet().getString("heat")
        frame("""{"command":"clear","111":"A"}""")
        val cleared = packet()
        check(!cleared.getBoolean("matched") && cleared.getString("heat") != before)
        frame(grid)
        check(packet().getBoolean("matched"))
        frame("""{"111":"B"}""")
        check(!packet().getBoolean("matched"))
        frame("""{"command":"clear"}""")
        check(packet().length() == 0)
    }

    @Test fun doesNotUseRawCompetitorIdAsProfileAndScopesStateToConnection() {
        frame(grid.replace("-1", "17").replace("-2", "13").replace("Blue", "Other"))
        check(!packet().getBoolean("matched"))
        frame(grid, id = stream + 1)
        check(packet(id = stream + 1).getBoolean("matched"))
        frame("""{"106":3}""", id = stream + 1)
        check(!packet(id = stream + 1).getBoolean("matched"))
        NativeArchive.closeStream(stream + 1)
        check(packet(id = stream + 1).length() == 0 && packet().has("passing"))
    }
}
