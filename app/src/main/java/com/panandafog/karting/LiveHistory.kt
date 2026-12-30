package com.panandafog.karting

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/** A partial observation, never a substitute for an official protocol. Times are epoch seconds. */
internal data class LiveFinish(
    val heat: String, val title: String, val start: Long?, val seen: Long, val end: Long,
    val drivers: List<Driver>, val changes: List<KartChange> = emptyList()
) {
    data class KartChange(val driver: String, val lap: Int, val from: String, val to: String)
    // Saving a finish must not re-encode every older lap in the working set.
    val encodedSize by lazy { json().toString().encodeToByteArray().size }
    val date: String get() = Instant.ofEpochSecond(start ?: seen).atZone(moscow).format(format)
    fun summary() = PersonalRace(heat, title, date, null, null,
        start?.let { Instant.ofEpochSecond(it).atZone(moscow).toLocalDateTime() })

    fun matches(query: String): Boolean {
        val q = query.trim()
        return q.isEmpty() || title.matchesProtocolText(q) || heat == q || date.contains(q) ||
            changes.any { it.from == q || it.to == q } || drivers.any {
            it.name.matchesProtocolText(q) || it.person == q || it.kart == q || it.best == q
        }
    }

    fun matchingDrivers(query: String): List<String> = if (query.isBlank()) emptyList() else drivers.filter {
        it.name.matchesProtocolText(query) || it.person == query || it.kart == query || it.best == query
    }.map { it.name }.distinct()

    fun json() = JSONObject().put("heat", heat).put("title", title).put("start", start)
        .put("seen", seen).put("end", end)
        .put("changes", JSONArray(changes.map { JSONArray().put(it.driver).put(it.lap).put(it.from).put(it.to) }))
        .put("drivers", JSONArray(drivers.map { d ->
            JSONObject().put("position", d.position).put("name", d.name).put("kart", d.kart)
                .put("bestKart", d.bestKart).put("best", d.best).put("count", d.count)
                .put("person", d.person).put("gap", d.gap).put("average", d.average)
                .put("laps", JSONArray(d.laps.map { lap ->
                    JSONArray().put(lap.number).put(lap.milliseconds).put(lap.position).apply {
                        lap.live?.let {
                            put(it.kart).put(it.gap).put(it.gapLaps).put(it.interval).put(it.intervalLaps)
                            if (!lap.counted) put(false)
                        }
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
                    Lap(lap.getInt(0), lapTime(ms), if (lap.isNull(2)) null else lap.getString(2), null, true, ms,
                        counted = lap.optBoolean(8, true), live = live)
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
    // Keep confirmed fields together across incomplete packets. Only adjacent
    // rows can confirm a new lap or a kart change.
    private class Slot {
        private var name: String? = null
        private var count: Int? = null
        private var best: Int? = null
        var person: String? = null
            private set
        var bestKart: String? = null
            private set
        var conflicted = false
            private set
        val laps = mutableListOf<Lap>()

        fun observe(row: LiveRow, previous: LiveRow?) {
            if (conflicted) return
            val label = row.name.takeUnless { it.isBlank() || it == "–" }
            if ((name != null && label != null && name != label) ||
                (person != null && row.person != null && person != row.person) ||
                (row.hasLapCount && count?.let { row.laps < it } == true)) {
                conflicted = true
                person = null
                bestKart = null
                laps.clear()
                return
            }
            name = label ?: name
            person = row.person ?: person
            if (row.hasLapCount) count = row.laps
            if (row.best != null && row.best != best) {
                bestKart = row.kart?.takeIf { previous?.kart == it || (best == null && previous == null) }
                best = row.best
            }
        }
    }

    private var previous: Board? = null
    private var firstSeen = 0L
    private var start: Long? = null
    private val changes = mutableListOf<Pair<String, LiveFinish.KartChange>>()
    private val slots = mutableMapOf<String, Slot>()

    private fun reset() {
        previous = null
        start = null
        changes.clear()
        slots.clear()
    }

    fun observe(board: Board): LiveFinish? {
        // A transport error alone says nothing about a change of heat. The
        // next real frame must still pass the source, age and identity checks.
        if (board.disconnected) return null
        val before = previous
        if (before != null && board.received < before.received) return null
        val phase = board.phase?.let { board.state ?: it }
        val heat = board.heatKey
        if (phase == null || phase == BoxPhase.WAITING || heat.isNullOrBlank()) {
            reset()
            return null
        }
        if (phase != BoxPhase.RUNNING && phase != BoxPhase.PAUSED && phase != BoxPhase.FINISHED) return null
        if (board.rows.isEmpty()) return null
        val byId = before?.rows.orEmpty().associateBy { it.id }
        val continuous = before != null && before.sameHeat(board) &&
            (start == null || board.actualStart == null || start == board.actualStart) &&
            board.received - before.received in 0..90_000 && board.rows.any { row ->
                val old = byId[row.id]
                (row.id.toLongOrNull() ?: 0) > 0 && old != null &&
                    (!row.hasLapCount || !old.hasLapCount || row.laps >= old.laps)
            }
        if (!continuous) {
            reset()
            if (phase == BoxPhase.FINISHED) return null
            firstSeen = board.received / 1000
        }
        if (start == null) start = board.actualStart
        for (row in board.rows) {
            val id = row.id
            if ((id.toLongOrNull() ?: 0) <= 0) continue
            val old = byId[id]?.takeIf { continuous }
            val slot = slots.getOrPut(id) { Slot() }
            slot.observe(row, old)
            if (slot.conflicted) continue
            if (old != null && old.hasLapCount && old.laps > 0 && row.hasLapCount && old.kart != null && row.kart != null &&
                old.kart != row.kart && changes.size < 500) {
                changes.add(id to LiveFinish.KartChange(row.name, row.laps, old.kart, row.kart))
            }
            if (old == null || !old.hasLapCount || !row.hasLapCount || row.laps != old.laps + 1) continue
            val ms = row.last?.takeIf { it > 0 } ?: continue
            val recorded = slot.laps
            if (recorded.size < 500 && row.laps > (recorded.lastOrNull()?.number ?: 0)) {
                val kart = row.kart?.takeIf { it == old.kart }
                val info = LiveLapInfo(kart, row.gap, row.gapLaps, row.interval, row.intervalLaps)
                recorded.add(Lap(row.laps, lapTime(ms), row.position?.toString(), null, true, ms, live = info))
            }
        }
        previous = board
        if (phase != BoxPhase.FINISHED) return null
        val results = board.rows.map { row ->
            val slot = slots[row.id]
            Driver(row.position?.toString() ?: "–", row.name, row.kart, row.best?.let(::lapTime),
                row.laps.takeIf { row.hasLapCount }, row.gap?.let(::lapTime), row.average?.let(::lapTime),
                slot?.laps.orEmpty().toList(), bestKart = slot?.bestKart,
                person = if (slot == null) row.person else slot.person)
        }
        val finish = LiveFinish(heat, board.title, start, firstSeen, board.received / 1000, results,
            changes.mapNotNull { (id, change) -> change.takeIf { slots[id]?.conflicted == false } })
        reset()
        return finish
    }
}
