package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException

data class Record(val name: String, val time: String, val kart: Boolean, val id: Long)
data class LiveRow(val id: String, val name: String = "–", val kart: String? = null, val position: Int? = null,
                   val laps: Int = 0, val best: Int? = null, val last: Int? = null, val gap: Int? = null,
                   val publicId: Long? = null, val person: String? = null,
                   val gapLaps: Int? = null, val interval: Int? = null, val average: Int? = null,
                   val delta: Int? = null, val lapStart: Long? = null, val duration: Long? = null,
                   val passing: Long? = null, val hasLapCount: Boolean = true,
                   val previous: Int? = null, val pits: Int? = null, val intervalLaps: Int? = null,
                   val kartModel: String? = null, val lapBeforePrevious: Int? = null,
                   val currentLapTime: Int? = null, val sessionTime: Int? = null,
                   val pitTime: Int? = null, val stint: LiveStint? = null)
data class LiveStint(val number: Int, val laps: Int?, val average: Int?, val best: Int?)
data class Board(val title: String, val rows: List<LiveRow>, val lastPassing: Long?, val disconnected: Boolean = false,
                 val phase: BoxPhase? = null, val raceID: String? = null, val expiresAt: Long? = null,
                 val started: Long? = null, val fastest: Int? = null, val remaining: Int? = null,
                 val seconds: Int? = null, val state: BoxPhase? = phase, val received: Long = System.currentTimeMillis(),
                 val elapsed: Int? = null, val actualStart: Long? = started)

object PublicTiming {
    suspend fun profile(club: Club, id: Long): PilotProfile = withContext(Dispatchers.IO) {
        require(id > 0)
        val html = PublicReads.load(club, club.requests.profile(id))
        val bytes = NativeArchive.profile(html, id, club.key) ?: throw IOException("Invalid profile")
        PilotProfile.decode(JSONObject(bytes.decodeToString()))
    }

    suspend fun ranking(club: Club, karts: Boolean, days: Int): List<Record> = withContext(Dispatchers.IO) {
        val html = PublicReads.load(club, club.requests.ranking(karts, days))
        val bytes = NativeArchive.ranking(html, club.key, karts) ?: throw IOException("Invalid rankings")
        JSONArray(bytes.decodeToString()).objects().map {
            Record(it.getString("name"), lapTime(it.getInt("milliseconds")), karts, it.getLong("id"))
        }
    }

    fun boards(club: Club): Flow<Board> {
        return timingSocket(club.requests.socket(), club.requests.subscription, club.key, direct = false)
    }
}
