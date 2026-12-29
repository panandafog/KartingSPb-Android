package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class UnidentifiedRankingTest {
    private val guest = """{"position":2,"participant":" Стрела ","personId":0,
        "kart":"007","score":"30.210","date":"1970-01-01T01:00:00Z"}"""

    private fun directory(records: String, period: String = "[]", supplemental: String = "[]"): JSONObject {
        val request = JSONObject().put("operation", "directory").put("persistIndex", true)
            .put("records", records).put("periodRecords", JSONArray().put(period))
            .put("raceRecords", JSONArray().put(supplemental))
        return JSONObject(Club.PREMIUM.directory(request))
    }

    @Test fun matchingNamesAreNotEnoughToAssignAProfileToAnAnonymousResult() {
        val known = """{"position":1,"participant":"Стрела","personId":123,"score":"29.159"}"""
        val result = directory("[$known,$guest]")
        val pilot = result.getJSONArray("rows").objects().map(PilotRow::decode).single()
        check(pilot.person == "123" && pilot.best == 29159)
        val entries = UnidentifiedRanking.decode(result)
        check(entries.single() == UnidentifiedRanking("Стрела", "7", 30210, 3600))
        check(UnidentifiedRanking.matching(entries, "  трЕл ") == entries)
        check(UnidentifiedRanking.matching(entries, "123").isEmpty())
        check(UnidentifiedRanking.matching(entries, "  ") == entries)
    }

    @Test fun duplicateResultsAcrossWindowsCollapseButSeparateLapsRemainVisible() {
        val duplicate = guest.replace("\"position\":2", "\"position\":8")
        val other = guest.replace("30.210", "30.321")
        val known = """{"position":1,"participant":"Blue","personId":234,"score":"29.823"}"""
        val extra = """{"position":4,"participant":"Points","score":"100"}"""
        val result = directory("[$guest]", "[$duplicate,$other,$known]", "[$extra]")
        check(UnidentifiedRanking.decode(result).map { it.ms } == listOf(30210, 30321))
        check(result.getJSONArray("rows").objects().single().getString("person") == "234")
    }

    @Test fun namedGuestsDoNotRequireALapButEmptyNamesAndPlaceholdersAreSkipped() {
        val result = directory("""[{"position":1,"participant":"Guest","score":"DNF"},
            {"position":2,"participant":"  "},{"position":3,"participant":"—"},{"position":4}]""")
        check(result.getJSONArray("rows").length() == 0)
        check(UnidentifiedRanking.decode(result).single() == UnidentifiedRanking("Guest", null, null, null))
        check(UnidentifiedRanking.decode(directory("[]")).isEmpty())
    }
}
