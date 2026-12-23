package com.panandafog.karting

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Race(val id: Long, val name: String, val date: String, val time: String, val count: Int?)
data class Driver(
    val position: String, val name: String, val kart: String?, val best: String?,
    val count: Int?, val gap: String?, val average: String?, val laps: List<Lap>, val publicId: Long? = null,
    val bestKart: String? = null, val nickname: String? = null, val personal: Boolean = false
)
data class Lap(val number: Int, val time: String, val position: String?, val average: String?, val pace: Boolean, val milliseconds: Int, val counted: Boolean = true)

private fun JSONArray.rows() = List(length()) { getJSONObject(it) }
private fun JSONObject.text(key: String) = optString(key).takeIf { it.isNotBlank() }
private fun JSONObject.count() = optInt("count", -1).takeIf { it >= 0 }

enum class Club(val key: String, val title: Int) {
    PREMIUM("premium", R.string.premium),
    NARVSKAYA("narvskaya", R.string.narvskaya),
    PULKOVO("pulkovo", R.string.pulkovo),
    REVO("revo", R.string.revo),
    DRIVE("drive", R.string.drive);

    val usesBox get() = this != DRIVE
}

data class Page(val races: List<Race>, val next: Long?)

object Archive {
    private const val drive = "https://rodeodrive.kartchrono.com/archive/"
    private const val timing = "https://timing.batyrshin.name/tracks/"

    suspend fun races(club: Club, before: Long? = null): Page = withContext(Dispatchers.IO) {
        val page = JSONObject(load(club, 0, before))
        val rows = page.getJSONArray("races").rows().map {
            Race(it.getLong("id"), it.getString("name"), it.getString("date"), it.getString("time"), it.count())
        }
        Page(rows, page.optLong("next", 0).takeIf { it > 0 && (before == null || it < before) })
    }

    suspend fun results(club: Club, id: Long, kartChrono: Boolean = club == Club.DRIVE): List<Driver> = withContext(Dispatchers.IO) {
        val json = try {
            load(club, id, kartChrono = kartChrono)
        } catch (e: IOException) {
            if (kartChrono) throw e
            ensureActive()
            load(club, id, accept = "application/json", kartChrono = false)
        }
        decodeDrivers(json)
    }

    internal fun decodeDrivers(json: String): List<Driver> =
        JSONArray(json).rows().map { row ->
            val laps = row.getJSONArray("laps").rows().map {
                Lap(it.getInt("number"), it.getString("time"), it.text("position"), it.text("average"), it.getBoolean("pace"), it.getInt("milliseconds"), it.optBoolean("counted", true))
            }
            Driver(row.optString("position", "–"), row.getString("name"), row.text("kart"),
                row.text("best"), row.count(), row.text("gap"), row.text("average"), laps, row.optLong("publicID").takeIf { it > 0 },
                row.text("bestKart"), row.text("nickname"), row.optBoolean("personal"))
        }

    private fun load(club: Club, id: Long, cursor: Long? = null, accept: String = "text/html",
                     kartChrono: Boolean = club == Club.DRIVE): String {
        val url = if (kartChrono) {
            URL(if (id == 0L) drive else "$drive?runId=$id")
        } else {
            val suffix = when {
                id > 0 -> "/$id"
                cursor != null -> "?start_time=$cursor"
                else -> ""
            }
            URL("$timing${club.key}/heats$suffix")
        }
        val connection = url.openConnection() as HttpURLConnection
        val html = try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", accept)
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            connection.inputStream.use { it.readBytes() }
        } finally { connection.disconnect() }
        val json = NativeArchive.parse(html, id, club.key, cursor ?: 0, kartChrono) ?: throw IOException("Invalid archive")
        return json.decodeToString()
    }
}
