package com.panandafog.karting

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

internal object PilotLinks {
    private val zone = ZoneId.of("Europe/Moscow")

    // On a recorded kart change the finish kart need not be the one that set the fastest lap.
    private val Driver.matchingKart: String? get() = bestKart ?: kart?.takeUnless { laps.any { it.live != null } }

    data class LinkedHeat(val drivers: List<Driver>, val archive: Race? = null, val roster: List<Driver> = emptyList())

    // Use the same estimate as HeatResultsView on iOS. Crossing timestamps can be missing.
    fun raceEnd(start: Long, drivers: List<Driver>): Long {
        val duration = drivers.maxOfOrNull { driver ->
            driver.laps.sumOf { if (it.counted) it.milliseconds.coerceAtLeast(0).toLong() else 0L }
        } ?: 0L
        val latest = drivers.asSequence().flatMap { it.laps.asSequence() }.mapNotNull { it.details.recorded }
            .filter { it in start..start + 1800 }.maxOrNull() ?: start
        return maxOf(latest, start + ((duration + 999) / 1000).coerceIn(60, 1800))
    }

    fun enrich(club: Club, drivers: List<Driver>, started: Long, records: List<String>): List<Driver> {
        if (!club.usesBox || started <= 0 || records.isEmpty()) return drivers
        val standings = JSONArray(drivers.map { driver ->
            JSONObject().put("name", driver.name).put("nickname", driver.nickname).put("kart", driver.matchingKart)
                .put("position", driver.position.removePrefix("P").toIntOrNull()).put("best", displayedLap(driver.best))
        })
        val input = JSONObject().put("operation", "portraits").put("standings", standings)
            .put("start", started).put("end", raceEnd(started, drivers)).put("raceRecords", JSONArray(records))
        val ids = JSONArray(club.directory(input))
        val candidates = drivers.mapIndexed { i, driver ->
            driver.person ?: if (ids.isNull(i)) null else ids.getString(i)
        }
        val occurrences = candidates.filterNotNull().groupingBy { it }.eachCount()
        return drivers.mapIndexed { i, driver ->
            val person = candidates[i]
            if (driver.person == null && person != null && occurrences[person] == 1) driver.copy(person = person)
            else driver
        }
    }

