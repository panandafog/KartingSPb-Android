package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.io.IOException

internal fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONObject.value(key: String) = if (isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it != "-" }
internal fun JSONObject.positive(key: String) = optInt(key, 0).takeIf { it > 0 }

internal fun lapTime(ms: Int): String = if (ms >= 60000)
    String.format(Locale.ROOT, "%d:%02d.%03d", ms / 60000, ms / 1000 % 60, ms % 1000)
else String.format(Locale.ROOT, "%d.%03d", ms / 1000, ms % 1000)

data class PersonalRace(val id: String, val name: String?, val date: String, val best: String?, val position: Int?,
                        val start: LocalDateTime? = null, val winner: String? = null, val winnerPersonId: String? = null)

internal object PersonalResults {
    private val zone = ZoneId.of("Europe/Moscow")
    private val format = DateTimeFormatter.ofPattern("dd.MM.yyyy  HH:mm")

    fun history(track: String, raw: String): List<PersonalRace> {
        val bytes = NativeArchive.history(raw.encodeToByteArray(), track) ?: throw IOException("Invalid history")
        return JSONArray(bytes.decodeToString()).objects().map { row ->
            val start = if (row.isNull("start")) null else
                LocalDateTime.ofInstant(Instant.ofEpochMilli((row.getDouble("start") * 1000).toLong()), zone)
            PersonalRace(row.getString("id"), row.value("name"), start?.format(format).orEmpty(), row.value("best"),
                row.positive("position"), start, row.value("winner"), row.value("winnerPersonId"))
        }
    }

    fun drivers(track: String, race: PersonalRace, session: String?, history: String?, laps: String?): List<Driver> {
        val summary = JSONObject().put("id", race.id).put("name", race.name).put("bestTime", race.best)
            .put("finishPosition", race.position).put("winner", race.winner).put("winnerPersonId", race.winnerPersonId)
        val input = JSONObject().put("race", summary).put("session", session).put("history", history).put("laps", laps)
        val bytes = NativeArchive.results(input.toString().encodeToByteArray(), track) ?: throw IOException("Invalid results")
        return Archive.decodeDrivers(bytes.decodeToString())
    }
}
