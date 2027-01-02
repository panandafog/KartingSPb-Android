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

internal val timingClient = OkHttpClient.Builder()
    .followRedirects(false).pingInterval(15, TimeUnit.SECONDS).build()

internal fun timingSocket(request: Request, subscription: String, track: String, direct: Boolean) = callbackFlow {
    val state = TimingStream(track, direct)
    val socket = timingClient.newWebSocket(request, object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (subscription.isNotEmpty()) webSocket.send(subscription)
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.length > MAX_PAGE_BYTES) {
                close(IOException("Timing frame too large"))
                return
            }
            state.apply(text)?.let { trySend(it) }
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size > MAX_PAGE_BYTES) close(IOException("Timing frame too large"))
            else onMessage(webSocket, bytes.utf8())
        }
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
                it.optLong("lapStart").takeIf { start -> start > 0 }, it.optLong("duration").takeIf { ms -> ms > 0 },
                it.optLong("passing").takeIf { ms -> ms > 0 }, !it.isNull("laps"),
                it.positive("previous"), it.number("pits"), it.positive("intervalLaps"),
                kartModel = it.value("kartModel"), lapBeforePrevious = it.positive("lapBeforePrevious"),
                currentLapTime = it.positive("currentLapTime"), sessionTime = it.positive("sessionTime"),
                pitTime = it.positive("pitTime"), stint = it.optJSONObject("stint")?.let { stint ->
                    stint.positive("number")?.let { number ->
                        LiveStint(number, stint.positive("laps"), stint.positive("average"), stint.positive("best"))
                    }
                }, ahead = it.positive("ahead"), behind = it.positive("behind"),
                publishedPrevious = it.positive("publishedPrevious"))
        }
        return Board(frame.getString("title"), rows, frame.optLong("lastPassing").takeIf { it > 0 },
            phase = phase, raceID = frame.value("raceID"), expiresAt = frame.optLong("expiresAt").takeIf { it > 0 },
            started = frame.optLong("started").takeIf { it > 0 }, fastest = frame.positive("fastest"),
            remaining = frame.number("remaining"), seconds = frame.number("seconds"), elapsed = frame.number("elapsed"),
            state = BoxPhase.entries.firstOrNull { it.name == frame.value("state") },
            actualStart = frame.optLong("actualStart").takeIf { it > 0 },
            localHeatKey = frame.value("localHeatKey"), streamId = stream,
            supportsLapProgress = frame.optBoolean("supportsLapProgress"),
            ranking = LiveOrder.entries.firstOrNull { it.name == frame.value("ranking") },
            configuration = frame.value("configuration"),
            pitlaneKarts = frame.optJSONArray("pitlaneKarts")?.let { karts ->
                List(karts.length()) { karts.optInt(it) }.filter { it > 0 }.distinct()
            }.orEmpty(),
            lastSession = frame.optLong("lastSession").takeIf { it > 0 },
            observedLap = frame.optBoolean("observedLap"),
            yellowLapAt = frame.optLong("yellowLapAt").takeIf { it > 0 })
    }

    @Synchronized fun drivePassing(frame: DriveFrame, board: Board?): DrivePassing? {
        check(track == Club.DRIVE.key && !direct && stream != 0L)
        val input = when (frame) {
            is DriveFrame.Grid -> JSONObject().put("frame", frame.text)
            is DriveFrame.Laps -> JSONObject().put("packet", frame.bytes.base64())
                .put("board", with(PilotLinks) { board?.snapshot(public = true) })
        }
        val bytes = NativeArchive.driveCaution(input.toString().encodeToByteArray(), stream) ?: return null
        val data = JSONObject(bytes.decodeToString())
        if (!data.has("passing")) return null
        return DrivePassing(data.getString("heat"), data.getLong("passing"),
            data.getBoolean("yellow"), data.getBoolean("matched"))
    }

    @Synchronized fun poll(response: String?): JSONObject {
        check(track == Club.PRIMO.key && !direct && stream != 0L)
        val input = JSONObject().put("response", response)
        val bytes = NativeArchive.apexPolling(input.toString().encodeToByteArray(), stream)
            ?: throw IOException("Invalid Apex polling response")
        return JSONObject(bytes.decodeToString())
    }

    @Synchronized override fun close() {
        if (stream == 0L) return
        NativeArchive.closeStream(stream)
        stream = 0L
    }
}

// An empty Activity Box frame is a valid waiting state. Don't replace it with an older heat.
internal fun LiveHub.liveBoards(club: Club, direct: Boolean = club.requests.directLive): Flow<Board> {
    if (club == Club.PRIMO) {
        return PublicTiming.boards(club).withFrameTimeout(club.requests.timeoutMillis).catch {
            currentCoroutineContext().ensureActive()
            emitAll(Primo.polling())
        }
    }
    if (!direct) return PublicTiming.boards(club)
    return flow { emitAll(liveEndpoint(club).boards()) }
        .withFrameTimeout(club.requests.timeoutMillis)
        .catch { failure ->
            currentCoroutineContext().ensureActive()
            if (!club.requests.publicFallback) throw failure
            invalidateLive(club)
            emit(Board("", emptyList(), null, disconnected = true))
            emitAll(PublicTiming.boards(club))
        }
}

