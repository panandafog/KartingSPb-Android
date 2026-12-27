package com.panandafog.karting

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test

class LiveHistoryTest {
    private val member = "63000000000000001"
    private val row = LiveRow("12", "Alex", "4", 1, 0, person = member)
    private fun board(lap: Int, phase: BoxPhase = BoxPhase.RUNNING, driver: LiveRow = row) =
        Board("Final", listOf(driver.copy(laps = lap, last = 33000 - lap, best = 33000 - lap)), null,
            phase = phase, raceID = "7", started = 1000, received = 1000000L + lap * 33000L)

    @Test fun repeatedUnnumberedHeatsDoNotShareTargetsOrRecordedLaps() {
        TimingStream("premium", direct = true).use { stream ->
            fun packet(state: Int, lap: Int): Board {
                val json = """{"S":$state,"N":"Rental","D":[{"D":12,"N":"Alex","P":1,"K":"4","T":33012,"L":$lap}]}"""
                return checkNotNull(stream.apply(json))
            }
            val first = packet(1, 0)
            val lap = packet(1, 1)
            val old = DisplayTarget(Club.PREMIUM, first, first.rows.single())
            check(old.resolve(lap) == lap.rows.single())
            // A conflated collector can miss the finish even though the native stream saw it.
            packet(4, 2)
            val next = packet(1, 1)
            check(first.raceID == next.raceID)
            check(!old.sameHeat(next)) { "Selection crossed a restart" }
            check(RaceTracker(old).update(next, next.received) == RaceUpdate.END)
            check(next.isNextHeat(first, next.received))
            check(LiveDriverResult(old, member).update(next, emptyMap()) == null)
            val recorder = FinishRecorder()
            listOf(first, lap, next).forEach { recorder.observe(it) }
            val finish = checkNotNull(recorder.observe(packet(4, 2)))
            check(finish.drivers.single().laps.map { it.number } == listOf(2))
        }
    }

    @Test fun missingLapCountCannotEraseConfirmedLapsOrInventAKartChange() {
        val recorder = FinishRecorder()
        recorder.observe(board(0))
        recorder.observe(board(1))
        val partial = row.copy(kart = "8", hasLapCount = false)
        recorder.observe(board(2).copy(rows = listOf(partial)))
        val finish = checkNotNull(recorder.observe(board(3, BoxPhase.FINISHED)))
        check(finish.changes.isEmpty())
        check(finish.drivers.single().laps.map { it.number } == listOf(1))
        check(finish.drivers.single().person == member)
    }

    @Test fun aDelayedBoardCannotRewindRecordedHistory() {
        val recorder = FinishRecorder()
        (0..2).forEach { recorder.observe(board(it)) }
        recorder.observe(board(0))
        val finish = checkNotNull(recorder.observe(board(3, BoxPhase.FINISHED)))
        check(finish.drivers.single().laps.map { it.number } == listOf(1, 2, 3))
    }

    @Test fun shortDisconnectCanResumeTheSameNumberedHeatButNotAnotherSource() {
        val recorder = FinishRecorder()
        val offline = Board("", emptyList(), null, disconnected = true, received = 1040000)
        recorder.observe(board(0))
        recorder.observe(board(1))
        recorder.observe(offline)
        val end = board(2, BoxPhase.FINISHED)
        val finish = checkNotNull(recorder.observe(end))
        check(finish.drivers.single().laps.map { it.number } == listOf(1, 2))
        check(recorder.observe(end) == null)

        for (next in listOf(end.copy(received = 1200000), end.copy(actualStart = 2000), end.copy(raceID = "9"))) {
            recorder.observe(board(1))
            recorder.observe(offline)
            check(recorder.observe(next) == null)
        }
        recorder.observe(board(1))
        recorder.observe(offline)
        recorder.observe(board(1).copy(phase = null, received = 1050000))
        check(recorder.observe(end) == null)
    }

    @Test fun aNewSocketAloneDoesNotProveTheNextHeatHasStarted() {
        val old = board(1).copy(raceID = "0:Rental", localHeatKey = "local:Rental:1", streamId = 10, actualStart = null)
        val reconnected = old.copy(localHeatKey = "local:Rental:2", streamId = 11)
        check(!reconnected.isNextHeat(old, reconnected.received))
        check(!old.sameHeat(reconnected))
        check(reconnected.isNextHeat(old.copy(streamId = 11), reconnected.received))
        val recorder = FinishRecorder()
        recorder.observe(old)
        check(recorder.observe(reconnected.copy(state = BoxPhase.FINISHED)) == null)
    }

