package com.panandafog.karting

import android.util.AtomicFile
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** A partial observation, never a substitute for an official protocol. Times are epoch seconds. */
internal data class LiveFinish(
    val heat: String, val title: String, val start: Long?, val seen: Long, val end: Long,
    val drivers: List<Driver>, val changes: List<KartChange> = emptyList()
) {
    data class KartChange(val driver: String, val lap: Int, val from: String, val to: String)
    val date: String get() = Instant.ofEpochSecond(start ?: seen).atZone(moscow).format(format)
    fun summary() = PersonalRace(heat, title, date, null, null,
        start?.let { Instant.ofEpochSecond(it).atZone(moscow).toLocalDateTime() })

    fun matches(query: String): Boolean {
        val q = query.trim()
        return q.isEmpty() || title.contains(q, true) || date.contains(q) ||
            changes.any { it.from == q || it.to == q } || drivers.any {
            it.name.contains(q, true) || it.person == q || it.kart == q || it.best == q
        }
    }

    fun json() = JSONObject().put("heat", heat).put("title", title).put("start", start)
        .put("seen", seen).put("end", end)
        .put("changes", JSONArray(changes.map { JSONArray().put(it.driver).put(it.lap).put(it.from).put(it.to) }))
        .put("drivers", JSONArray(drivers.map { d ->
            JSONObject().put("position", d.position).put("name", d.name).put("kart", d.kart)
                .put("bestKart", d.bestKart).put("best", d.best).put("count", d.count)
                .put("person", d.person).put("gap", d.gap).put("average", d.average)
                .put("laps", JSONArray(d.laps.map { lap ->
                    JSONArray().put(lap.number).put(lap.milliseconds).put(lap.position).apply {
                        lap.live?.let { put(it.kart).put(it.gap).put(it.gapLaps).put(it.interval).put(it.intervalLaps) }
                    }
                }))
        }))

    companion object {
        private val moscow = ZoneId.of("Europe/Moscow")
        private val format = DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm")
        fun decode(o: JSONObject): LiveFinish {
            val drivers = o.getJSONArray("drivers").objects().map { d ->
                val data = d.getJSONArray("laps")
                val laps = List(data.length()) { i ->
                    val lap = data.getJSONArray(i)
                    val ms = lap.getInt(1)
                    fun number(index: Int) = if (lap.isNull(index)) null else lap.getInt(index)
                    val live = if (lap.length() < 8) null else LiveLapInfo(
                        if (lap.isNull(3)) null else lap.getString(3), number(4), number(5), number(6), number(7))
                    Lap(lap.getInt(0), lapTime(ms), if (lap.isNull(2)) null else lap.getString(2), null, true, ms, live = live)
                }
                Driver(d.getString("position"), d.getString("name"), d.value("kart"), d.value("best"),
                    d.optInt("count", -1).takeIf { it >= 0 }, d.value("gap"), d.value("average"), laps,
                    bestKart = d.value("bestKart"), person = d.value("person"))
            }
            val changes = o.optJSONArray("changes") ?: JSONArray()
            return LiveFinish(o.getString("heat"), o.getString("title"), o.optLong("start").takeIf { it > 0 },
                o.getLong("seen"), o.getLong("end"), drivers, List(changes.length()) { i ->
                    val change = changes.getJSONArray(i)
                    KartChange(change.getString(0), change.getInt(1), change.getString(2), change.getString(3))
                })
        }
    }
}

// One recorder per upstream subscription, before fan-out to the screen and foreground service.
internal class FinishRecorder {
    private var previous: Board? = null
    private var firstSeen = 0L
    private var start: Long? = null
    private val changes = mutableListOf<LiveFinish.KartChange>()
    private val laps = mutableMapOf<String, MutableList<Lap>>()
    private val bestKarts = mutableMapOf<String, String?>()
    private val people = mutableMapOf<String, String>()
    private val lastSeen = mutableMapOf<String, LiveRow>()
    private val conflicts = mutableSetOf<String>()

    private fun reset() {
        previous = null
        start = null
        changes.clear()
        laps.clear()
        bestKarts.clear()
        people.clear()
        lastSeen.clear()
        conflicts.clear()
    }

