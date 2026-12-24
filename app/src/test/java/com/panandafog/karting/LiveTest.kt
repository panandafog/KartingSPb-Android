package com.panandafog.karting

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveTest {
    @Test fun directFrames() = TimingStream("premium", direct = true).use { state ->
        check(state.apply("ping") == null)
        val frame = """{"S":1,"T":1,"D":[{"D":12,"P":2,"K":"4","T":33012,"L":2},{"D":11,"P":1}]}"""
        val board = checkNotNull(state.apply(frame))
        check(board.rows.first().position == 1 && board.rows.last().last == 33012)
        check(board.rows.all { it.publicId == null } && board.lastPassing == null)
        check(state.apply(frame.replace("\"L\":2", "\"L\":3"))!!.lastPassing != null)
        check(state.apply(frame.replace("\"T\":1", "\"T\":2"))!!.lastPassing == null)
        check(state.apply("{}")!!.phase == BoxPhase.WAITING)
    }

    @Test fun liveClubs() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        val api = ActivityBox(JSONObject(File("../core/.build/checkouts/KartingCore/Resources/ActivityBoxVenues.json").readText()))
        runBlocking {
            for (club in api.clubs) {
                val endpoint = api.liveEndpoint(api.start(club))
                val frame = withTimeout(12000) { endpoint.boards().first() }
                println("${club.key} direct=${frame.phase} drivers=${frame.rows.size}")
            }
        }
    }
}
