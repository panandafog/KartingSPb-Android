package com.panandafog.karting

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrimoStorageTest {
    @Test fun primoHistoryOnDevice() {
        val markup = """<div class="row" data-member="8" data-result="42"><div class="name">Racer</div></div>"""
        val response = personal("roster", JSONObject().put("session", "4").put("responseText", markup))
        val driver = response.getJSONArray("rows").getJSONObject(0)
        check(driver.getString("resultID") == "42")
        val payload = """[{"lap":2,"time_millisecond":29987,"sector_1_millisecond":9800}]"""
        val lap = personal("laps", JSONObject().put("driver", driver).put("responseText", payload))
        check(Archive.decodeDrivers(lap.getJSONArray("rows").toString()).single().laps.single().sectors.first() == 9800)
        val chart = """var graphic_data = {"1":{"7":[{"date":"Dec. 7, 2026 20:15","time_millisecond":30012}]}};"""
        val series = personal("progress", JSONObject().put("responseText", chart)).getJSONArray("series")
        val trend = PrimoTrend(series.getJSONObject(0))
        check(Club.PRIMO.progress(trend.runs, "month", null).points.single().ms == 30012)
    }

    @Test fun liveDriverOnDevice() {
        TimingStream("primo", false).use { stream ->
            val grid = """grid||<tr><th data-type="dr">Name</th><th data-type="lap">Laps</th></tr><tr data-id="r9" data-pos="1"><td>Test</td><td data-id="l">2</td></tr>"""
            val board = requireNotNull(stream.apply("init|r\n" + grid))
            val target = PrimoLiveTarget(board, board.rows.single())
            check(target.route(30).getString("laps") == "D#-30#D9.L")
            val result = target.decode("D9.L2#9600|0|9900|29870", "D9.INF#<info id='9' center='51' member='75'/>")
            check(result.driver.laps.single().sectors == listOf(9600, null, 9900))
            check(result.member == "75")
            check(target.current(stream.apply("l||3"))?.laps == 3)
            check(target.current(stream.apply("init|r\n" + grid)) == null)
        }
    }

    @Test fun publishedProfileOnDevice() {
        val page = JSONObject("""{"rows":[{"name":"Blue","rank":1,"time":"28.111","linkedMemberID":"12"}],"total":1,"memberFound":true}""")
        check(PrimoRecognition.published(page, "Blue") == "12")
        val driver = Driver("2", "Blue", "4", "30.001", null, null, null, emptyList())
        val profile = JSONObject("""{"nickname":"Blue","lastBestLap":30001,"lastRank":"2","lastLaps":[]}""")
        check(PrimoRecognition.confirms(driver, profile))
        check(!PrimoRecognition.confirms(driver.copy(best = "30.002"), profile))
    }

    @Test fun encryptedAccountRoundTripAndClubIsolation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        fun file(scope: String) = EncryptedSessionFile(app, "primo-fixture", "karting.fixture", scope)
        val store = file("primo")
        try {
            val value = JSONObject().put("marker", "private-fixture").put("memberID", "11")
            store.save(value)
            check(store.exists())
            check(!app.noBackupFilesDir.resolve("primo-fixture").readBytes().decodeToString().contains("private-fixture"))
            check(file("primo").load().getString("memberID") == "11")
            check(runCatching { file("other").load() }.isFailure)
            val config = cabinet("ranking", JSONObject().put("html", "var results_config = {\nmember_log_id: 11,\ncount: 20\n};"))
            check(config.getString("memberID") == "11")
        } finally {
            store.remove()
        }
        check(!store.exists())
    }
}
