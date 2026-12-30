package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

// Keep the last complete snapshot and its original timestamp when offline. Cancellation
// means the caller went away or changed profiles and must never commit a replacement.
internal suspend fun loadWidgetResult(query: WidgetQuery, previous: WidgetResult?,
                                      read: suspend () -> WidgetResult): WidgetResult {
    val saved = previous?.takeIf { it.stats.club == query.club }?.copy(failed = true)
    val loaded = try {
        withTimeoutOrNull(75_000) { read() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    if (loaded == null || loaded.stats.club != query.club) {
        return saved ?: WidgetResult(WidgetStats(query.club), 0, failed = true)
    }
    if (loaded.failed && saved != null && saved.karts.isNotEmpty()) return saved
    return loaded
}

internal data class WidgetRank(val place: Int, val best: Int, val gap: Int?, val previous: Int? = null) {
    val gain get() = previous?.let { it - place }

    fun json() = JSONObject().put("place", place).put("best", best).put("gap", gap).put("previous", previous)

    companion object {
        fun decode(obj: JSONObject) = WidgetRank(obj.getInt("place"), obj.getInt("best"),
            obj.optInt("gap", -1).takeIf { it >= 0 }, obj.positive("previous"))

        private fun result(rank: Int, lap: Int, leader: Int?) =
            WidgetRank(rank, lap, leader?.let { lap - it }?.takeIf { it >= 0 })

        fun box(list: List<BoxRank>, person: String): WidgetRank? {
            val index = list.indexOfFirst { it.person == person && it.ms > 0 }
            if (index < 0) return null
            val row = list[index]
            return result(row.rank.takeIf { it > 0 } ?: (index + 1), row.ms, list.firstOrNull { it.rank == 1 }?.ms)
        }

        fun archive(list: List<Record>, id: Long): WidgetRank? {
            val index = list.indexOfFirst { !it.kart && it.id == id }
            if (index < 0) return null
            return result(index + 1, displayedLap(list[index].time) ?: return null, displayedLap(list.first().time))
        }

        fun primo(first: List<BestTime>, search: List<BestTime>, owner: String): WidgetRank? {
            val match = (first + search).filter { it.member == owner }.minByOrNull { it.rank } ?: return null
            return result(match.rank, displayedLap(match.time) ?: return null,
                first.firstOrNull { it.rank == 1 }?.let { displayedLap(it.time) })
        }
    }
}

internal data class WidgetKart(val number: String, val pace: Double?, val average: Int?, val count: Int) {
    fun json() = JSONObject().put("number", number).put("pace", pace).put("average", average).put("count", count)

    companion object {
        fun decode(obj: JSONObject) = WidgetKart(obj.getString("number"),
            obj.optDouble("pace").takeIf { it.isFinite() }, obj.positive("average"), obj.getInt("count"))

        // Independent fleet groups have different baselines. Only compare within the largest one.
        fun adjusted(entries: List<KartEntry>, minimum: Int): List<WidgetKart> {
            val ranked = KartAnalysis.rankedByPace(entries, minimum)
            val group = ranked.groupBy { it.metrics?.group }.values.maxByOrNull { it.size }.orEmpty()
            return group.take(3).map {
                val metrics = requireNotNull(it.metrics)
                WidgetKart(it.number, metrics.percent, null, metrics.drivers ?: 0)
            }
        }

        fun primo(rows: List<PrimoKart>) = rows.filter { it.count > 0 && it.average > 0 }
            .sortedWith(compareBy({ it.average }, { it.number })).take(3)
            .map { WidgetKart(it.number.toString(), null, it.average, it.count) }
    }
}

internal data class WidgetResult(
    val stats: WidgetStats, val updated: Long, val failed: Boolean = false,
    val rank: WidgetRank? = null, val karts: List<WidgetKart> = emptyList(),
    val loading: Boolean = false
) {
    fun encode(): String = JSONObject().put("stats", JSONObject(stats.encode())).put("updated", updated)
        .put("failed", failed).put("rank", rank?.json()).put("karts", JSONArray(karts.map { it.json() })).toString()

    fun shown(limit: Int) = copy(stats = stats.copy(samples = stats.samples.takeLast(limit)))

    fun fresh(query: WidgetQuery, now: Long) = !failed && updated > 0 && now - updated in 0 until query.ttl &&
        query.sameWindow(updated, now)

    companion object {
        fun decode(raw: String?, club: Club): WidgetResult? = runCatching {
            val obj = JSONObject(raw ?: return null)
            val stats = WidgetStats.decode(obj.getJSONObject("stats").toString())?.takeIf { it.club == club } ?: return null
            WidgetResult(stats, obj.getLong("updated"), obj.optBoolean("failed"),
                obj.optJSONObject("rank")?.let(WidgetRank::decode),
                obj.optJSONArray("karts")?.objects().orEmpty().take(3).map(WidgetKart::decode))
        }.getOrNull()
    }
}
