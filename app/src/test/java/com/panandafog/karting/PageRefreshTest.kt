package com.panandafog.karting

import kotlinx.coroutines.*
import org.junit.Test

class PageRefreshTest {
    @Test fun staysVisibleUntilAllLoadsComplete() = runBlocking {
        val refresh = PageRefresh(1)
        val schedule = launch(start = CoroutineStart.UNDISPATCHED) {
            refresh.track { awaitCancellation() }
        }
        refresh.runPage { }
        check(refresh.running)
        schedule.cancelAndJoin()
        check(!refresh.running)
        refresh.track { check(!refresh.running) }
    }

    @Test fun failedLoadsReleaseTheIndicator() = runBlocking {
        val refresh = PageRefresh(1)
        val result = runCatching {
            refresh.runPage { refresh.track { error("Offline") } }
        }
        check(result.isFailure && !refresh.running)
    }
}
