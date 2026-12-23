package com.panandafog.karting

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal object PilotLinks {
    private val zone = ZoneId.of("Europe/Moscow")
    private val archiveClock = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
    private data class Candidate(val heat: Race, val distance: Long, val sameName: Boolean)

    // Match locally. Never send the account or a driver's alias to the archive.
    suspend fun forHeat(club: Club, race: PersonalRace, drivers: List<Driver>): List<Driver> {
        val start = race.start ?: return drivers
        if (!club.usesBox || drivers.none { it.best != null }) return drivers
        val windowEnd = start.atZone(zone).plusMinutes(90).toEpochSecond()
        return try {
            val candidates = Archive.races(club, windowEnd).races.mapNotNull { heat ->
                val at = runCatching { LocalDateTime.parse(heat.date + " " + heat.time, archiveClock) }.getOrNull()
                    ?: return@mapNotNull null
                val distance = abs(Duration.between(start, at).seconds)
                val sameName = heat.name.equals(race.name, ignoreCase = true)
                if (distance > 5400 || (distance > 1500 && !sameName)) return@mapNotNull null
                if (distance >= 60 && drivers.none { it.laps.size >= 4 }) return@mapNotNull null
                Candidate(heat, distance, sameName)
            }.distinctBy { it.heat.id }.sortedBy {
                if (it.distance < 60 || it.sameName) it.distance else it.distance + 5400
            }.take(3)
            if (candidates.isEmpty()) return drivers
            val rosters = candidates.map { Archive.results(club, it.heat.id) }
            val aligned = candidates.indices.filter { candidates[it].distance < 60 }
            withContext(Dispatchers.Default) { link(club, drivers, rosters, aligned) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { drivers }
    }

    private fun roster(drivers: List<Driver>) = JSONArray(drivers.map { driver ->
        val laps = JSONArray(driver.laps.map {
            JSONObject().put("number", it.number).put("milliseconds", it.milliseconds).put("counted", it.counted)
        })
        JSONObject().put("name", driver.name).put("nickname", driver.nickname).put("position", driver.position)
            .put("kart", driver.bestKart ?: driver.kart).put("best", driver.best)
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

    private fun Board.snapshot(public: Boolean) = JSONObject().put("id", raceID).put("rows", JSONArray(rows.map {
        val key = if (public) it.publicId?.toString().orEmpty() else it.id
        JSONObject().put("id", key).put("name", it.name).put("kart", it.kart).put("best", it.best)
            .put("last", it.last).put("laps", it.laps)
    }))

    fun liveId(club: Club, row: LiveRow, primary: Board, secondary: Board?): Long? {
        if (row.publicId != null) return row.publicId
        if (secondary?.raceID == null || primary.raceID == null || row !in primary.rows) return null
        val request = JSONObject().put("primary", primary.snapshot(false)).put("secondary", secondary.snapshot(true))
        val bytes = NativeArchive.liveLinks(request.toString().encodeToByteArray(), club.key) ?: return null
        return JSONObject(bytes.decodeToString()).optLong(row.id).takeIf { it > 0 }
    }
}
