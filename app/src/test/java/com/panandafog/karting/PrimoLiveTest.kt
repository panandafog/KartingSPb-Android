package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import okhttp3.FormBody
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException

class PrimoLiveTest {
    private val row = LiveRow("r12", "Driver", "5", laps = 4)
    private val board = Board("Race", listOf(row), null, raceID = "alpha")
    private val target = PrimoLiveTarget(board, row)
    private val laps = "D12.L4#9500|0|9300|29002G\nD12.L3#0|0|0|28888\nD120.L1#0|0|0|28000"
    private val info = "D12.P1#1|3|0|0|9520\nD12.INF#<info center='51' member='98123' id='r12'/>"

    @Test fun liveDetailCommandsAndLapData() = runBlocking {
        val data = target.load(60) { request ->
            check(request.url.host == "live-data.apex-timing.com")
            check(request.header("Origin") == "https://www.apex-timing.com")
            check(request.header("Cookie") == null)
            val form = request.body as FormBody
            check(form.value(0) == "8300")
            when (form.value(1)) {
                "D#-60#D12.L" -> laps
                "D#-999#D12.P#1#D12.INF" -> info
                else -> error("Unexpected command")
            }
        }
        check(data.driver.name == row.name && data.driver.best == "28.888")
        check(data.driver.laps.map { it.number } == listOf(3, 4))
        check(data.driver.laps.last().sectors == listOf(9500, null, 9300))
        check(data.member == "98123")
        check(data.pits.single() == PrimoPit(1, 3, 9520))
    }

    @Test fun oneUnavailablePartDoesNotHideTheOther() = runBlocking {
        val previous = target.decode(laps, info)
        val partial = target.load(30) {
            if ((it.body as FormBody).value(1).endsWith(".L")) laps else throw IOException()
        }
        check(partial.lapsAvailable && !partial.infoAvailable)
        check(partial.retaining(previous).pits == previous.pits)
        val other = target.decode("<html>", info).retaining(previous)
        check(!other.lapsAvailable && other.driver.laps.size == 2 && other.member == previous.member)
        val empty = target.decode("error", "error").retaining(previous)
        check(empty.driver.laps.isEmpty() && empty.member == null && empty.pits.isEmpty())
        check(runCatching { target.decode(null, null) }.isFailure)
    }

    @Test fun liveRowCannotCrossHeatsOrDrivers() {
        check(target.current(board.copy(rows = listOf(row.copy(laps = 5))))?.laps == 5)
        check(target.current(board.copy(raceID = "beta")) == null)
        check(target.current(board.copy(rows = listOf(row.copy(name = "Other")))) == null)
        check(target.current(board.copy(rows = listOf(row, row))) == null)
        check(target.current(board.copy(rows = emptyList())) == null)
        check(target.decode(laps, info.replace("51", "52")).member == null)
        check(runCatching { PrimoLiveTarget(board, row.copy(id = "r12#")).route(30) }.isFailure)
    }

    @Test fun emptyPollMeansNoNewDataAndDoesNotEndAnExistingRace() = runBlocking {
        val running = board.copy(state = BoxPhase.RUNNING, received = 1000)
        for (response in listOf("", "1@42@")) {
            val idle = withTimeout(2000) { Primo.polling { response }.first() }
            check(idle.heartbeat && idle.state == BoxPhase.WAITING && !idle.disconnected)
            check(idle.rows.isEmpty() && !idle.trackable(idle.received))
            val retained = flowOf(running, idle).guardReplays().last()
            check(retained == running && !retained.fresh(100_000))
        }
        val reset = withTimeout(2000) { Primo.polling { "1@42@REFRESH_BROWSER" }.first() }
        check(!reset.heartbeat && reset.state == BoxPhase.WAITING)
        check(flowOf(running, reset).guardReplays().last() == reset)
        val error = runCatching { Primo.polling { "<html>error</html>" }.first() }.exceptionOrNull()
        check(error is IOException)
    }

    @Test fun liveBoardSmoke() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        runBlocking {
            val current = withTimeout(40_000) { LiveHub.liveBoards(Club.PRIMO).first() }
            check(!current.disconnected)
            println("Apex state="+current.state+" rows="+current.rows.size+" heartbeat="+current.heartbeat)
            if (current.heartbeat) check(current.state == BoxPhase.WAITING && current.rows.isEmpty())
            val driver = current.rows.firstOrNull() ?: return@runBlocking
            val result = PrimoLiveTarget(current, driver).load(30)
            println("Apex laps="+result.driver.laps.size+" pits="+result.pits.size+" profile="+(result.member != null))
            check(result.driver.laps.all { it.milliseconds > 0 })
        }
    }
}