    // Match locally. Never send the account or a driver's alias to the archive.
    suspend fun forHeat(club: Club, race: PersonalRace, drivers: List<Driver>): LinkedHeat {
        val fallback = LinkedHeat(drivers)
        val start = race.start ?: return fallback
        if (!club.usesBox || drivers.none { it.best != null }) return fallback
        val input = JSONObject().put("operation", "candidates").put("start", start.atZone(zone).toEpochSecond())
            .put("title", race.name).put("wide", drivers.any { it.laps.count(::timedLap) >= 4 })
        return try {
            val cursor = JSONObject(club.directory(input)).getLong("cursor")
            val page = Archive.races(club, cursor)
            input.put("heats", JSONArray(page.races.map { heat ->
                JSONObject().put("id", heat.id).put("name", heat.name).put("date", heat.date).put("time", heat.time)
            }))
            val candidates = JSONObject(club.directory(input)).getJSONArray("matches").objects()
            if (candidates.isEmpty()) return fallback
            val rosters = candidates.map { Archive.results(club, it.getLong("id")) }
            val aligned = candidates.indices.filter { candidates[it].getBoolean("aligned") }
            val linked = withContext(Dispatchers.Default) { link(club, drivers, rosters, aligned) }
            // Index only an actual public protocol, never a guess based on a shared alias.
            val ids = linked.mapNotNull { it.publicId }.toSet()
            val index = rosters.indices.singleOrNull { i ->
                ids.isNotEmpty() && rosters[i].mapNotNull { it.publicId }.containsAll(ids)
            } ?: return LinkedHeat(linked)
            val heat = page.races.singleOrNull { it.id == candidates[index].getLong("id") }
            LinkedHeat(linked, heat, rosters[index])
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { fallback }
    }

    private fun timedLap(lap: Lap) = lap.number > 0 && lap.milliseconds > 0

    private fun roster(drivers: List<Driver>) = JSONArray(drivers.map { driver ->
        val laps = JSONArray(driver.laps.filter(::timedLap).map {
            JSONObject().put("number", it.number).put("milliseconds", it.milliseconds).put("counted", it.counted)
        })
        JSONObject().put("name", driver.name).put("nickname", driver.nickname).put("position", driver.position)
            .put("kart", driver.matchingKart).put("best", driver.best)
            .put("publicID", driver.publicId).put("laps", laps)
    })

    fun link(club: Club, drivers: List<Driver>, rosters: List<List<Driver>>, aligned: List<Int>): List<Driver> {
        val request = JSONObject().put("drivers", roster(drivers)).put("rosters", JSONArray(rosters.map(::roster)))
            .put("aligned", JSONArray(aligned))
        val bytes = NativeArchive.protocolLinks(request.toString().encodeToByteArray(), club.key) ?: return drivers
        val ids = JSONArray(bytes.decodeToString())
        return drivers.mapIndexed { index, driver ->
            ids.optLong(index).takeIf { it > 0 }?.let { driver.copy(publicId = it) } ?: driver
        }
    }

    internal fun Board.snapshot(public: Boolean) = JSONObject().put("id", raceID.orEmpty()).put("rows", JSONArray(rows.map {
        val key = if (public) it.publicId?.toString().orEmpty() else it.id
        JSONObject().put("id", key).put("name", it.name).put("kart", it.kart).put("best", it.best)
            .put("last", it.last).put("laps", it.laps).put("person", it.person)
    }))

    fun primo(board: Board, pilot: PrimoPilot, lookup: PrimoLiveTarget? = null, published: String? = null): LiveRow? {
        val evidence = JSONObject().put("member", pilot.member).put("nickname", pilot.nickname)
            .put("race", lookup?.initial?.raceID).put("driver", lookup?.selected?.id).put("published", published)
        val input = JSONObject().put("primary", board.snapshot(false)).put("direct", false).put("primo", evidence)
        val bytes = NativeArchive.personal(input.toString().encodeToByteArray(), Club.PRIMO.key) ?: return null
        val id = JSONObject(bytes.decodeToString()).value(if (lookup == null) "candidate" else "id") ?: return null
        return board.rows.singleOrNull { it.id == id }
    }

    fun personal(club: Club, primary: Board, person: String?, archive: Long?,
                 secondary: Board? = null, records: List<String> = emptyList()): LiveRow? {
        if (primary.rows.isEmpty() || (person == null && archive == null)) return null
        val direct = primary.phase != null
        val request = JSONObject().put("primary", primary.snapshot(!direct)).put("direct", direct)
            .put("person", person).put("archive", archive).put("started", primary.started)
            .put("records", JSONArray(records))
        if (direct && primary.raceID != null && secondary?.raceID != null && secondary.phase == null) {
            request.put("secondary", secondary.snapshot(true))
        }
        val bytes = NativeArchive.personal(request.toString().encodeToByteArray(), club.key) ?: return null
        val id = JSONObject(bytes.decodeToString()).value("id") ?: return null
        return primary.rows.singleOrNull { if (direct) it.id == id else it.publicId?.toString() == id }
    }

    fun liveId(club: Club, row: LiveRow, primary: Board, secondary: Board?): Long? {
        if (row.publicId != null) return row.publicId
        if (secondary?.raceID == null || primary.raceID == null || row !in primary.rows) return null
        val request = JSONObject().put("primary", primary.snapshot(false)).put("secondary", secondary.snapshot(true))
        val bytes = NativeArchive.liveLinks(request.toString().encodeToByteArray(), club.key) ?: return null
        return JSONObject(bytes.decodeToString()).optLong(row.id).takeIf { it > 0 }
    }
}
