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
                   val pitTime: Int? = null, val stint: LiveStint? = null,
                   val ahead: Int? = null, val behind: Int? = null,
                   val publishedPrevious: Int? = null)
data class LiveStint(val number: Int, val laps: Int?, val average: Int?, val best: Int?)
enum class LiveOrder { POSITION, BEST_LAP }
data class Board(val title: String, val rows: List<LiveRow>, val lastPassing: Long?, val disconnected: Boolean = false,
                 val phase: BoxPhase? = null, val raceID: String? = null, val expiresAt: Long? = null,
                 val started: Long? = null, val fastest: Int? = null, val remaining: Int? = null,
                 val seconds: Int? = null, val state: BoxPhase? = phase, val received: Long = System.currentTimeMillis(),
                 val elapsed: Int? = null, val actualStart: Long? = started,
                 val localHeatKey: String? = null, val streamId: Long? = null, val heartbeat: Boolean = false,
                 val yellowLapAt: Long? = null, val supportsLapProgress: Boolean = false,
                 val ranking: LiveOrder? = null, val configuration: String? = null, val pitlaneKarts: List<Int> = emptyList(),
                 val lastSession: Long? = null, val observedLap: Boolean = false) {
    val heatKey get() = localHeatKey ?: raceID

    fun sameHeat(next: Board) = localHeatKey == next.localHeatKey && samePublishedHeat(next)

    // A provider can reuse these fields. Participant and history lookups
    // always require the local boundary checked by sameHeat as well.
    internal fun samePublishedHeat(next: Board): Boolean {
        if (raceID != next.raceID || (phase == null) != (next.phase == null)) return false
        if (phase != null && actualStart != null && next.actualStart != null && actualStart != next.actualStart) return false
        if (raceID == null && (title != next.title || started != next.started)) return false
        return state != BoxPhase.FINISHED || next.state == BoxPhase.FINISHED
    }
}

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
