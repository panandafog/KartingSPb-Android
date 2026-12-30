package com.panandafog.karting

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class Race(val id: Long, val name: String, val date: String, val time: String, val count: Int?, val configuration: String? = null,
                val primo: JSONObject? = null)
data class Driver(
    val position: String, val name: String, val kart: String?, val best: String?,
    val count: Int?, val gap: String?, val average: String?, val laps: List<Lap>, val publicId: Long? = null,
    val bestKart: String? = null, val nickname: String? = null, val personal: Boolean = false, val person: String? = null,
    val pace: DriverPace? = null, val details: DriverDetails = DriverDetails(), val anonymous: Boolean = false
)
data class Lap(val number: Int, val time: String, val position: String?, val average: String?, val pace: Boolean, val milliseconds: Int, val counted: Boolean = true,
               val sectors: List<Int?> = emptyList(), val live: LiveLapInfo? = null, val details: LapDetails = LapDetails())

data class LiveLapInfo(val kart: String?, val gap: Int?, val gapLaps: Int?, val interval: Int?, val intervalLaps: Int?)

private fun JSONArray.rows() = List(length()) { getJSONObject(it) }
private fun JSONObject.text(key: String) = optString(key).takeIf { it.isNotBlank() }
private fun JSONObject.count() = optInt("count", -1).takeIf { it >= 0 }

enum class Club(val key: String, val title: Int) {
    PREMIUM("premium", R.string.premium),
    NARVSKAYA("narvskaya", R.string.narvskaya),
    PULKOVO("pulkovo", R.string.pulkovo),
    REVO("revo", R.string.revo),
    DRIVE("drive", R.string.drive),
    PRIMO("primo", R.string.primo);

    internal val requests by lazy { ProviderRequests(key) }
    val usesBox get() = requests.usesBox
}

data class Page(val races: List<Race>, val next: Long?)

object Archive {
    suspend fun races(club: Club, before: Long? = null, publicCatalog: Boolean = false): Page = withContext(Dispatchers.IO) {
        val page = JSONObject(load(club, club.requests.archive(0, before, publicCatalog), 0, before))
        val rows = page.getJSONArray("races").rows().map {
            Race(it.getLong("id"), it.getString("name"), it.getString("date"), it.getString("time"), it.count(), it.text("configuration"), it.optJSONObject("primo"))
        }
        Page(rows, page.optLong("next", 0).takeIf { it > 0 })
    }

    suspend fun results(club: Club, id: Long, publicCatalog: Boolean = false): List<Driver> = withContext(Dispatchers.IO) {
        require(id > 0)
        val route = club.requests.archive(id, publicCatalog = publicCatalog)
        if (club == Club.PRIMO) return@withContext Primo.results(route.url, id)
        val json = try {
            load(club, route, id)
        } catch (e: IOException) {
            ensureActive()
            if (route.kartChrono || !club.requests.failure((e as? ProviderReadFailure)?.status,
                    malformed = e is InvalidArchive).alternate) throw e
            load(club, route, id, accept = "application/json")
        }
        decodeDrivers(json)
    }

    internal fun decodeDrivers(json: String): List<Driver> {
        // Standalone Primo driver requests return only the rows. Full protocols include a shared report.
        val envelope = if (json.trimStart().startsWith("{")) JSONObject(json) else null
        val report = envelope?.let { RaceReport.decode(it) }
        return (envelope?.getJSONArray("rows") ?: JSONArray(json)).rows().map { row ->
            val laps = row.getJSONArray("laps").rows().map {
                Lap(it.getInt("number"), it.getString("time"), it.text("position"), it.text("average"), it.getBoolean("pace"), it.getInt("milliseconds"), it.optBoolean("counted", true),
                    it.optJSONArray("sectors")?.let { values ->
                        List(values.length()) { i -> values.optInt(i).takeIf { ms -> ms > 0 } }
                    }.orEmpty(), details = LapDetails.decode(it))
            }
            val name = row.getString("name")
            val kart = row.text("kart")
            Driver(row.optString("position", "–"), name.ifBlank { kart?.let { "#$it" } ?: "–" }, kart,
                row.text("best"), row.count(), row.text("gap"), row.text("average"), laps, row.optLong("publicID").takeIf { it > 0 },
                row.text("bestKart"), row.text("nickname"), row.optBoolean("personal"), row.value("person"),
                DriverPace.from(row), DriverDetails.decode(row, report), anonymous = name.isBlank())
        }
    }

    private class InvalidArchive : IOException("Invalid archive")

    private suspend fun load(club: Club, route: ArchiveRoute, id: Long, cursor: Long? = null,
                             accept: String = "text/html"): String {
        val html = PublicReads.load(club, route.url, accept)
        val json = NativeArchive.parse(html, id, club.key, cursor ?: 0, route.kartChrono) ?: throw InvalidArchive()
        return json.decodeToString()
    }
}
