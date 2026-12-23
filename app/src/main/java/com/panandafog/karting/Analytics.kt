package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.ZoneId

data class DriverPace(val order: Int, val gap: Int, val median: Int, val count: Int, val nearBest: Int, val bestThree: Int?) {
    companion object {
        fun from(row: JSONObject): DriverPace? {
            val info = row.optJSONObject("pace") ?: return null
            return DriverPace(row.getInt("paceOrder"), row.getInt("paceGap"), info.getInt("median"),
                info.getInt("count"), info.getInt("nearBest"), info.positive("bestThree"))
        }
    }
}

internal data class ProgressRun(val id: String, val date: Long?, val time: String?, val label: String, val position: Int? = null) {
    constructor(race: PersonalRace) : this(race.id, race.start?.atZone(moscow)?.toEpochSecond(), race.best,
        listOfNotNull(race.name, race.date).joinToString(" · "), race.position)
    constructor(heat: PilotHeat) : this(heat.id.toString(), heat.timestamp, heat.best, heat.name + " · " + heat.date)

    fun json() = JSONObject().put("id", id).put("date", date).put("time", time).put("position", position)

    companion object { val moscow: ZoneId = ZoneId.of("Europe/Moscow") }
}

internal data class TrendPoint(val run: ProgressRun, val ms: Int)
internal data class Progress(
    val start: Long?, val end: Long?, val previous: Long?, val next: Long?,
    val races: Int, val days: Int, val best: Int?, val mean: Int?, val position: Double?,
    val wins: Int, val podiums: Int, val points: List<TrendPoint>
)

internal fun Club.progress(runs: List<ProgressRun>, period: String, start: Long?): Progress {
    val input = JSONObject().put("runs", JSONArray(runs.map { it.json() })).put("period", period).put("start", start)
    val raw = NativeArchive.progress(input.toString().encodeToByteArray(), key) ?: throw IOException("Invalid progress")
    val data = JSONObject(raw.decodeToString())
    fun date(key: String) = if (data.isNull(key)) null else data.getLong(key)
    val index = runs.associateBy { it.id }
    val points = data.getJSONArray("points").objects().map {
        TrendPoint(index.getValue(it.getString("id")), it.getInt("ms"))
    }
    return Progress(date("start"), date("end"), date("previous"), date("next"), data.getInt("races"),
        data.getInt("days"), data.positive("best"), data.positive("mean"), data.optDouble("position").takeIf { it.isFinite() },
        data.getInt("wins"), data.getInt("podiums"), points)
}

internal data class KartMetrics(val id: Long, val average: Int?, val count: Int, val group: Int?, val percent: Double?, val comparisons: Int?)

internal object KartAnalysis {
    private val slots = Semaphore(4)

    fun scores(club: Club, days: Int, samples: List<String>): List<KartMetrics> {
        val data = samples.joinToString(",", "[", "]").encodeToByteArray()
        val output = NativeArchive.kartScores(data, days, club.key) ?: throw IOException("Invalid kart samples")
        return JSONArray(output.decodeToString()).objects().map { row ->
            KartMetrics(row.getLong("id"), row.positive("average"), row.getInt("count"), row.positive("group"),
                row.optDouble("percent").takeIf { it.isFinite() }, row.positive("comparisons"))
        }
    }

    suspend fun load(club: Club, days: Int, records: List<Record>): List<KartMetrics> = withContext(Dispatchers.IO) {
        val samples = records.filter { it.kart }.distinctBy { it.id }.map { record ->
            async {
                slots.withPermit {
                    try {
                        val bytes = PublicReads.load(club, club.requests.kartProfile(record.id, days))
                        ensureActive()
                        NativeArchive.kartSample(bytes, record.id, club.key)?.decodeToString()
                    } catch (_: IOException) { null }
                }
            }
        }.awaitAll().filterNotNull()
        if (samples.isEmpty() && records.isNotEmpty()) throw IOException("No kart profiles")
        scores(club, days, samples)
    }
}
