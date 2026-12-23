package com.panandafog.karting

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class PilotDirectoryTest {
    private val club = Club.PREMIUM
    private val member = "63000000000000001"
    private val first = PilotRow(1, null, "Driver", "Rocket")
    private val second = PilotRow(2, null, "Driver")
    private val owner = PilotRow(null, member, "Rocket", favorite = true)
    private fun rows(input: JSONObject) = JSONArray(club.directory(input)).objects().map(PilotRow::decode)

    @Test fun nicknameAloneDoesNotLinkAndSavedSelectionIsIgnoredAfterLogin() {
        val input = JSONObject().put("operation", "directory")
            .put("rows", JSONArray(listOf(first.json(), second.json(), owner.json())))
            .put("selected", second.json())
        check(rows(input).single { it.me }.id == 2L)
        input.put("signedIn", true).put("owner", owner.json())
        val initial = rows(input)
        check(initial.size == 3 && initial.single { it.me }.id == null)
        input.put("facts", JSONArray("""[{"id":1,"name":"Rocket","kart":"7","best":"30.210","heat":11,"time":3600}]"""))
        input.put("raceRecords", JSONArray().put("""[{"position":1,"participant":"Rocket","personId":$member,
            "score":"30.210","kart":"7","date":"1970-01-01T00:00:00Z"}]"""))
        val merged = rows(input)
        val linked = merged.single { it.favorite }
        check(merged.size == 2 && linked.id == 1L && linked.person == member && linked.me && linked.best == 30210)
        val request = JSONObject().put("operation", "filter").put("rows", JSONArray(merged.map { it.json() }))
        check(JSONArray(club.directory(request.put("query", member))).getInt(0) == 0)
        check(JSONArray(club.directory(request.put("query", "driver"))).length() == 2)
    }

    @Test fun candidatePlanRequiresLapEvidenceForOtherTimes() {
        val input = JSONObject().put("operation", "candidates").put("start", 3600).put("title", "Final")
            .put("heats", JSONArray("""[{"id":1,"date":"01.01.1970","time":"04:00","name":"Final"},
                {"id":2,"date":"01.01.1970","time":"03:00","name":"Final"}]"""))
        check(JSONObject(club.directory(input)).getJSONArray("matches").length() == 1)
        val matches = JSONObject(club.directory(input.put("wide", true))).getJSONArray("matches")
        check(matches.length() == 2 && !matches.getJSONObject(1).getBoolean("aligned"))
    }
}