// A socket may keep replying to pings after it stops sending timing frames.
// Only the outer subscription watches inactivity so fallback feeds have time to connect.
internal fun Flow<Board>.withFrameTimeout(firstMillis: Long, idleMillis: Long? = null): Flow<Board> = channelFlow {
    // A provider can repeat a frozen leaderboard indefinitely. During a race,
    // keep the original timestamp and let the existing idle timeout reconnect.
    // Waiting and paused boards can legitimately stay unchanged.
    val frames = if (idleMillis == null) this@withFrameTimeout else this@withFrameTimeout.distinctUntilChanged { old, next ->
        old.state == BoxPhase.RUNNING && old.rows.isNotEmpty() && !old.disconnected &&
            (next.heartbeat || old.copy(received = next.received) == next)
    }
    val upstream = frames.produceIn(this)
    try {
        var timeout: Long? = firstMillis
        while (true) {
            val result = if (timeout != null) {
                withTimeoutOrNull(timeout) { upstream.receiveCatching() } ?: throw IOException("Timing feed timed out")
            } else upstream.receiveCatching()
            result.exceptionOrNull()?.let { throw it }
            send(result.getOrNull() ?: break)
            timeout = idleMillis
        }
    } finally { upstream.cancel() }
}

// A new socket loses local clock estimates. Compare the published standings
// before accepting its initial snapshot as evidence that timing resumed. Keep
// the original timestamp even on short retries so their durations accumulate.
private fun Board.replays(previous: Board): Boolean {
    if (state != BoxPhase.RUNNING || previous.state != BoxPhase.RUNNING || !previous.samePublishedHeat(this) ||
        previous.streamId == streamId || rows.isEmpty() ||
        rows.size != previous.rows.size || remaining != previous.remaining || seconds != previous.seconds ||
        elapsed != previous.elapsed) return false
    // The local key may change without a new lap. An identical empty grid
    // alone is insufficient to identify a replay on an unnumbered heat.
    if (localHeatKey != previous.localHeatKey && rows.none { it.last != null || it.best != null }) return false
    return rows.indices.all { i ->
        val row = rows[i]
        val old = previous.rows[i]
        row.id == old.id && row.name == old.name && row.kart == old.kart && row.position == old.position && row.laps == old.laps &&
            row.hasLapCount == old.hasLapCount && row.last == old.last && row.best == old.best &&
            row.currentLapTime == old.currentLapTime && row.person == old.person
    }
}

internal fun Flow<Board>.guardReplays(): Flow<Board> = flow {
    var previous: Board? = null
    collect { board ->
        val last = previous
        val next = when {
            board.heartbeat && last != null && last.rows.isNotEmpty() -> last.copy()
            last != null && board.replays(last) -> board.copy(received = last.received)
            else -> board
        }
        if (!board.disconnected) previous = next
        emit(next)
    }
}

// Keep one recorder across socket retries. Stopping the last subscription or
// switching to a public board discards the active observation.
internal fun Flow<Board>.recordFinishes(save: (LiveFinish) -> Unit): Flow<Board> = flow {
    val recorder = FinishRecorder()
    collect { board ->
        recorder.observe(board)?.let(save)
        emit(board)
    }
}

// No Activity or account references. One upstream per club, including during
// the handoff from the visible screen to the service and back.
internal object LiveHub {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var api: ActivityBox
    private val revisions = Club.entries.associateWith { MutableStateFlow(0) }
    private val streams = mutableMapOf<Club, SharedFlow<Board>>()

    private var preferBox = true
    private val archives = mutableMapOf<Club, FinishStore>()

    fun history(context: android.content.Context, club: Club) =
        archives.getOrPut(club) { FinishStore(context.applicationContext.noBackupFilesDir, club) }

    fun init(context: android.content.Context, preferActivityBox: Boolean) {
        if (!::api.isInitialized) api = ActivityBox(context.applicationContext)
        chooseSource(preferActivityBox)
    }

    fun chooseSource(preferActivityBox: Boolean) {
        if (preferBox == preferActivityBox) return
        preferBox = preferActivityBox
        streams.keys.filter { it.requests.directLive }.forEach(::retry)
    }

    fun retry(club: Club) { revisions.getValue(club).value++ }

    suspend fun reconnect(club: Club) {
        val stream = boards(club)
        val previous = stream.replayCache.lastOrNull()
        retry(club)
        // The shared stream replays the last board before the new connection responds.
        withTimeoutOrNull(40_000L) { stream.first { it !== previous } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun boards(club: Club) = streams.getOrPut(club) {
        var lastSource: Boolean? = null
        val source = revisions.getValue(club).flatMapLatest {
            flow {
                // Invalidate the previous feed and driver identity before accepting a new source.
                val direct = club.requests.directLive(preferBox)
                if (lastSource != null && lastSource != direct) emit(Board("", emptyList(), null))
                lastSource = direct
                while (currentCoroutineContext().isActive) {
                    try {
                        val upstream = liveBoards(club, direct)
                        emitAll(upstream.withFrameTimeout(if (club == Club.PRIMO) 35_000 else 15_000, 95_000))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (error: Exception) {
                        if (EngineerLog.sink != null && RaceAssistant.active?.let { it.club == club && it.simulation == null } == true) {
                            engineerDecision("disconnect") { "Timing failure=${error.javaClass.simpleName} retry=5s" }
                        }
                        emit(Board("", emptyList(), null, disconnected = true))
                    }
                    delay(5000)
                }
            }
        }
        val guarded = source.guardReplays()
        val boards = if (!club.usesBox) guarded else guarded.recordFinishes { finish ->
            archives[club]?.let { store -> scope.launch { store.save(finish) } }
        }
        boards.shareIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1)
    }

    // Timing works with a guest session. Cache only the public socket settings.
    private val endpoints = mutableMapOf<Club, LiveEndpoint>()

    internal suspend fun liveEndpoint(club: Club): LiveEndpoint {
        endpoints[club]?.let { return it }
        val target = api.clubs.first { it.key == club.key }
        val endpoint = withContext(Dispatchers.IO) { api.liveEndpoint(api.start(target)) }
        endpoints[club] = endpoint
        return endpoint
    }

    internal fun invalidateLive(club: Club) { endpoints.remove(club) }
}
