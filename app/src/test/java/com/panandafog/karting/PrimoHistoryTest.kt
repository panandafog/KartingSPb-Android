package com.panandafog.karting

import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Test

class PrimoHistoryTest {
    private val storage = object : PrimoStorage {
        override fun read(): JSONObject? = null
        override fun write(data: JSONObject?) { check(data == null) }
    }

    private fun session(handler: (Request) -> String): PrimoSession {
        val builder = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                "/gokarts/login.php", "/gokarts/app/login.php" -> "start"
                "/gokarts/functions/request_login.php" -> {
                    check(request.url.host == "www.apex-timing.com" || request.url.host == "app.primokarting.ru")
                    "ok"
                }
                "/gokarts/results.php" -> "var results_config = {\nmember_log_id: 8,\ncount: 20\n};"
                else -> handler(request)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }
        return PrimoSession(storage, builder).apply { signIn("pilot", "fixture", false) }
    }

    @Test fun historyKeepsCursorAndConfirmsLatestAgainstFirstRaceOnly() {
        val client = session { request ->
            check(request.url.host == "www.apex-timing.com")
            val table = """<table class="ranking_table member_results" data-result_number="30" data-last_result="10">
                <tr data-session_id="54"><td class="race">Heat</td><td class="rank">2</td><td class="value">30.015</td></tr></table>"""
            JSONObject().put("html", table).toString()
        }
        val html = "var member_config = {\nmember_id: 8,\nown_profile: true,\nuse_members_results: true,\ncount: 10\n};"
        val profile = cabinet("profile", JSONObject().put("memberID", "8").put("html", html).put("own", true))
            .put("lastRank", "2").put("lastBestLap", 30015)
        val page = client.history(profile, 1)
        check(page.latest?.id == "54" && page.next == 11)
        check(client.history(profile, 11).next == null)
        check(client.history(profile.put("lastRank", "3"), 1).latest == null)
    }

    @Test fun mobileRetriesOnceAndUsesOnlyIdsPublishedInTheRoster() {
        var calls = 0
        val client = session { request ->
            check(request.url.host == "app.primokarting.ru")
            val form = request.body as FormBody
            val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
            check(fields["session_id"] == "55")
            when (++calls) {
                1 -> "not_log"
                2 -> """<div class="row" data-member="8" data-result="42"><div class="name">Racer</div></div>"""
                3 -> {
                    check(fields["member_id"] == "" && fields["result_id"] == "42")
                    "[]"
                }
                4 -> {
                    check(fields["member_id"] == "8" && fields["result_id"] == "")
                    """[{"lap":2,"sector_1_millisecond":11111},{"lap":1,"time_millisecond":30456}]"""
                }
                else -> error("Excess request")
            }
        }
        val driver = checkNotNull(client.laps("55", client.roster("55").single()))
        check(driver.laps.map { it.milliseconds } == listOf(30456, 0))
        check(driver.laps.last().sectors.first() == 11111 && !driver.laps.last().counted)
        check(driver.count == 1 && driver.details.bestNumber == driver.laps.first().number)
        check(chartLines(listOf(driver), false, sector = 0).single().values[driver.laps.last().number] == 11111)
        check(chartLines(listOf(driver), false).single().values.size == 1)
    }

    @Test fun progressKeepsUndatedRunsInAllTimeView() {
        val client = session {
            """var graphic_data = {"3":{"8":[{"session_id":"11","date":"Dec. 7, 2026 20:15","time_millisecond":28222},
             {"session_id":"12","time_millisecond":29001}]}};"""
        }
        val runs = client.progress().single().runs
        check(Club.PRIMO.progress(runs, "all", null).points.size == 2)
        check(Club.PRIMO.progress(runs, "month", null).points.single().ms == 28222)
    }
}
