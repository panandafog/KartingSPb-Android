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

internal fun observedPace(club: Club, drivers: List<Driver>): List<Driver> {
    val laps = JSONArray(drivers.map { driver ->
        JSONArray(driver.laps.filter { it.pace && it.counted }.map { it.milliseconds })
    })
    val bytes = NativeArchive.observedPace(laps.toString().encodeToByteArray(), club.key) ?: return drivers
    val results = drivers.toMutableList()
    for (row in JSONArray(bytes.decodeToString()).objects()) {
        val index = row.getInt("index")
        results[index] = drivers[index].copy(pace = DriverPace.from(row))
    }
    return results
}

internal data class ProgressRun(val id: String, val date: Long?, val time: String?, val label: String, val position: Int? = null) {
    constructor(race: PersonalRace) : this(race.id, race.start?.atZone(moscow)?.toEpochSecond(), race.best,
        listOfNotNull(race.name, race.date).joinToString(" · "), race.position)
    constructor(heat: PilotHeat) : this(heat.id.toString(), heat.timestamp, heat.best, heat.name + " · " + heat.date)

    fun json() = JSONObject().put("id", id).put("date", date).put("time", time).put("position", position)

    companion object { val moscow: ZoneId = ZoneId.of("Europe/Moscow") }
}

internal data class TrendPoint(val run: ProgressRun, val ms: Int)
internal data class ProgressInterval(val start: Long, val end: Long)
internal data class Progress(
    val start: Long?, val end: Long?, val previous: Long?, val next: Long?,
    val races: Int, val days: Int, val best: Int?, val mean: Int?, val position: Double?,
    val wins: Int, val podiums: Int, val points: List<TrendPoint>,
    val intervals: List<ProgressInterval>, val indices: List<Int>?
) {
    fun <T> selected(items: List<T>): List<T> = indices?.map(items::get) ?: items
}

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
        data.getInt("wins"), data.getInt("podiums"), points,
        data.getJSONArray("intervals").objects().map { ProgressInterval(it.getLong("start"), it.getLong("end")) },
        data.optJSONArray("indices")?.let { List(it.length(), it::getInt) })
}

internal data class BoxRank(val rank: Int, val name: String?, val person: String?, val kart: String?,
                            val ms: Int, val date: Long?) {
    companion object {
        fun decode(club: Club, raw: String): List<BoxRank> {
            val request = JSONObject().put("operation", "leaderboard").put("records", raw)
            return JSONArray(club.directory(request)).objects().map {
                BoxRank(it.getInt("position"), it.value("name"), it.value("person"), it.value("kart"),
                    it.getInt("ms"), it.optLong("date").takeIf { date -> date > 0 })
            }
        }
    }
}

internal data class KartPage(val id: Long, val raw: String)

internal class KartCardRequest(number: String, archive: List<Record>, compareFleet: Boolean) {
    private val id = number.toLongOrNull()?.takeIf { it > 0 }
    private val target = archive.filter { it.kart && it.id == id }.minByOrNull { displayedLap(it.time) ?: Int.MAX_VALUE }
    val fleet = compareFleet && target != null
    val records = if (fleet) archive.filter { it.kart } else listOfNotNull(target ?: id?.let { Record(number, "", true, it) })
    private val ids = records.mapTo(mutableSetOf()) { it.id }

    fun relevant(cached: List<KartPage>) = if (fleet) cached.filter { it.id in ids } else cached

    fun missing(cached: List<KartPage>, retry: Boolean): List<Record> {
        val unique = records.distinctBy { it.id }
        if (retry) return unique
        val present = cached.mapTo(mutableSetOf()) { it.id }
        return unique.filterNot { it.id in present }
    }

    fun merge(cached: List<KartPage>, fresh: List<KartPage>) = (fresh + relevant(cached)).distinctBy { it.id }
}

internal data class KartHeat(val archive: Long?, val finish: LiveFinish?, val title: String, val date: Long?,
                             val label: String?, val driver: String?, val ms: Int, val driverId: Long? = null)
