package com.panandafog.karting

import org.junit.Test

class MyResultTest {
    private val race = PersonalRace("race", null, "", "32.001", 1)

    private fun drivers(race: PersonalRace, count: Int): List<Driver> {
        val session = """[{"id":"a","position":1},{"id":"b","position":2}]"""
        val laps = listOf(32001, 32501, 33001, 34001).take(count).mapIndexed { index, time ->
            """{"participantId":"a","lapNumber":${index + 1},"LapTimeMs":$time}"""
        }.joinToString(prefix = "[", postfix = "]")
        return PersonalResults.drivers("premium", race, session, null, laps)
    }

    @Test fun historyStillShowsWhenTheProtocolIsEmpty() {
        val empty = PersonalResults.drivers("premium", race, "[]", null, null)
        check(empty.isEmpty())
        check(race.myResult(empty) == MyResult(1, "32.001", null))
        check(race.copy(position = null).myResult(empty) == MyResult(null, "32.001", null))
        check(race.copy(best = null).myResult(empty) == MyResult(1, null, null))
        check(race.copy(position = 0, best = "–").myResult(empty) == null)
    }

    @Test fun onlyTheMatchedDriversTimedLapsSupplyPace() {
        val summary = checkNotNull(race.myResult(drivers(race, 4)))
        val pace = checkNotNull(summary.pace)
        check(summary.position == 1 && summary.best == "32.001")
        check(pace.median == 32751 && pace.bestThree == 32501)
        check(pace.count == 4 && pace.nearBest == 2)
    }

    @Test fun shortRunsOnlyShowAvailableMetrics() {
        check(race.myResult(drivers(race, 1)) == MyResult(1, "32.001", null))
        val pace = checkNotNull(race.myResult(drivers(race, 2))?.pace)
        check(pace.bestThree == null && pace.median == 32251 && pace.nearBest == 2)
    }

    @Test fun unmatchedAndAmbiguousDriversDoNotSupplyPace() {
        for (different in listOf(race.copy(position = 2), race.copy(best = "32.002"))) {
            val rows = drivers(different, 3)
            check(rows.any { it.pace != null })
            check(different.myResult(rows) == MyResult(different.position, different.best, null))
        }
        val rows = drivers(race, 3)
        val duplicate = rows.single { it.personal }.copy(name = "Other")
        check(race.myResult(rows + duplicate) == MyResult(1, "32.001", null))
    }
}
