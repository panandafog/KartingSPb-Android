package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import okhttp3.*
import okio.ByteString
import org.json.JSONObject
import java.io.IOException
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.TimeUnit

private val timingClient = OkHttpClient.Builder()
    .followRedirects(false).pingInterval(15, TimeUnit.SECONDS).build()

internal fun timingSocket(request: Request, subscription: String, track: String, direct: Boolean) = callbackFlow {
    val state = TimingStream(track, direct)
    val socket = timingClient.newWebSocket(request, object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(subscription)
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            state.apply(text)?.let { trySend(it) }
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(IOException()) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { close(IOException()) }
    })
    awaitClose { socket.cancel(); state.close() }
}.conflate()

internal class LiveEndpoint private constructor(
    private val url: String, private val subscription: String, private val track: String
) {
    companion object {
        fun parse(settings: String, track: String, venue: String): LiveEndpoint {
            val input = JSONObject().put("settings", settings).put("venue", venue)
            val bytes = NativeArchive.configuration(input.toString().encodeToByteArray(), track)
                ?: throw IOException("Invalid live endpoint")
            val data = JSONObject(bytes.decodeToString())
            return LiveEndpoint(data.getString("url"), data.getString("subscription"), track)
        }
    }

    fun boards() = timingSocket(Request.Builder().url(url).build(), subscription, track, direct = true)
}

enum class BoxPhase { WAITING, RUNNING, PAUSED, STOPPED, FINISHED, SNAPSHOT, WARMUP, OTHER }

private fun JSONObject.number(field: String) = if (isNull(field)) null else getInt(field)

internal class TimingStream(private val track: String, private val direct: Boolean) : Closeable {
    private companion object { val next = AtomicLong() }
    private var stream = next.incrementAndGet()

    @Synchronized fun apply(text: String): Board? {
        if (stream == 0L) return null
        val bytes = NativeArchive.frame(text.encodeToByteArray(), stream, track, direct) ?: return null
        val frame = JSONObject(bytes.decodeToString())
        val phase = if (direct) BoxPhase.entries.firstOrNull { it.name == frame.value("phase") } ?: BoxPhase.OTHER else null
        val rows = frame.getJSONArray("rows").objects().map {
            LiveRow(it.getString("id"), it.value("name") ?: "–", it.value("kart"), it.positive("position"),
                it.optInt("laps", 0), it.positive("best"), it.positive("last"), it.number("gap"),
                it.optLong("publicID").takeIf { id -> id > 0 }, it.value("person"),
                it.positive("gapLaps"), it.number("interval"), it.positive("average"), it.number("delta"),
                it.optLong("lapStart").takeIf { start -> start > 0 }, it.optLong("duration").takeIf { ms -> ms > 0 })
        }
        return Board(frame.getString("title"), rows, frame.optLong("lastPassing").takeIf { it > 0 },
            phase = phase, raceID = frame.value("raceID"), expiresAt = frame.optLong("expiresAt").takeIf { it > 0 },
            started = frame.optLong("started").takeIf { it > 0 }, fastest = frame.positive("fastest"),
            remaining = frame.number("remaining"), seconds = frame.number("seconds"),
            state = BoxPhase.entries.firstOrNull { it.name == frame.value("state") })
    }

    @Synchronized override fun close() {
        if (stream == 0L) return
        NativeArchive.closeStream(stream)
        stream = 0L
    }
}

// An empty Activity Box frame is a valid waiting state. Don't replace it with an older heat.
internal fun liveBoards(account: BoxAccount, club: Club): Flow<Board> {
    if (!club.requests.directLive) return PublicTiming.boards(club)
    return flow { emitAll(account.liveEndpoint(club).boards()) }
        .withFirstFrameTimeout(club.requests.timeoutMillis)
        .catch { failure ->
            currentCoroutineContext().ensureActive()
            if (!club.requests.publicFallback) throw failure
            account.invalidateLive(club)
            emit(Board("", emptyList(), null))
            emitAll(PublicTiming.boards(club))
        }
}

internal fun Flow<Board>.withFirstFrameTimeout(timeoutMillis: Long): Flow<Board> = channelFlow {
    val timeout = launch {
        delay(timeoutMillis)
        close(IOException())
    }
    val collector = launch {
        this@withFirstFrameTimeout.collect {
            timeout.cancel()
            send(it)
        }
        close()
    }
    awaitClose { timeout.cancel(); collector.cancel() }
}