internal enum class KartMethod(val key: String, val label: Int, val hint: Int) {
    BALANCED("balanced", R.string.kart_balanced, R.string.kart_balanced_hint),
    RECENT("recent", R.string.kart_recent, R.string.kart_recent_hint),
    CLASSIC("classic", R.string.kart_classic, R.string.kart_classic_hint)
}

internal data class OrderSplit(val drivers: Int, val gapMS: Int)

internal data class KartMatch(val opponent: String, val wins: Int, val losses: Int, val ties: Int, val gapMS: Int,
                              val earlier: OrderSplit?, val later: OrderSplit?) {
    val drivers get() = wins + losses + ties
    val reversal get() = earlier != null && later != null &&
        minOf(earlier.gapMS, later.gapMS) < 0 && maxOf(earlier.gapMS, later.gapMS) > 0

    companion object {
        fun from(row: JSONObject): KartMatch {
            fun split(key: String) = row.optJSONObject(key)?.let { OrderSplit(it.getInt("drivers"), it.getInt("gapMS")) }
            return KartMatch(row.getString("opponent"), row.getInt("wins"), row.getInt("losses"), row.getInt("ties"),
                row.getInt("gapMS"), split("earlier"), split("later"))
        }
    }
}

internal data class KartPeer(val number: String, val heats: Int)
internal data class PaceShift(val percent: Double, val earlierDrivers: Int, val recentDrivers: Int,
                             val opponents: Int, val agreeing: Int)
internal data class KartTrend(val daysPerWindow: Int, val peers: List<KartPeer>, val change: PaceShift?) {
    companion object {
        fun from(row: JSONObject): KartTrend {
            val peers = row.getJSONArray("peers").objects().map { KartPeer(it.getString("kart"), it.getInt("heats")) }
            val change = row.optJSONObject("change")?.let {
                PaceShift(it.getDouble("percent"), it.getInt("earlierDrivers"), it.getInt("recentDrivers"),
                    it.getInt("opponents"), it.getInt("agreeing"))
            }
            return KartTrend(row.getInt("daysPerWindow"), peers, change)
        }
    }
}

internal data class KartMetrics(val id: String, val best: Int?, val average: Int?, val heats: List<KartHeat>,
                                val group: Int?, val percent: Double?, val comparisons: Int?,
                                val drivers: Int?, val method: KartMethod, val matches: List<KartMatch>,
                                val trend: KartTrend?, val insights: List<KartInsight>) {
    val count get() = heats.size
}

internal data class KartEntry(val number: String, val best: Int, val published: List<BoxRank>,
                              val archiveBest: Int?, val metrics: KartMetrics?, val missing: Boolean) {
    val average get() = metrics?.average?.takeUnless { missing }
}

internal object KartAnalysis {
    fun rankedByPace(entries: List<KartEntry>, minimumDrivers: Int): List<KartEntry> = entries.filter {
        it.metrics?.percent != null && it.metrics.group != null && (it.metrics.drivers ?: 0) >= minimumDrivers
    }.sortedWith(compareBy({ it.metrics?.group }, { it.metrics?.percent }, { it.number.toIntOrNull() ?: Int.MAX_VALUE }, { it.number }))

    private val slots = Semaphore(4)

    private fun observation(finish: LiveFinish): JSONObject {
        val laps = JSONArray()
        for (driver in finish.drivers) {
            // A live best without a witnessed lap may have been set before a kart swap.
            driver.laps.filter { it.live?.kart != null && it.milliseconds > 0 && it.counted }
                .groupBy { it.live?.kart }.forEach { (kart, rows) ->
                    laps.put(JSONObject().put("kart", kart).put("person", driver.person)
                        .put("driver", driver.name).put("ms", rows.minOf { it.milliseconds }))
                }
        }
        return JSONObject().put("title", finish.title).put("start", finish.start)
            .put("seen", finish.seen).put("end", finish.end).put("laps", laps)
    }