    fun observe(board: Board): LiveFinish? {
        val phase = board.phase?.let { board.state ?: it }
        val heat = board.raceID
        if (phase == null || board.disconnected || phase == BoxPhase.WAITING || heat.isNullOrBlank()) {
            reset()
            return null
        }
        if (phase != BoxPhase.RUNNING && phase != BoxPhase.PAUSED && phase != BoxPhase.FINISHED) return null
        if (board.rows.isEmpty()) return null
        val before = previous
        val byId = before?.rows.orEmpty().associateBy { it.id }
        val continuous = before != null && before.raceID == heat &&
            (start == null || board.actualStart == null || start == board.actualStart) &&
            board.received - before.received in 0..90_000 && board.rows.any { row ->
                val old = byId[row.id]
                row.id.toLongOrNull() != null && old != null && row.laps >= old.laps
            }
        if (!continuous) {
            reset()
            if (phase == BoxPhase.FINISHED) return null
            firstSeen = board.received / 1000
        }
        if (start == null) start = board.actualStart
        for (row in board.rows) {
            val id = row.id
            if (id.toLongOrNull() == null) continue
            val old = byId[id]?.takeIf { continuous }
            row.person?.let { person ->
                if (people.getOrPut(id) { person } != person) conflicts.add(id)
            }
            // A slot can disappear for a few frames and return with another driver.
            val known = lastSeen.put(id, row)
            if (known != null && (known.laps > row.laps ||
                    (known.name != "–" && row.name != "–" && known.name != row.name))) conflicts.add(id)
            if (id in conflicts) {
                laps.remove(id)
                bestKarts.remove(id)
                continue
            }
            val kart = row.kart?.takeIf { old == null || it == old.kart }
            if (old == null || old.best != row.best) bestKarts[id] = kart
            if (old != null && old.laps > 0 && row.hasLapCount && old.kart != null && row.kart != null &&
                old.kart != row.kart && changes.size < 500) {
                changes.add(LiveFinish.KartChange(row.name, row.laps, old.kart, row.kart))
            }
            if (old == null || !old.hasLapCount || !row.hasLapCount || row.laps != old.laps + 1) continue
            val ms = row.last?.takeIf { it > 0 } ?: continue
            val recorded = laps.getOrPut(id) { mutableListOf() }
            if (recorded.size < 500 && row.laps > (recorded.lastOrNull()?.number ?: 0)) {
                val info = LiveLapInfo(kart, row.gap, row.gapLaps, row.interval, row.intervalLaps)
                recorded.add(Lap(row.laps, lapTime(ms), row.position?.toString(), null, true, ms, live = info))
            }
        }
        previous = board
        if (phase != BoxPhase.FINISHED) return null
        val results = board.rows.map { row ->
            Driver(row.position?.toString() ?: "–", row.name, row.kart, row.best?.let(::lapTime),
                row.laps.takeIf { row.hasLapCount }, row.gap?.let(::lapTime), row.average?.let(::lapTime),
                laps[row.id].orEmpty().toList(), bestKart = bestKarts[row.id],
                person = (row.person ?: people[row.id]).takeUnless { row.id in conflicts })
        }
        val finish = LiveFinish(heat, board.title, start, firstSeen, board.received / 1000, results, changes.toList())
        reset()
        return finish
    }
}

internal class FinishStore(directory: File, club: Club) {
    private val file = AtomicFile(directory.resolve("live-${club.key}.json"))
    private val mutex = Mutex()
    private val saved = MutableStateFlow<List<LiveFinish>>(emptyList())
    val races = saved.asStateFlow()
    private var loaded = false

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (loaded) return@withLock
            saved.value = runCatching {
                if (file.baseFile.length() !in 1..BYTE_LIMIT.toLong()) emptyList()
                else decodeHistory(JSONArray(file.readFully().decodeToString()))
            }.getOrDefault(emptyList())
            loaded = true
        }
    }

    suspend fun save(finish: LiveFinish) {
        load()
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val list = bounded(finish, saved.value)
                saved.value = list
                // Keep the new finish in memory if the device has run out of space.
                runCatching {
                    val bytes = JSONArray(list.map { it.json() }).toString().encodeToByteArray()
                    val out = file.startWrite()
                    try {
                        out.write(bytes)
                        file.finishWrite(out)
                    } catch (e: Exception) {
                        file.failWrite(out)
                        throw e
                    }
                }
                Unit
            }
        }
    }

    companion object {
        const val LIMIT = 40
        const val BYTE_LIMIT = 1536 * 1024
        fun decodeHistory(entries: JSONArray) = (0 until minOf(entries.length(), LIMIT)).mapNotNull { i ->
            runCatching { LiveFinish.decode(entries.getJSONObject(i)).also { it.date } }.getOrNull()
        }

        fun bounded(new: LiveFinish, older: List<LiveFinish>): List<LiveFinish> {
            var bytes = 2
            val candidates = older.filter { it.heat == new.heat }
            val exact = candidates.firstOrNull { new.start != null && it.start == new.start }
            val duplicate = exact ?: candidates.singleOrNull {
                (it.start == null || new.start == null) && kotlin.math.abs(it.end - new.end) < 90
            }
            val richest = listOfNotNull(new, duplicate).maxWith(compareBy<LiveFinish>(
                { heat -> heat.drivers.sumOf { it.laps.size } }, { it.drivers.size },
                { heat -> heat.drivers.count { it.person != null } }, { it.start != null }))
            return (listOf(richest) + older.filterNot { it === duplicate }).take(LIMIT).takeWhile {
                bytes += it.json().toString().encodeToByteArray().size + 1
                bytes <= BYTE_LIMIT
            }.ifEmpty { older }
        }
    }
}
