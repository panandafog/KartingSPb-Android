package com.panandafog.karting

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

internal sealed interface DriveFrame {
    data class Grid(val text: String) : DriveFrame
    data class Laps(val bytes: ByteString) : DriveFrame
}

internal data class DrivePassing(val heat: String, val timestamp: Long, val yellow: Boolean, val matched: Boolean)

// Only an active Drive engineer with the optional call enabled needs this second
// subscription. Never feed its competitor IDs, timestamps or heartbeats to LiveHub.
internal object DriveCautions {
    private const val ORIGIN = "https://rodeodrive.kartchrono.com"
    private val trackId = Regex("""\btrackId\s*=\s*['"]([a-zA-Z0-9_-]+)['"]""")
    private val header = "BINLAPS:".encodeUtf8()

    fun subscription(page: String): String {
        val id = trackId.find(page)?.groupValues?.get(1) ?: throw IOException("Missing timing track")
        return """{"trackId":"$id"}"""
    }

    private fun socket(subscription: String): Flow<DriveFrame> = callbackFlow {
        val request = Request.Builder().url("wss://kartchrono.com:9180").header("Origin", ORIGIN).build()
        val connection = timingClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!webSocket.send(subscription)) close(IOException())
            }

            // Never drop or conflate incremental roster changes. If we fall behind,
            // request a fresh snapshot on a new connection.
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > MAX_PAGE_BYTES || trySend(DriveFrame.Grid(text)).isFailure) close(IOException())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (bytes.startsWith(header) && (bytes.size > 1024 * 1024 ||
                    trySend(DriveFrame.Laps(bytes)).isFailure)) close(IOException())
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(IOException()) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { close(IOException()) }
        })
        awaitClose { connection.cancel() }
    }

    internal suspend fun connect(): Flow<DriveFrame> = withContext(Dispatchers.IO) {
        val page = PublicReads.load(Club.DRIVE, "$ORIGIN/online/").decodeToString()
        socket(subscription(page))
    }

    fun warnings(
        current: () -> Board?,
        source: suspend () -> Flow<DriveFrame> = ::connect,
        clock: () -> Long = System::currentTimeMillis
    ): Flow<Long> = flow {
        val frames = source()
        val connected = clock()
        val gate = EngineerCaution()
        var heat: String? = null
        TimingStream(Club.DRIVE.key, direct = false).use { stream ->
            frames.collect { frame ->
                val board = current()
                val event = withContext(Dispatchers.Default) { stream.drivePassing(frame, board) } ?: return@collect
                val latest = current()
                val now = clock()
                val sameRace = event.matched && board != null && latest != null &&
                    board.sameHeat(latest) && board.streamId == latest.streamId && latest.canSelectVoice(now)
                val reset = heat != null && heat != event.heat
                heat = event.heat
                if (gate.passing(event.timestamp, event.yellow, now, reset) && sameRace && event.timestamp > connected) {
                    emit(event.timestamp)
                }
            }
        }
    }.retryWhen { failure, attempt ->
        if (failure !is IOException) return@retryWhen false
        delay(5_000L shl attempt.coerceAtMost(3).toInt())
        true
    }.catch { failure ->
        if (failure !is Exception) throw failure
        // This optional feed cannot interrupt lap calls, driver identification or the race service.
        currentCoroutineContext().ensureActive()
    }
}
