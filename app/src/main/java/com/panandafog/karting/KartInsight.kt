package com.panandafog.karting

import org.json.JSONObject

internal data class KartDay(val day: Long, val timeMS: Int)

internal data class KartSwap(
    val start: Long, val end: Long, val opponent: String, val kartFirstMS: Double, val opponentFirstMS: Double,
    val gapMS: Double, val agree: Boolean
)

internal data class KartRotation(
    val start: Long, val end: Long, val meanMS: Double, val entries: List<Entry>
) {
    data class Entry(val kart: String, val deltaMS: Double, val ranks: IntRange)
}

internal data class KartInsight(
    val saved: Boolean, val configuration: String?, val drivers: Int, val fastestMS: Int,
    val secondDriverMS: Int?, val threeDriverMS: Int?, val medianDailyBestMS: Double?,
    val dailyBests: List<KartDay>, val swaps: List<KartSwap>, val rotations: List<KartRotation>
) {
    companion object {
        fun from(row: JSONObject) = KartInsight(
            row.getBoolean("saved"), row.value("configuration"), row.getInt("drivers"), row.getInt("fastestMS"),
            row.positive("secondDriverMS"), row.positive("threeDriverMS"),
            row.optDouble("medianDailyBestMS").takeIf { it.isFinite() },
            row.getJSONArray("dailyBests").objects().map { KartDay(it.getLong("day"), it.getInt("timeMS")) },
            row.getJSONArray("swaps").objects().map {
                KartSwap(it.getLong("firstStart"), it.getLong("lastStart"), it.getString("opponent"),
                    it.getDouble("kartFirstMS"), it.getDouble("opponentFirstMS"), it.getDouble("gapMS"),
                    it.getBoolean("agree"))
            },
            row.getJSONArray("rotations").objects().map {
                KartRotation(it.getLong("firstStart"), it.getLong("lastStart"), it.getDouble("meanMS"),
                    it.getJSONArray("entries").objects().map { entry ->
                        KartRotation.Entry(entry.getString("kart"), entry.getDouble("deltaMS"),
                            entry.getInt("bestRank")..entry.getInt("worstRank"))
                    })
            }
        )
    }
}