    fun scores(club: Club, days: Int, samples: List<String>, finishes: List<LiveFinish> = emptyList(),
               now: Long = System.currentTimeMillis() / 1000, method: KartMethod = KartMethod.BALANCED,
               trends: Boolean = false, insights: Boolean = false): List<KartMetrics> {
        val archive = samples.joinToString(",", "[", "]")
        val saved = JSONArray(finishes.map(::observation))
        val data = """{"samples":$archive,"finishes":$saved,"now":$now,"trends":$trends,"insights":$insights,"method":"${method.key}"}"""
            .encodeToByteArray()
        val output = NativeArchive.kartScores(data, days, club.key) ?: throw IOException("Invalid kart samples")
        return JSONArray(output.decodeToString()).objects().map { row ->
            val heats = row.getJSONArray("heats").objects().map { heat ->
                KartHeat(heat.optLong("archive").takeIf { it > 0 }, finishes.getOrNull(heat.optInt("saved", -1)),
                    heat.getString("title"), heat.optLong("date").takeIf { it > 0 }, heat.value("label"),
                    heat.value("driver"), heat.getInt("ms"), heat.optLong("driverID").takeIf { it > 0 })
            }
            KartMetrics(row.getString("id"), row.positive("best"), row.positive("average"), heats,
                row.positive("group"), row.optDouble("percent").takeIf { it.isFinite() }, row.positive("comparisons"),
                row.positive("drivers"), method, row.getJSONArray("matches").objects().map(KartMatch::from),
                row.optJSONObject("trend")?.let(KartTrend::from),
                row.optJSONArray("insights")?.objects()?.map(KartInsight::from).orEmpty())
        }
    }

    // Published records can improve a best lap. They do not identify a unique heat.
    fun combine(archive: List<Record>, published: List<BoxRank>, metrics: List<KartMetrics>,
                loaded: Set<Long>): List<KartEntry> {
        val profiles = metrics.associateBy { it.id }
        val public = archive.filter { it.kart }.groupBy { it.id.toString() }.mapValues { (_, rows) ->
            rows.minBy { displayedLap(it.time) ?: Int.MAX_VALUE }
        }
        val box = published.filter { it.kart != null }.groupBy { it.kart!! }
        return (public.keys + box.keys + profiles.keys).mapNotNull { number ->
            val page = profiles[number]
            val records = box[number].orEmpty().sortedBy { it.ms }
            val best = displayedLap(public[number]?.time)
            val fastest = listOfNotNull(best, records.firstOrNull()?.ms, page?.best).minOrNull() ?: return@mapNotNull null
            KartEntry(number, fastest, records, best, page, public[number]?.id?.let { it !in loaded } == true)
        }.sortedWith(compareBy({ it.best }, { it.number.toLongOrNull() ?: Long.MAX_VALUE }, { it.number }))
    }

    // Keep an older page on screen only for the same fleet and period if part of a refresh failed.
    fun refreshedPages(ids: Set<Long>, previous: List<KartPage>, fresh: List<KartPage>): List<KartPage> =
        (fresh + previous).filter { it.id in ids }.distinctBy { it.id }

    suspend fun pages(club: Club, days: Int, records: List<Record>): List<KartPage> = withContext(Dispatchers.IO) {
        val samples = records.filter { it.kart }.distinctBy { it.id }.map { record ->
            async {
                slots.withPermit {
                    try {
                        val bytes = PublicReads.load(club, club.requests.kartProfile(record.id, days))
                        ensureActive()
                        NativeArchive.kartSample(bytes, record.id, club.key)?.let { KartPage(record.id, it.decodeToString()) }
                    } catch (_: IOException) { null }
                }
            }
        }.awaitAll().filterNotNull()
        if (samples.isEmpty() && records.isNotEmpty()) throw IOException("No kart profiles")
        samples
    }

    suspend fun load(club: Club, days: Int, records: List<Record>): List<KartMetrics> = withContext(Dispatchers.Default) {
        scores(club, days, pages(club, days, records).map { it.raw })
    }
}
