package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject

/** All member IDs here come from the signed-in cabinet, never from Kart-Center IDs. */
internal object PrimoRecognition {
    fun candidates(races: List<Race>, nickname: String, progress: List<PrimoTrend>): Map<Long, String> {
        val points = JSONArray()
        progress.forEach { series -> series.row.getJSONArray("points").objects().forEach { points.put(it) } }
        val result = personal("shortlist", JSONObject().put("heats", JSONArray(races.mapNotNull { it.primo }))
            .put("nickname", nickname).put("points", points))
        return races.mapNotNull { race -> result.value(race.id.toString())?.let { race.id to it } }.toMap()
    }

    fun members(race: Race, owner: String, standings: List<PrimoStanding>): Map<String, String> {
        val heat = race.primo ?: return emptyMap()
        val result = personal("members", JSONObject().put("heats", JSONArray().put(heat))
            .put("standings", JSONArray(standings.map { it.row })).put("memberID", owner))
        return result.keys().asSequence().associateWith { result.getString(it) }
    }

    // A replay can be revised after the list was loaded. Recheck the actual row.
    fun member(race: Race, members: Map<String, String>, driver: Driver): String? {
        if (driver.anonymous) return null
        val id = members[driver.position] ?: return null
        val row = race.primo?.getJSONArray("rows")?.objects()?.singleOrNull { it.value("position") == driver.position }
        return id.takeIf { row?.value("name") == driver.name && row.value("bestLap") == driver.best &&
            row.value("kart") == driver.kart }
    }

    // A published classification may only include a subset of the member IDs.
    fun searchable(drivers: List<Driver>, known: Map<String, String>): Set<String> =
        drivers.filter { driver ->
            !driver.anonymous && driver.position !in known && driver.best != null && driver.position.toIntOrNull() != null &&
                driver.name.isNotBlank() && drivers.count { it.position == driver.position } == 1 &&
                drivers.count { it.name.trim().equals(driver.name.trim(), true) } == 1
        }.map { it.position }.toSet()

    fun search(config: JSONObject, name: String): JSONObject = JSONObject().apply {
        for (key in listOf("track", "kart", "gender", "period")) put(key, config.getJSONObject(key).getString("selected"))
        put("search", name)
    }

    fun published(page: JSONObject, name: String): String? =
        personal("lookup", JSONObject().put("nickname", name).put("page", page)).value("member")

    fun confirms(driver: Driver, profile: JSONObject): Boolean {
        if (driver.anonymous) return false
        val row = JSONObject().put("name", driver.name).put("position", driver.position)
            .put("kart", driver.kart).put("bestLap", driver.best)
        val times = JSONArray()
        var last: Int? = null
        for (lap in driver.laps) {
            if (last != null && lap.number != last + 1) times.put(0)
            times.put(if (lap.counted) lap.milliseconds else 0)
            last = lap.number
        }
        return personal("confirm", JSONObject().put("row", row).put("profile", profile)
            .put("times", times)).getBoolean("confirmed")
    }
}
