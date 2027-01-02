package com.panandafog.karting

import org.json.JSONObject

data class PilotHeat(val id: Long, val name: String, val date: String, val kart: String?, val best: String,
                     val timestamp: Long? = null, val kartId: Long? = null)

data class PilotProfile(val name: String, val races: Int?, val laps: Int?, val heats: List<PilotHeat>,
                        val activityDays: List<Long> = emptyList()) {
    companion object {
        internal fun decode(data: JSONObject): PilotProfile {
            fun count(key: String) = data.optInt(key, -1).takeIf { it >= 0 }
            val heats = data.getJSONArray("heats").objects().map {
                PilotHeat(it.getLong("id"), it.getString("name"), it.getString("date"),
                    it.value("kart"), lapTime(it.getInt("milliseconds")), it.optLong("timestamp").takeIf { value -> value > 0 },
                    it.optLong("kartID").takeIf { value -> value > 0 })
            }.groupBy { it.id }.values.map { group -> group.minBy { displayedLap(it.best) ?: Int.MAX_VALUE } }
            val days = data.optJSONArray("activityDays")
            val starts = if (days == null) emptyList() else List(days.length()) { days.optLong(it) }
            return PilotProfile(data.getString("name"), count("races"), count("laps"), heats,
                starts.filter { it > 0 }.distinct().sortedDescending())
        }
    }
}

// An archive number is a navigation hint, never a name to save as a favorite.
internal fun PilotRow.withArchiveName(profile: PilotProfile?): PilotRow =
    if (id != null && (name.isBlank() || name == "#$id")) copy(name = profile?.name.orEmpty()) else this
