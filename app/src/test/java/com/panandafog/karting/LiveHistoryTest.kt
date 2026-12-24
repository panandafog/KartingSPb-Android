package com.panandafog.karting

import org.json.JSONObject
import org.junit.Test

class LiveHistoryTest {
    private val member = "63000000000000001"
    private val row = LiveRow("12", "Alex", "4", 1, 0, person = member)
    private fun board(lap: Int, phase: BoxPhase = BoxPhase.RUNNING, driver: LiveRow = row) =
        Board("Final", listOf(driver.copy(laps = lap, last = 33000 - lap, best = 33000 - lap)), null,
            phase = phase, raceID = "7", started = 1000, received = 1000000L + lap * 33000L)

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
            val roster = if (i == 3) emptyList() else board(i).rows
            recorder.observe(board(i).copy(rows = roster + stable))
        }
        val end = board(4, BoxPhase.FINISHED, row.copy(name = "New", person = null))
        val first = checkNotNull(recorder.observe(end.copy(rows = end.rows + stable))).drivers.first()
        check(first.person == null && first.laps.isEmpty())
    }

    @Test fun keepDistinctStartsAndTheBestObservationEvenWithOneMalformedEntry() {
        val recorder = FinishRecorder()
        for (i in 0..2) recorder.observe(board(i))
        val heat = checkNotNull(recorder.observe(board(3, BoxPhase.FINISHED)))
        val partial = heat.copy(drivers = heat.drivers.map { it.copy(laps = it.laps.takeLast(1)) })
        val nearby = heat.copy(start = 1010)
        check(FinishStore.bounded(partial, listOf(heat, nearby)) == listOf(heat, nearby))
        check(FinishStore.bounded(partial.copy(start = null), listOf(heat, nearby)).size == 3)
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

    @Test fun trimOldestAndDeduplicate() {
        val recorder = FinishRecorder()
        recorder.observe(board(0))
        val finish = checkNotNull(recorder.observe(board(1, BoxPhase.FINISHED)))
        val entries = (1..45).map { finish.copy(heat = "other$it") }
        val bounded = FinishStore.bounded(finish, entries)
        check(bounded.size == FinishStore.LIMIT && bounded.last() == entries[FinishStore.LIMIT - 2])
        check(FinishStore.bounded(finish, bounded) == bounded)
        val large = finish.copy(title = "a".repeat(50000))
        check(FinishStore.bounded(large, entries.map { it.copy(title = large.title) }).size < FinishStore.LIMIT)
    }
}
