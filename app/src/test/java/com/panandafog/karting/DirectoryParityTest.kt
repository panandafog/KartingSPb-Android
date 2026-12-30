package com.panandafog.karting

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class DirectoryParityTest {
    private val club = Club.PREMIUM
    private val roster = """{"id":710,"drivers":[{"id":17,"name":"First Last","display_name":"Rocket"},
        {"name":"Missing ID"},{"id":17,"name":"Dupe"},{"id":22,"display_name":"Novice"}]}"""
    private val ranking = """[{"position":1,"participant":"Rocket","personId":123,
        "score":"30.210","kart":"7","date":"1970-01-01T00:00:00Z"}]"""

    @Test fun historicalNicknameResolvesOnlyToRowsStillInTheSelectedDirectory() {
        val current = PilotRow(52, "person", "New name", favorite = true)
        val history = listOf(PilotRow(52, null, "Old", "Орёл"), PilotRow(101, null, "#52"))
        check(club.matchPilotHistory(listOf(current), "орел", history) == listOf(current))
        check(club.matchPilotHistory(listOf(current), "old", history) == listOf(current))
        check(club.matchPilotHistory(listOf(current), "#52", history) == listOf(current))
        check(club.matchPilotHistory(listOf(current.copy(id = 9)), "old", history).isEmpty())
    }

    @Test fun publicRosterUsesPublishedIdsAndValidatesHeatForBothFormats() {
        val drivers = club.decodeRoster(710, roster)
        check(drivers.map { it.id } == listOf(17L, 22L))
        check(drivers.first().alias == "Rocket")
        check(Club.DRIVE.decodeRoster(710, " <script class='race-data'>" + roster + "</script>") == drivers)
        check(runCatching { club.decodeRoster(711, roster) }.isFailure)
        check(runCatching { club.decodeRoster(710, "<html>Not a roster</html>") }.isFailure)
        check(club.filterPilots(drivers, "rocket").single().id == 17L)
    }

    @Test fun scannedPagesResumeAfterFailureWithoutRefetchingCompletedRaces() = runBlocking {
        val index = RosterIndex()
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val first = index.scan((1L..8L).toList() + 1L, { id ->
            peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            delay(3)
            active.decrementAndGet()
            if (id == 4L) throw IOException()
            listOf(PilotRow(id, "123", "Test", favorite = true))
        }) {}
        check(peak.get() in 2..3 && first == listOf(4L))
        val copy = RosterIndex()
        copy.restore(index.snapshot())
        check(copy.rows.none { it.favorite || it.person != null })
        check(copy.scan((1L..8L).toList(), { id -> check(id == 4L); emptyList() }) {}.isEmpty())
        check(copy.scan((1L..8L).toList(), { error("Repeated roster") }) {}.isEmpty())
    }

    @Test fun cacheEvictsOldResultsAndStopsOnThrottling() = runBlocking {
        val index = RosterIndex(190)
        for (i in 1L..17L) index.record(i, listOf(PilotRow(i, null, "Driver")))
        check(index.snapshot().size <= 190 && 17L in index && 1L !in index)
        val requested = mutableListOf<Long>()
        val failed = runCatching {
            index.scan((100L..120L).toList(), { requested += it; throw ProviderReadFailure(429) }) {}
        }
        check(failed.exceptionOrNull() is ProviderReadFailure && requested.size <= 3)
        check(index.scan((200L..210L).toList(), { throw IOException() }) {} == (200L..210L).toList())
    }

    @Test fun directoryResumesOnlyMissingPeriodsAndKeepsPointsOutOfRecords() = runBlocking {
        val store = DirectoryRankings(club)
        val calls = mutableListOf<DirectorySlice>()
        val day = 86400L
        val now = 400 * day
        val older = DirectorySlice(DirectoryWindow.YEAR)
        store.load(now, false, mapOf(DirectoryWindow.ALL to "[]"), { slice, cutoff ->
            calls += slice
            check(cutoff == now)
            if (slice == older) throw IOException()
            if (slice.points) ranking.replace("30.210", "12.000").replace("123", "234") else ranking
        }) {}
        check(store.partial && !store.loading && calls.size == 13)
        check(store.best("123").size == 3 && store.best("234").isEmpty())
        val result = JSONArray(club.directory(JSONObject().put("operation", "directory")
            .put("periodRecords", JSONArray(store.lapRecords()))
            .put("supplementaryRecords", JSONArray(store.supplementary())))).objects().map(PilotRow::decode)
        check(result.first { it.person == "234" }.best == null)
        check(result.first { it.person == "123" }.best == 30210)
        store.load(now + 2, true, emptyMap(), { slice, cutoff ->
            check(slice == older && cutoff == now)
            ranking
        }) {}
        check(!store.partial && store.best("123").getValue(DirectoryWindow.YEAR).ms == 30210)
        store.load(now + 3, false, emptyMap(), { _, _ -> error("Duplicate request") }) {}
        check(older.start(now) == now - 365 * day && older.end(now) == now - 90 * day)
    }

    @Test fun noRetryLoopOnRateLimitAndCancelPropagates() = runBlocking {
        val store = DirectoryRankings(club)
        var calls = 0
        store.load(100, false, emptyMap(), { _, _ -> calls++; throw RateLimited() }) {}
        store.load(101, false, emptyMap(), { _, _ -> error("Immediate retry") }) {}
        check(store.partial && calls == 1)
        val cancelled = runCatching { store.load(200, true, emptyMap(), { _, _ -> throw CancellationException() }) {} }
        check(cancelled.exceptionOrNull() is CancellationException && !store.loading)
    }

    @Test fun interruptedPublicationKeepsSuccessfulSlicesAndResumesWithoutRepeatingThem() = runBlocking {
        val store = DirectoryRankings(club)
        val reads = mutableListOf<DirectorySlice>()
        val now = 400 * 86400L
        val failure = runCatching {
            store.load(now, false, mapOf(DirectoryWindow.TODAY to ranking), { slice, _ ->
                reads += slice
                ranking
            }) { throw CancellationException() }
        }
        check(failure.exceptionOrNull() is CancellationException && store.partial)
        var updates = 0
        store.load(now + 1, false, mapOf(DirectoryWindow.TODAY to ranking), { slice, _ ->
            reads += slice
            ranking
        }) { updates++ }
        check(reads.toSet() == DirectorySlice.plan.toSet() - DirectorySlice(DirectoryWindow.TODAY))
        check(reads.size == reads.distinct().size && updates == 1 && !store.partial)
    }

    @Test fun cancelledPublicSearchResumesAtTheFirstUnreadProtocol() = runBlocking {
        val index = RosterIndex()
        val ids = (1L..9L).toList()
        val attempt = runCatching {
            index.scan(ids, { listOf(PilotRow(it, null, "A")) }) { throw CancellationException() }
        }
        check(attempt.exceptionOrNull() is CancellationException)
        val pending = mutableListOf<Long>()
        val published = mutableListOf<Long>()
        check(index.scan(ids, { pending += it; emptyList() }) { batch ->
            published.addAll(batch.mapNotNull { it.id })
        }.isEmpty())
        check(pending == ids.drop(3))
        check(published == ids.take(3))
        index.scan(ids, { error("Repeated read") }) { error("Repeated publication") }
        Unit
    }
}
