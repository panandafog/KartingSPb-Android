package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject

data class ResultFact(val label: String, val value: String, val comparison: String?)
data class Stint(val number: Int, val facts: List<ResultFact>)
data class PitVisit(val lap: Int, val time: String?, val driver: String?, val rowId: Int?,
                    val change: String?, val lane: String?)

data class RaceReport(val metadata: List<ResultFact>, val highlights: List<ResultFact>, val pits: List<PitVisit>,
                      val unavailable: Boolean, val started: Long?, val source: String?) {
    companion object {
        fun decode(data: JSONObject): RaceReport {
            val pits = data.getJSONArray("pits").objects().map {
                PitVisit(it.getInt("lap"), it.value("time"), it.value("driver"),
                    if (it.isNull("driverID")) null else it.getInt("driverID"), it.value("change"), it.value("pitlane"))
            }
            return RaceReport(data.facts("metadata"), data.facts("highlights"), pits, data.optBoolean("unavailable"),
                data.optLong("started").takeIf { it > 0 }, data.value("source"))
        }
    }
}

data class DriverDetails(
    val bestNumber: Int? = null, val crew: String? = null, val facts: List<ResultFact> = emptyList(),
    val stints: List<Stint> = emptyList(), val pits: List<PitVisit> = emptyList(), val report: RaceReport? = null
) {
    val hasData get() = bestNumber != null || crew != null || facts.isNotEmpty() || stints.isNotEmpty() || pits.isNotEmpty()

    companion object {
        fun decode(row: JSONObject, report: RaceReport?): DriverDetails {
            val stints = row.optJSONArray("stints")?.objects().orEmpty().map { Stint(it.getInt("number"), it.facts()) }
            // Protocol row IDs (including zero) are local to this race. They are not pilot IDs.
            val id = if (row.isNull("rowID")) null else row.getInt("rowID")
            return DriverDetails(row.positive("bestNumber"), row.value("crew"), row.facts(), stints,
                report?.pits.orEmpty().filter { id != null && it.rowId == id }, report)
        }
    }
}

data class LapDetails(
    val gap: String? = null, val interval: String? = null, val raceLap: Int? = null, val stint: Int? = null,
    val recorded: Long? = null, val labels: List<String> = emptyList(), val start: Boolean = false,
    val sectorOnly: Boolean = false
) {
    companion object {
        fun decode(row: JSONObject): LapDetails {
            val labels = row.optJSONArray("labels") ?: JSONArray()
            return LapDetails(row.value("gap"), row.value("interval"), row.positive("raceLap"), row.positive("stint"),
                row.optLong("recorded").takeIf { it > 0 }, List(labels.length()) { labels.getString(it) },
                row.optBoolean("start"), row.optBoolean("sectorOnly"))
        }
    }
}

private fun JSONObject.facts(key: String = "facts") = optJSONArray(key)?.objects().orEmpty().map {
    ResultFact(it.getString("label"), it.getString("value"), it.value("comparison"))
}
