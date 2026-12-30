package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal data class WidgetSample(
    val ms: Int, val label: String, val position: Int? = null, val kart: String? = null, val at: Long? = null
)

// A refresh can return a page too large for the general cache. Keep only the
// display series within the same login, never a roster or the raw protocol.
internal class BoxWidgetHistory(private val club: Club) {
    private var person: String? = null
    private var recent = emptyList<WidgetSample>()

    fun stats(profile: BoxProfile, history: List<PersonalRace>?): WidgetStats {
        val stats = WidgetStats.box(club, profile, history.orEmpty(), limit = WidgetStats.MAX)
        if (history != null || profile.races == 0 || person != profile.personId) recent = stats.samples
        person = profile.personId
        return stats.copy(samples = recent)
    }
}

// Display values only. Resolve taps against the signed-in user's history on the phone.
internal data class WidgetStats(
    val club: Club, val best: String? = null, val races: String? = null, val wins: String? = null,
    val laps: String? = null, val linked: Boolean = false, val podiums: String? = null,
    val lastRank: String? = null, val samples: List<WidgetSample> = emptyList(),
    val lapSeries: Boolean = club == Club.PRIMO, val category: String? = null
) {
    val hasStats get() = best != null || races != null || laps != null || wins != null || samples.isNotEmpty()
    val historyHint get() = if (races == "0") R.string.empty else R.string.widget_open_history
    val average get() = if (samples.size < 2) null else lapTime(samples.map { it.ms }.average().roundToInt())
    val change get() = if (samples.size < 2) null else samples.last().ms - samples.first().ms
    val form get() = if (lapSeries || samples.size < 8) null else {
        val recent = samples.takeLast(8)
        WidgetForm(recent.take(4).map { it.ms }.average().roundToInt(),
            recent.takeLast(4).map { it.ms }.average().roundToInt())
    }

    fun encode(): String = JSONObject().put("club", club.key).put("best", best).put("races", races)
        .put("wins", wins).put("laps", laps).put("linked", linked).put("podiums", podiums).put("rank", lastRank)
        .put("lapSeries", lapSeries).put("category", category)
        .put("samples", JSONArray(samples.takeLast(MAX).map {
            JSONObject().put("ms", it.ms).put("label", it.label).put("position", it.position)
                .put("kart", it.kart).put("at", it.at)
        })).toString()

    companion object {
        const val MAX = 16
        private val stamp = DateTimeFormatter.ofPattern("dd.MM  HH:mm", Locale.ROOT).withZone(ProgressRun.moscow)

        fun decode(raw: String?): WidgetStats? = runCatching {
            val obj = JSONObject(raw ?: return null)
            val club = Club.entries.first { it.key == obj.getString("club") }
            val samples = obj.optJSONArray("samples")?.objects().orEmpty().mapNotNull {
                WidgetSample(it.positive("ms") ?: return@mapNotNull null, it.value("label") ?: return@mapNotNull null,
                    it.positive("position"), it.value("kart"), it.optLong("at", -1).takeIf { at -> at >= 0 })
            }
            WidgetStats(club, obj.value("best"), obj.value("races"), obj.value("wins"), obj.value("laps"),
                obj.optBoolean("linked"), obj.value("podiums"), obj.value("rank"), samples.takeLast(MAX),
                obj.optBoolean("lapSeries", club == Club.PRIMO), obj.value("category"))
        }.getOrNull()

        private fun sample(ms: Int, at: Long, position: Int? = null, kart: String? = null): WidgetSample? {
            val date = runCatching { stamp.format(Instant.ofEpochSecond(at)) }.getOrNull() ?: return null
            return WidgetSample(ms, date, position?.takeIf { it > 0 }, kart, at)
        }

        // Period totals use the whole eligible history. Changing the chart length
        // must never change the period's best lap, race count or wins.
        private fun periodStats(club: Club, rows: List<WidgetSample>, count: Int, limit: Int,
                                positions: List<Int> = emptyList()): WidgetStats {
            val finishes = positions.takeIf { it.isNotEmpty() && it.size == count && it.all { place -> place > 0 } }
            return WidgetStats(club, rows.minOfOrNull { it.ms }?.let(::lapTime), count.toString(),
                wins = finishes?.count { it == 1 }?.toString(), linked = true,
                podiums = finishes?.count { it <= 3 }?.toString(), samples = rows.takeLast(limit), lapSeries = false)
        }

        fun box(club: Club, profile: BoxProfile, history: List<PersonalRace> = emptyList(),
                period: WidgetPeriod = WidgetPeriod.ALL, now: Long = Instant.now().epochSecond, limit: Int = 8): WidgetStats {
            val places = listOfNotNull(profile.first, profile.second, profile.third)
            val dated = history.filter { it.start != null && period.includes(it.start.atZone(ProgressRun.moscow).toEpochSecond(), now) }
                .distinctBy { it.id }.sortedWith(compareBy({ it.start }, { it.id }))
            val rows = dated.mapNotNull {
                val value = displayedLap(it.best) ?: return@mapNotNull null
                sample(value, requireNotNull(it.start).atZone(ProgressRun.moscow).toEpochSecond(), it.position)
            }
            if (period != WidgetPeriod.ALL) return periodStats(club, rows, dated.size, limit, dated.mapNotNull { it.position })
            return WidgetStats(club, displayedLap(profile.best)?.let(::lapTime), profile.races?.toString(),
                wins = profile.first?.toString(), linked = true,
                podiums = if (places.size == 3) places.sumOf { it.toLong() }.toString() else null,
                samples = rows.takeLast(limit))
        }

        fun archive(club: Club, profile: PilotProfile, period: WidgetPeriod = WidgetPeriod.ALL,
                    now: Long = Instant.now().epochSecond, limit: Int = 8): WidgetStats {
            val eligible = profile.heats.filter { period.includes(it.timestamp, now) }
            val valid = eligible.mapNotNull { heat -> displayedLap(heat.best)?.let { heat to it } }
            val rows = valid.filter { it.first.timestamp != null }.sortedBy { it.second }.distinctBy { it.first.id }
                .sortedWith(compareBy({ it.first.timestamp }, { it.first.id })).mapNotNull { (heat, ms) ->
                    sample(ms, requireNotNull(heat.timestamp), kart = heat.kart)
                }
            if (period != WidgetPeriod.ALL) return periodStats(club, rows, eligible.distinctBy { it.id }.size, limit)
            return WidgetStats(club, valid.minOfOrNull { it.second }?.let(::lapTime),
                profile.races?.toString(), laps = profile.laps?.toString(), linked = true, samples = rows.takeLast(limit))
        }

        fun primo(profile: JSONObject, limit: Int = 8): WidgetStats {
            val recent = profile.optJSONArray("lastLaps")?.objects().orEmpty().mapNotNull {
                val lap = it.positive("number") ?: return@mapNotNull null
                lap to WidgetSample(it.positive("milliseconds") ?: return@mapNotNull null, "#$lap")
            }.distinctBy { it.first }.sortedBy { it.first }.takeLast(limit).map { it.second }
            return WidgetStats(Club.PRIMO, profile.positive("lastBestLap")?.let(::lapTime),
                profile.value("races") ?: profile.value("sessions"), laps = profile.value("lapCount"), linked = true,
                lastRank = profile.value("lastRank"), samples = recent)
        }

        // Compare races only within the latest track and class, as in My Progress.
        fun primoRaces(series: List<PrimoTrend>, period: WidgetPeriod, now: Long): WidgetStats {
            val latest = series.maxByOrNull { it.runs.mapNotNull(ProgressRun::date).maxOrNull() ?: 0L }
            val runs = latest?.runs.orEmpty().filter { it.date != null && period.includes(it.date, now) }
                .distinctBy { it.id }.sortedWith(compareBy({ it.date }, { it.id }))
            val rows = runs.mapNotNull {
                sample(displayedLap(it.time) ?: return@mapNotNull null, requireNotNull(it.date), it.position)
            }
            return periodStats(Club.PRIMO, rows, runs.size, MAX, runs.mapNotNull { it.position }).copy(category = latest?.kart)
        }
    }
}

internal data class WidgetForm(val previous: Int, val current: Int) {
    val delta get() = current - previous
}
