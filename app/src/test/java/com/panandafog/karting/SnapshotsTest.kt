package com.panandafog.karting

import kotlinx.coroutines.*
import org.junit.Test

class SnapshotsTest {
    @Test fun profileAndWidgetShareOnlyThePendingReadForTheirClub() = runBlocking {
        val cache = Snapshots<Club, String>(2, now = { 0L })
        val reply = CompletableDeferred<String>()
        var loads = 0
        suspend fun refresh() = cache.refresh(Club.PREMIUM) { loads++; reply.await() }
        val profile = async(start = CoroutineStart.UNDISPATCHED) { refresh() }
        val widget = async(start = CoroutineStart.UNDISPATCHED) { refresh() }
        check(cache.refresh(Club.PULKOVO) { "other" } == "other")
        reply.complete("one")
        check(profile.await() == "one" && widget.await() == "one" && loads == 1)
        check(refresh() == "one" && loads == 2)
    }

    @Test fun invalidatedProfileCannotReappearAfterLogoutOrOverwriteAnEdit() = runBlocking {
        val cache = Snapshots<Int, String>(2, lifetime = 60, now = { 0L })
        val old = CompletableDeferred<String>()
        val pending = async(start = CoroutineStart.UNDISPATCHED) { cache.refresh(1) { old.await() } }
        cache.remove(1)
        check(cache.refresh(1) { "another account" } == "another account")
        old.complete("old")
        check(runCatching { pending.await() }.exceptionOrNull() is CancellationException)
        check(cache[1] == "another account")
        val delayed = CompletableDeferred<String>()
        val editing = async(start = CoroutineStart.UNDISPATCHED) { cache.refresh(1) { delayed.await() } }
        cache[1] = "edited"
        delayed.complete("old")
        check(editing.await() == "edited" && cache[1] == "edited")
    }

    @Test fun cancelledScreenReleasesOtherReadersAndFailuresAreRetried() = runBlocking {
        var clock = 0L
        val cache = Snapshots<Int, String>(2, lifetime = 60, now = { clock })
        cache[1] = "saved"
        val first = launch(start = CoroutineStart.UNDISPATCHED) { cache.refresh(1) { awaitCancellation() } }
        val other = async(start = CoroutineStart.UNDISPATCHED) { cache.refresh(1) { "second" } }
        clock = 60
        check(cache[1] == null)
        first.cancelAndJoin()
        check(withTimeout(2000) { other.await() } == "second" && cache[1] == "second")
        val fail = CompletableDeferred<Unit>()
        suspend fun fetch() = runCatching { cache.refresh(1) { fail.await(); error("offline") } }
        val reader = async(start = CoroutineStart.UNDISPATCHED) { fetch() }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { fetch() }
        fail.complete(Unit)
        check(reader.await().isFailure && waiter.await().isFailure && cache[1] == "second")
        check(cache.refresh(1) { "new" } == "new")
    }

    @Test fun recentReadsDoNotExtendExpiration() {
        var clock = 0L
        val cache = Snapshots<Int, String>(2, lifetime = 100, now = { clock })
        cache[1] = "one"
        clock = 99
        check(cache[1] == "one")
        clock++
        check(cache[1] == null)
    }

    @Test fun evictsByRecencyAndWeightAndDoesNotKeepObsoleteOversizedPages() {
        val cache = Snapshots<Int, String>(2, budget = 5, weight = { it.length }, now = { 0L })
        cache[1] = "1"
        cache[2] = "2"
        check(cache[1] == "1")
        cache[3] = "3"
        check(cache[2] == null)
        cache[4] = "44444"
        check(cache[1] == null && cache[3] == null && cache[4] == "44444")
        cache[4] = "444444"
        check(cache[4] == null)
    }

    @Test fun separatesClubsAndFiltersAndPreservesLastGoodPageOnError() = runBlocking {
        val pages = Snapshots<RankingKey, List<String>>(4, now = { 0L })
        val key = RankingKey(Club.NARVSKAYA, false, 14)
        pages.refresh(key) { listOf("first") }
        check(pages[key.copy(club = Club.PREMIUM)] == null && pages[key.copy(karts = true)] == null)
        check(pages[key.copy(days = 1)] == null)
        val state = Load.Ready(checkNotNull(pages[key]))
        check(read { pages.refresh(key) { error("Offline") } } == Load.Error)
        check(state.afterFailure() == Load.Ready(listOf("first"), stale = true))
        check(pages[key] == state.items && Load.Loading.afterFailure() == Load.Error)
        pages.refresh(key) { emptyList() }
        check(pages[key]?.isEmpty() == true)
    }

    @Test fun cancelledReadCannotReplaceCurrentData() = runBlocking {
        val cache = Snapshots<Int, String>(1, now = { 0L })
        cache[1] = "new"
        launch {
            cache.refresh(1) { cancel(); "late" }
        }.join()
        check(cache[1] == "new")
    }

    @Test fun firstPageRefreshKeepsOnlyConnectedOlderResults() {
        fun race(id: Long) = Race(id, "Heat", "", "", 3)
        val before = (5L downTo 1).map(::race)
        val latest = listOf(race(6), race(5), race(4).copy(name = "Updated"))
        val merged = checkNotNull(Page(latest, 3).withOlder(before))
        check(merged.map { it.id } == (6L downTo 1).toList())
        check(merged[2].name == "Updated")
        check(Page(latest, null).withOlder(before) == null)
        check(Page(listOf(race(8)), 7).withOlder(before) == null)
    }

    @Test fun primoBestPageSeparatesFiltersAndRemovesRepeatedRanks() {
        val pages = Snapshots<Map<String, String>, List<BestPage>>(6, now = { 0L })
        val input = org.json.JSONObject("""{"total":20,"nextStart":3,"rows":[
            {"rank":1,"name":"A","time":"33.000"},{"rank":1,"name":"A","time":"33.000"},
            {"rank":2,"name":"B","time":"34.000"}]}""")
        val key = mapOf("kart" to "A", "period" to "day", "search" to "")
        pages[key] = listOf(BestPage(input))
        val page = checkNotNull(pages[key]).single()
        check(page.rows.size == 2 && page.next == 3 && page.total == 20)
        check(pages[key + ("period" to "year")] == null && pages[key + ("search" to "B")] == null)
    }

    @Test fun chartSelectsExactLapAcrossGapsAndClampsAtBothEdges() {
        check(listOf(-.1f, 0f, .25f, .5f, .75f, 1.1f).map { chartLapAt(2, 6, it) } ==
            listOf(2, 2, 3, 4, 5, 6))
        check(chartLapAt(0, 3, .5f) == 2)
        check(chartLapAt(5, 5, .3f) == 5)
    }

    @Test fun paceLabelsAcceptFormattedTimesOnly() {
        check(displayedLap("1:02.345") == 62345)
        check(displayedLap("33,71") == 33710)
        check(displayedLap(lapTime(31001)) == 31001)
        check(listOf(null, "–", "10:00", "-1", "0.000", "1:60.000").all { displayedLap(it) == null })
    }
}
