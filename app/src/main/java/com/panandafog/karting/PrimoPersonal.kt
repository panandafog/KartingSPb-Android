package com.panandafog.karting

import org.json.JSONObject

internal fun personal(action: String, data: JSONObject = JSONObject()): JSONObject =
    cabinet("personal", JSONObject().put("personal", data.put("action", action)))

internal class PrimoHeat(row: JSONObject) {
    val id = row.getString("id")
    val name = row.getString("name")
    val date = row.value("date")
    val track = row.value("track")
    val kart = row.value("kart")
    val rank = row.value("rank")
    val best = row.value("bestLap")
}

internal class PrimoHistory(response: JSONObject, start: Int) {
    private val page = response.getJSONObject("page")
    val races = page.getJSONArray("races").objects().map(::PrimoHeat).distinctBy { it.id }
    val latest = races.firstOrNull()?.takeIf { it.id == response.value("latest") }
    val next = page.positive("nextStart")?.takeIf { it > start && races.isNotEmpty() }
}

internal class PrimoStanding(val row: JSONObject) {
    val name = row.getString("name")
    val rank = row.value("rank")
    val kart = row.value("kart")
    val best = row.value("bestLap")
    val mine = row.getBoolean("isMe")
    val link = row.value("linkedMemberID")
}

internal class PrimoParticipant(val data: JSONObject) {
    val id = data.getInt("id")
    val member = data.value("memberID")
    val name = data.getString("name")
    val rank = data.value("rank")
    val best = data.value("bestLap")
    val available = data.value("resultID") != null || member != null
}

internal class PrimoTrend(val row: JSONObject) {
    val track = row.value("trackName") ?: row.getString("trackID")
    val kart = row.value("kartName") ?: row.getString("kartID")
    val runs = row.getJSONArray("points").objects().map {
        ProgressRun(it.getString("id"), if (it.isNull("startedAt")) null else it.getLong("startedAt"),
            lapTime(it.getInt("milliseconds")), listOfNotNull(it.value("race"), it.value("date")).joinToString(" · "),
            it.positive("rank"))
    }
}