    @Test fun reconnectRetainsTheRecorderOnlyUntilTheSubscriptionEnds() = runBlocking {
        var subscription = 0
        val saved = mutableListOf<LiveFinish>()
        val end = board(2, BoxPhase.FINISHED)
        val frames = flow {
            when (++subscription) {
                1 -> emit(board(1))
                2 -> emit(end)
                else -> {
                    emit(board(0))
                    emit(board(1))
                    emit(Board("", emptyList(), null, disconnected = true, received = 1040000))
                    emit(end.copy(rows = emptyList()))
                    emit(end)
                    emit(end)
                }
            }
        }.recordFinishes { saved.add(it) }
        check(frames.toList().size == 1)
        check(frames.toList() == listOf(end))
        check(saved.isEmpty())
        check(frames.toList().size == 6)
        check(saved.single().drivers.single().laps.map { it.number } == listOf(1, 2))
    }

    @Test fun directFramesKeepOnlyObservedLapsAndOneFinish() {
        val recorder = FinishRecorder()
        TimingStream("premium", direct = true).use { stream ->
            fun frame(phase: Int, lap: Int): Board {
                val json = """{"S":$phase,"T":111,"D":[{"D":12,"P":1,"N":"Alex","K":"4","T":33012,"B":33012,"L":$lap,"personId":$member}]}"""
                return checkNotNull(stream.apply(json))
            }
            check(recorder.observe(frame(4, 5)) == null)
            check(recorder.observe(frame(1, 2)) == null)
            check(recorder.observe(frame(1, 3)) == null)
            check(recorder.observe(frame(2, 3)) == null)
            check(recorder.observe(frame(1, 5)) == null)
            val finish = checkNotNull(recorder.observe(frame(4, 6)))
            check(finish.start == 111L && finish.drivers.single().person == member)
            check(finish.drivers.single().laps.map { it.number } == listOf(3, 6))
            check(finish.matches("alex") && finish.matches("4") && !finish.matches("other"))
            check(recorder.observe(frame(4, 6)) == null)
            check(LiveFinish.decode(JSONObject(finish.json().toString())) == finish)
        }
    }

    @Test fun preserveKartChangesAndGapsWithoutGuessingTheTransitionLapKart() {
        val recorder = FinishRecorder()
        recorder.observe(board(1))
        recorder.observe(board(2, driver = row.copy(gap = 412, interval = 112)))
        val finish = checkNotNull(recorder.observe(board(3, BoxPhase.FINISHED, row.copy(kart = "8"))
            .copy(actualStart = null)))
        check(finish.start == 1000L && finish.matches("4"))
        check(finish.changes.single() == LiveFinish.KartChange("Alex", 3, "4", "8"))
        val driver = finish.drivers.single()
        check(driver.bestKart == null && driver.laps.last().live?.kart == null)
        check(driver.laps.first().live == LiveLapInfo("4", 412, null, 112, null))
        check(LiveFinish.decode(JSONObject(finish.json().toString())) == finish)
    }

    @Test fun missingRowsOrTimesCannotMoveAnEarlierBestLapToTheNewKart() {
        val other = row.copy(id = "32", person = null, name = "Other")
        for (missing in listOf(true, false)) {
            val recorder = FinishRecorder()
            val start = board(1)
            val best = start.rows.single().best
            recorder.observe(start.copy(rows = start.rows + other))
            val swap = board(2, driver = row.copy(kart = "8"))
            val partial = if (missing) emptyList() else listOf(swap.rows.single().copy(best = null))
            recorder.observe(swap.copy(rows = partial + other))
            val end = board(3, BoxPhase.FINISHED, row.copy(kart = "8"))
            val final = end.rows.single().copy(best = best)
            val result = checkNotNull(recorder.observe(end.copy(rows = listOf(final, other))))
            check(result.drivers.first().kart == "8")
            check(result.drivers.first().bestKart == "4")
        }
    }

    @Test fun noCrossingBetweenHeatsSourcesOrParticipants() {
        val recorder = FinishRecorder()
        val end = board(2, BoxPhase.FINISHED)
        listOf(end.copy(raceID = "8"), end.copy(actualStart = 1100), end.copy(disconnected = true), end.copy(phase = null),
            end.copy(rows = listOf(row.copy(id = "99"))), end.copy(received = end.received + 100000L)).forEach {
            recorder.observe(board(1))
            check(recorder.observe(it) == null)
        }
        recorder.observe(board(1))
        val clash = recorder.observe(board(2, BoxPhase.FINISHED, row.copy(person = "998")))
        check(clash?.drivers?.single()?.let { it.person == null && it.laps.isEmpty() } == true)
        recorder.observe(board(1))
        recorder.observe(board(1, BoxPhase.WAITING))
        check(recorder.observe(end) == null)
    }

