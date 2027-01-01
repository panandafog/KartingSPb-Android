package com.panandafog.karting

import kotlinx.coroutines.*
import org.junit.Test
import java.io.IOException

class PortraitRequestsTest {
    @Test fun revisitingARowJoinsItsRunningRequest() = runBlocking {
        val requests = PortraitRequests<String, Int>(this, 2)
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Int>()
        val row = launch {
            requests.load("pilot") {
                started.complete(Unit)
                result.await()
            }
        }
        started.await()
        row.cancelAndJoin()
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            requests.load("pilot") { error("Downloaded twice") }
        }
        result.complete(42)
        check(next.await() == 42)
    }

    @Test fun rowsThatDisappearWhileInTheQueueDoNotStartDownloads() = runBlocking {
        val requests = PortraitRequests<String, Int>(this, 1)
        val release = CompletableDeferred<Int>()
        val active = async(start = CoroutineStart.UNDISPATCHED) { requests.load("first") { release.await() } }
        val gone = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.load("offscreen") { error("Invisible row started a new download") }
        }
        gone.cancelAndJoin()
        release.complete(1)
        check(active.await() == 1)
        check(withTimeout(2_000) { requests.load("visible") { 2 } } == 2)
    }

    @Test fun failedLoadsCanRetryAndClosingTheOwnerCancelsActiveWork() = runBlocking {
        val owner = CoroutineScope(coroutineContext + SupervisorJob())
        val requests = PortraitRequests<String, Int>(owner, 1)
        try {
            val failure = runCatching { requests.load("pilot") { throw IOException() } }
            check(failure.exceptionOrNull() is IOException)
            check(withTimeout(2_000) { requests.load("pilot") { 3 } } == 3)
            val started = CompletableDeferred<Unit>()
            val item = async { requests.load("pilot") { started.complete(Unit); awaitCancellation() } }
            started.await()
            owner.cancel()
            check(runCatching { item.await() }.exceptionOrNull() is CancellationException)
        } finally { owner.cancel() }
    }
}
