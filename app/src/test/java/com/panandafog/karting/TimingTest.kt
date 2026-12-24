package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Test

class TimingTest {
    @Test fun liveDeltas() = TimingStream("premium", direct = false).use { state ->
        val frame = """{"track":"premium","id":91,"drivers":[{"driver":{"name":"A","id":1},"number":4,"laps":[{"number":1,"time":33500}]}]}"""
        check(state.apply(frame.replace("premium", "revo")) == null)
        check(state.apply(frame)?.rows?.single()?.last == 33500)
        val row = state.apply("""{"id":91,"drivers":[{"driver":{"id":1},"laps":[{"number":2,"time":34500}]}]}""")!!.rows.single()
        check(row.last == 34500 && row.best == 33500 && row.kart == "4" && row.name == "A")
        check(state.apply("""{"id":92}""")!!.rows.isEmpty())
    }

    @Test fun liveRowsKeepEarlierLapsAndResetStintMetrics() = TimingStream("premium", false).use { state ->
        val frame = """{"track":"premium","id":91,"drivers":[{"driver":{"name":"A","id":1},
            "stint":{"number":2,"length":3,"avgTime":33500,"bestTime":33000},
            "laps":[{"number":1,"time":33000},{"number":2,"time":33500},{"number":3,"time":34000}]}]}"""
        val row = checkNotNull(state.apply(frame)).rows.single()
        check(row.previous == 33500 && row.lapBeforePrevious == 33000)
        check(row.stint == LiveStint(2, 3, 33500, 33000))
        val next = """{"id":91,"drivers":[{"driver":{"id":1},"stint":{"number":3}}]}"""
        check(state.apply(next)!!.rows.single().stint == LiveStint(3, null, null, null))
        val fresh = state.apply("""{"id":92,"drivers":[{"driver":{"id":1}}]}""")!!.rows.single()
        check(fresh.stint == null && fresh.previous == null && fresh.lapBeforePrevious == null)
    }

    @Test fun isolateSockets() {
        val first = TimingStream("premium", false)
        val frame = """{"id":91,"drivers":[{"driver":{"name":"A","id":1}}]}"""
        check(first.apply(frame)!!.rows.size == 1)
        TimingStream("premium", false).use { second ->
            check(second.apply("""{"id":91}""")!!.rows.isEmpty())
            first.close()
            check(first.apply(frame) == null)
            check(second.apply(frame)!!.rows.single().publicId == 1L)
        }
        first.close()
    }

    @Test fun racesAndLaps() {
        val races = PersonalResults.history("premium",
            """[{"id":"a","bestTimeMs":32001,"date":"2026-01-02T03:00:00Z","finishPosition":1},{"id":"a"}]""")
        val race = races.single()
        check(race.date.endsWith("06:00") && race.best == "32.001")
        val session = """[{"id":"a","position":1},{"id":"b","position":2}]"""
        val laps = """[{"participantId":"a","lapNumber":1,"LapTimeMs":32001},{"participantId":"a","lapNumber":2,"LapTimeMs":34001}]"""
        val details = """{"id":"a","participants":[{"id":"b","position":2},{"id":"c","position":3}]}"""
        val drivers = PersonalResults.drivers("premium", race, session, details, laps)
        check(drivers.size == 3 && drivers.single { it.personal } === drivers.first())
        check(PersonalResults.drivers("premium", race.copy(position = 2), session, null, laps).none { it.personal })
        check(PersonalResults.drivers("premium", race.copy(id = "x"), session, details, laps).size == 2)
        check(PersonalResults.drivers("premium", race, null, details, null).size == 2)
        check(drivers[0].average == "33.001" && drivers[1].laps.isEmpty())
    }

    @Test fun publicFeeds() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        runBlocking {
            for (club in Club.entries.filter { it != Club.PRIMO }) {
                val drivers = PublicTiming.ranking(club, false, 14)
                drivers.firstOrNull()?.let { record ->
                    val profile = PublicTiming.profile(club, record.id)
                    val heat = profile.heats.firstOrNull()
                    val rows = heat?.let { Archive.results(club, it.id, publicCatalog = true) }.orEmpty()
                    check(rows.any { it.publicId == record.id })
                    println("$club stats=${profile.races != null && profile.laps != null} heats=${profile.heats.size} ids=${rows.count { it.publicId != null }} matched=${rows.any { it.publicId == record.id }} positions=${rows.flatMap { it.laps }.count { it.position != null }}")
                }
                val karts = PublicTiming.ranking(club, true, 14)
                val board = withTimeoutOrNull(9000) { PublicTiming.boards(club).first() }
                println("$club drivers=${drivers.size} karts=${karts.size} live=${board?.rows?.size}")
            }
        }
    }
}
