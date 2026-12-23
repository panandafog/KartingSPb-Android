package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import java.io.IOException

class ReliabilityTest {
    private val heat = Board("Heat", emptyList(), null)

    @Test fun timingTimesOutBothBeforeAndAfterTheFirstPacket() = runBlocking {
        for (sendFirst in listOf(false, true)) {
            var closed = false
            val frames = flow {
                try {
                    if (sendFirst) emit(heat)
                    awaitCancellation()
                } finally { closed = true }
            }
            val received = mutableListOf<Board>()
            val error = runCatching {
                withTimeout(3_000) {
                    frames.withFrameTimeout(if (sendFirst) 1_000 else 60, 60).toList(received)
                }
            }.exceptionOrNull()
            check(error is IOException && closed)
            check(received.size == if (sendFirst) 1 else 0)
        }
    }

    @Test fun cancellingAConsumerClosesTheStreamWithoutRetry() = runBlocking {
        var closed = false
        val frames = flow {
            try {
                emit(heat)
                awaitCancellation()
            } finally { closed = true }
        }
        check(frames.withFrameTimeout(1_000, 1_000).first() == heat)
        check(closed)
        check(flowOf(heat, heat).withFrameTimeout(1_000).count() == 2)
    }

    @Test fun boundedResponsesAcceptTheLimitWithOrWithoutDeclaredLength() {
        val bytes = byteArrayOf(1, 2, 3)
        check(bytes.inputStream().readBounded(-1, 3).contentEquals(bytes))
        check(bytes.toResponseBody().bounded(3).bytes().contentEquals(bytes))
        check(runCatching { bytes.inputStream().readBounded(-1, 2) }.exceptionOrNull() is IOException)
        check(runCatching { bytes.inputStream().readBounded(10, 4) }.exceptionOrNull() is IOException)
        check(runCatching { bytes.toResponseBody().bounded(2) }.exceptionOrNull() is IOException)
    }
}
