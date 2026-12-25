package com.panandafog.karting

import org.json.JSONObject
import org.junit.Test

class PrimoRecognitionTest {
    @Test fun archiveAndChartUseDifferentIds() {
        val html = """<h3><a href="/en/results/primo-karting/18">Race</a></h3>
            <p class="session-sub">Track — <time datetime="2026-12-07T16:10:00.000Z"></time></p>
            <div><table><tr><th>Pos.</th><th>Driver</th><th>Kart</th><th>Best lap</th></tr>
            <tr><td>1</td><td>Blue</td><td>4</td><td>30.001</td></tr></table></div>"""
        val response = NativeArchive.parse(html.encodeToByteArray(), 0, "primo", 0, false)!!
        val data = JSONObject(response.decodeToString()).getJSONArray("races").getJSONObject(0)
        val race = Race(data.getLong("id"), "Race", "", "", 1, primo = data.getJSONObject("primo"))
        check(primoMatches(listOf(race), "luE") == listOf(race))
        check(primoMatches(listOf(race), "").isEmpty())
        check(primoMatches(listOf(race), "Red").isEmpty())
        val chart = """var graphic_data={"1":{"7":[{"date":"Dec. 7, 2026 20:15","session_id":"83","time_millisecond":30001}]}};"""
        val trends = personal("progress", JSONObject().put("responseText", chart)).getJSONArray("series").objects().map(::PrimoTrend)
        check(PrimoRecognition.candidates(listOf(race), "blue", trends) == mapOf(18L to "83"))
        val entry = PrimoStanding(JSONObject("""{"name":"Blue","rank":"1","isMe":true,"bestLap":"30.001","linkedMemberID":"13"}"""))
        val members = PrimoRecognition.members(race, "13", listOf(entry))
        val driver = Driver("1", "Blue", "4", "30.001", null, null, null, emptyList())
        check(PrimoRecognition.member(race, members, driver) == "13")
        check(PrimoRecognition.member(race, members, driver.copy(kart = "8")) == null)
        check(PrimoRecognition.members(race, "14", listOf(entry)).isEmpty())
    }

    @Test fun partialClassificationOnlySearchesUnidentifiedUniqueRows() {
        val known = Driver("1", "Blue", "4", "30.001", null, null, null, emptyList())
        val missing = known.copy(position = "2", name = "Orange")
        val verified = mapOf("1" to "13")
        val drivers = listOf(known, missing)
        check(PrimoRecognition.searchable(drivers, verified) == setOf("2"))
        check(PrimoRecognition.searchable(drivers + missing.copy(position = "3", name = " ORANGE "), verified).isEmpty())
        check(PrimoRecognition.searchable(drivers + missing.copy(name = "Red"), verified).isEmpty())
    }

    @Test fun nameAloneDoesNotOpenProfile() {
        val row = """{"name":"Blue","rank":1,"time":"28.111","linkedMemberID":"12"}"""
        val page = JSONObject("""{"rows":[$row],"total":1,"memberFound":true}""")
        check(PrimoRecognition.published(page, "BLUE") == "12")
        page.getJSONArray("rows").put(JSONObject(row))
        check(PrimoRecognition.published(page, "Blue") == null)
        val profile = JSONObject("""{"nickname":"Blue","lastBestLap":30001,"lastRank":"2","lastLaps":[]}""")
        val driver = Driver("2", "Blue", "4", "30.001", null, null, null, emptyList())
        check(PrimoRecognition.confirms(driver, profile))
        check(!PrimoRecognition.confirms(driver.copy(position = "1"), profile))
    }
}
