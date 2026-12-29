package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import org.junit.Test

class EngineerDetectionTest {
    private val driver = LiveRow("4", "Rocket", "8", 2, 3, 30025, 30032)
    private val other = LiveRow("5", "Rocket", "2", 1, 3, 30000, 30005)
    private val race = Board("Heat", listOf(driver, other), null, phase = BoxPhase.RUNNING, raceID = "abc")
    private val public = Board("", listOf(other.copy(publicId = 45), driver.copy(publicId = 44)), null, raceID = "51")

    @Test fun automaticDetectionDoesNotWaitForAnotherLapOfAnActiveSnapshot() = runBlocking {
        val feed = ClubFeed()
        val live = driver.copy(person = "123", currentLapTime = 2600)
        feed.board = race.copy(state = BoxPhase.SNAPSHOT, phase = BoxPhase.SNAPSHOT,
            rows = listOf(live), supportsLapProgress = true)
        val task = launch {
            detectPilot(feed, Club.PREMIUM, false, owner = { "123" }, archiveId = { null },
                previous = { error("No history required") }, accepts = { _, _ -> false },
                rankings = { emptyList() }, publicBoards = { error("No other feed required") })
        }
        try {
            withTimeout(3_000) { while (feed.mine == null) delay(25) }
            check(feed.mine?.driver == live)
        } finally { task.cancelAndJoin() }
    }

    @Test fun waitBeforeTheHeatRecognizesTheDriverWhenOnlyThePublicBoardUpdates() = runBlocking {
        val feed = ClubFeed()
        val ready = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        var searches = 0
        val task = launch {
            detectPilot(feed, Club.PREMIUM, true, owner = { "123" }, archiveId = { null },
                previous = { searches++; ready.complete(Unit); 44L },
                accepts = { owner, id -> owner == "123" && id == 44L },
                rankings = { emptyList() }, publicBoards = {
                    flow {
                        try {
                            emit(public.copy(rows = emptyList()))
                            delay(650)
                            check(feed.mine == null)
                            emit(public)
                            awaitCancellation()
                        } finally { closed.complete(Unit) }
                    }
                })
        }
        try {
            withTimeout(6_000) {
                ready.await()
                check(feed.mine == null)
                feed.board = race
                while (feed.mine == null) delay(25)
            }
            check(feed.mine?.driver == driver && searches == 1)
        } finally { task.cancelAndJoin() }
        check(closed.isCompleted)
    }

    @Test fun directIdentityWorksWhileHistoryIsPendingAndStoppingCancelsTheLookup() = runBlocking {
        val feed = ClubFeed()
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val task = launch {
            detectPilot(feed, Club.PREMIUM, true, owner = { "123" }, archiveId = { null },
                previous = {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped.complete(Unit) }
                }, accepts = { _, _ -> false }, rankings = { emptyList() },
                publicBoards = { error("Direct identification needs no secondary board") })
        }
        try {
            withTimeout(4_000) {
                started.await()
                feed.board = race.copy(rows = listOf(driver.copy(person = "123"), other))
                while (feed.mine == null) delay(25)
            }
            check(feed.mine?.driver?.id == driver.id)
        } finally { task.cancelAndJoin() }
        check(stopped.isCompleted)
    }
}