    @Test fun savedResultsRequireUniquePublicEvidence() {
        val recorder = FinishRecorder()
        for (i in 0..3) recorder.observe(board(i))
        val finish = checkNotNull(recorder.observe(board(4, BoxPhase.FINISHED)))
        val driver = finish.drivers.single().copy(publicId = 22, person = null)
        fun match(start: Long, vararg roster: Driver) =
            finishPairs(Club.REVO, listOf(finish), start, roster.toList())
        check(match(1000, driver).single().person == member)
        check(match(1900, driver).single().id == 22L)
        check(match(1900, driver.copy(laps = emptyList())).isEmpty())
        check(match(1000, driver, driver.copy(publicId = 23)).isEmpty())
        check(match(1000, driver.copy(best = "44.000")).isEmpty())
        check(match(12000, driver).isEmpty())
    }

    @Test fun neverUseANameOrAnAmbiguousLinkToHighlightTheOwner() {
        val driver = Driver("1", "Alex", "1", null, 0, null, null, emptyList(), publicId = 12L)
        val other = driver.copy(person = "321", publicId = 23L)
        val rows = listOf(driver, other)
        check(personalResult(rows, null, null) == null)
        check(personalResult(rows, member, 12L) === driver)
        check(personalResult(rows, "321", 23L) === other)
        check(personalResult(rows, member, 23L) == null)
        check(personalResult(rows + driver.copy(kart = "2"), null, 12L) == null)
        check(personalResult(rows + other.copy(personal = true), null, 12L)?.personal == true)
    }

    @Test fun aReusedSlotAfterMissingFramesDoesNotInheritLapsOrProfile() {
        val recorder = FinishRecorder()
        val stable = row.copy(id = "32", person = null, name = "Other")
        for (i in 0..3) {
            val roster = if (i == 3) emptyList() else board(i, driver = if (i == 2) row.copy(kart = "8") else row).rows
            recorder.observe(board(i).copy(rows = roster + stable))
        }
        val end = board(4, BoxPhase.FINISHED, row.copy(name = "New", person = null))
        val finish = checkNotNull(recorder.observe(end.copy(rows = end.rows + stable)))
        check(finish.changes.isEmpty())
        val first = finish.drivers.first()
        check(first.person == null && first.laps.isEmpty())
    }

    @Test fun keepDistinctStartsAndTheBestObservationEvenWithOneMalformedEntry() {
        val recorder = FinishRecorder()
        for (i in 0..2) recorder.observe(board(i))
        val heat = checkNotNull(recorder.observe(board(3, BoxPhase.FINISHED)))
        val partial = heat.copy(drivers = heat.drivers.map { it.copy(laps = it.laps.takeLast(1)) })
        val nearby = heat.copy(start = 1010)
        check(FinishStore.recent(partial, listOf(heat, nearby)) == listOf(heat, nearby))
        check(FinishStore.recent(partial.copy(start = null), listOf(heat, nearby)).size == 3)
        val entries = org.json.JSONArray().put(heat.json()).put(JSONObject()).put(nearby.json())
        check(FinishStore.decodeHistory(entries) == listOf(heat, nearby))
    }

    @Test fun compareOnlyRecordedLapsUsingSharedPaceRules() {
        val recorder = FinishRecorder()
        for (i in 0..2) recorder.observe(board(i))
        val saved = checkNotNull(recorder.observe(board(3, BoxPhase.FINISHED))).drivers.single()
        val faster = saved.copy(laps = saved.laps.map { it.copy(milliseconds = 31000) })
        val partial = saved.copy(laps = saved.laps.take(1))
        val rows = observedPace(Club.PREMIUM, listOf(saved, faster, partial))
        check(rows.first().pace == DriverPace(1, 1998, 32998, 3, 3, 32998))
        check(rows[1].pace?.gap == 0 && rows.last().pace == null)
        check(rows.first().laps == saved.laps)
    }

    @Test fun workingSetUsesByteBudgetInsteadOfRaceCount() {
        val recorder = FinishRecorder()
        recorder.observe(board(0))
        val finish = checkNotNull(recorder.observe(board(1, BoxPhase.FINISHED)))
        val entries = (1..45).map { finish.copy(heat = "other$it") }
        val bounded = FinishStore.recent(finish, entries)
        check(bounded == listOf(finish) + entries)
        check(FinishStore.recent(finish, bounded) == bounded)
        val large = finish.copy(title = "a".repeat(50000))
        check(FinishStore.recent(large, entries.map { it.copy(title = large.title) }).size < entries.size)
    }
}
