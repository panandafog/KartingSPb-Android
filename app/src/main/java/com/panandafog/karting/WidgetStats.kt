package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal data class WidgetSample(val ms: Int, val label: String, val position: Int? = null, val kart: String? = null)

// Only display fields for the last selected club. No account IDs or credentials.
internal data class WidgetStats(
    val club: Club, val best: String? = null, val races: String? = null, val wins: String? = null,
    val laps: String? = null, val linked: Boolean = false, val podiums: String? = null,
    val lastRank: String? = null, val samples: List<WidgetSample> = emptyList()
) {
    val hasStats get() = best != null || races != null || laps != null || wins != null || samples.isNotEmpty()
    val average get() = if (samples.size < 2) null else lapTime(samples.map { it.ms }.average().roundToInt())

    fun encode(): String = JSONObject().put("club", club.key).put("best", best).put("races", races)
        .put("wins", wins).put("laps", laps).put("linked", linked).put("podiums", podiums).put("rank", lastRank)
        .put("samples", JSONArray(samples.takeLast(LIMIT).map {
            JSONObject().put("ms", it.ms).put("label", it.label).put("position", it.position).put("kart", it.kart)
        })).toString()

    companion object {
        private const val LIMIT = 8
        private val stamp = DateTimeFormatter.ofPattern("dd.MM  HH:mm", Locale.ROOT)

        fun decode(raw: String?): WidgetStats? = runCatching {
            val obj = JSONObject(raw ?: return null)
            val club = Club.entries.first { it.key == obj.getString("club") }
            val samples = obj.optJSONArray("samples")?.objects().orEmpty().mapNotNull {
                WidgetSample(it.positive("ms") ?: return@mapNotNull null, it.value("label") ?: return@mapNotNull null,
                    it.positive("position"), it.value("kart"))
            }
            WidgetStats(club, obj.value("best"), obj.value("races"), obj.value("wins"), obj.value("laps"),
                obj.optBoolean("linked"), obj.value("podiums"), obj.value("rank"), samples.takeLast(LIMIT))
        }.getOrNull()

        fun box(club: Club, profile: BoxProfile, history: List<PersonalRace> = emptyList()): WidgetStats {
            val places = listOfNotNull(profile.first, profile.second, profile.third)
            val recent = history.filter { it.start != null && displayedLap(it.best) != null }.distinctBy { it.id }
                .sortedWith(compareBy({ it.start }, { it.id })).takeLast(LIMIT).mapNotNull {
                    WidgetSample(displayedLap(it.best) ?: return@mapNotNull null, stamp.format(it.start),
                        position = it.position?.takeIf { place -> place > 0 })
                }
            return WidgetStats(club, displayedLap(profile.best)?.let(::lapTime), profile.races?.toString(),
                wins = profile.first?.toString(), linked = true,
                podiums = if (places.size == 3) places.sumOf { it.toLong() }.toString() else null, samples = recent)
        }

        fun archive(club: Club, profile: PilotProfile): WidgetStats {
            val valid = profile.heats.mapNotNull { heat -> displayedLap(heat.best)?.let { heat to it } }
            val recent = valid.filter { it.first.timestamp != null }.sortedBy { it.second }.distinctBy { it.first.id }
                .sortedWith(compareBy({ it.first.timestamp }, { it.first.id })).takeLast(LIMIT).mapNotNull { (heat, ms) ->
                    val date = runCatching { Instant.ofEpochSecond(requireNotNull(heat.timestamp)).atZone(ProgressRun.moscow) }
                        .getOrNull() ?: return@mapNotNull null
                    WidgetSample(ms, stamp.format(date), kart = heat.kart)
                }
            return WidgetStats(club, valid.minOfOrNull { it.second }?.let(::lapTime),
                profile.races?.toString(), laps = profile.laps?.toString(), linked = true, samples = recent)
        }

        fun primo(profile: JSONObject): WidgetStats {
            val recent = profile.optJSONArray("lastLaps")?.objects().orEmpty().mapNotNull {
                val lap = it.positive("number") ?: return@mapNotNull null
                lap to WidgetSample(it.positive("milliseconds") ?: return@mapNotNull null, "#$lap")
            }.distinctBy { it.first }.sortedBy { it.first }.takeLast(LIMIT).map { it.second }
            return WidgetStats(Club.PRIMO, profile.positive("lastBestLap")?.let(::lapTime),
                profile.value("races") ?: profile.value("sessions"), laps = profile.value("lapCount"), linked = true,
                lastRank = profile.value("lastRank"), samples = recent)
        }
    }
}
