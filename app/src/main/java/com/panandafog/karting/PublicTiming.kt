package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException

data class Record(val name: String, val time: String, val kart: Boolean, val id: Long)
data class LiveRow(val id: String, val name: String = "–", val kart: String? = null, val position: Int? = null,
                   val laps: Int = 0, val best: Int? = null, val last: Int? = null, val gap: String? = null,
                   val publicId: Long? = null)
data class Board(val title: String, val rows: List<LiveRow>, val lastPassing: Long?, val disconnected: Boolean = false,
                 val phase: BoxPhase? = null, val raceID: String? = null)

object PublicTiming {
    private const val site = "https://timing.batyrshin.name"
    private val client = OkHttpClient.Builder().followRedirects(false).build()

    private fun load(url: String): ByteArray =
        client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException()
            it.body?.bytes() ?: throw IOException()
        }

    suspend fun profile(club: Club, id: Long): PilotProfile = withContext(Dispatchers.IO) {
        require(id > 0)
        val html = load("$site/tracks/${club.key}/drivers/$id")
        val bytes = NativeArchive.profile(html, id, club.key) ?: throw IOException("Invalid profile")
        PilotProfile.decode(JSONObject(bytes.decodeToString()))
    }

    suspend fun ranking(club: Club, karts: Boolean, days: Int): List<Record> = withContext(Dispatchers.IO) {
        require(days in setOf(1, 7, 14))
        val kind = if (karts) "karts" else "drivers"
        val html = load("$site/tracks/${club.key}/$kind?m=times&p=${days}d")
        val bytes = NativeArchive.ranking(html, club.key, karts) ?: throw IOException("Invalid rankings")
        JSONArray(bytes.decodeToString()).objects().map {
            Record(it.getString("name"), lapTime(it.getInt("milliseconds")), karts, it.getLong("id"))
        }
    }

    fun boards(club: Club): Flow<Board> {
        val request = Request.Builder().url("$site/ws").header("Origin", site).build()
        return timingSocket(request, "listen track:${club.key}", club.key, direct = false)
    }
}
