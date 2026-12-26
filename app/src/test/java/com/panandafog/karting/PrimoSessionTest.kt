package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Test
import java.io.IOException

class PrimoSessionTest {
    private class Fixture : PrimoStorage {
        var saved: String? = null
        var logins = 0
        var requests = 0
        var mode = "ready"
        var member = "8"
        override fun read() = saved?.let { JSONObject(it) }
        override fun write(data: JSONObject?) { saved = data?.toString() }

        fun session() = PrimoSession(this, OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.pathSegments.last()
            check(request.url.host == "www.apex-timing.com")
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            val content = when (path) {
                "login.php" -> "start"
                "request_login.php" -> { logins++; "ok" }
                "results.php" -> {
                    if (mode == "offline") throw IOException()
                    "var results_config = {\nmember_log_id: $member,\ncount: 20\n};"
                }
                "member.php" -> "var member_config = {\nmember_id: $member,\nown_profile: true\n};"
                "member_dashboard.php" -> "<html></html>"
                "request_results.php" -> {
                    requests++
                    if (mode == "expired" || requests == 1) "not_log" else {
                        val html = """<table class="ranking_table" data-result_number="9" data-last_rank="1">
                        <tr><td class="rank">1</td><td class="pseudo">A</td><td class="value">23.012</td></tr></table>"""
                        JSONObject().put("html", html).toString()
                    }
                }
                else -> error("Unexpected route")
            }
            response.body(content.toResponseBody()).build()
        })
    }

    private val query = JSONObject().put("kart", "0").put("track", "0").put("period", "0")
        .put("gender", "0;0").put("search", "")

    @Test fun eachOpeningReplacesThePreviewAndRejectsLateResponses() = runBlocking {
        val card = PrimoCardState()
        fun fixture(value: String) = JSONObject().put("qrPayload", value)
        card.load { fixture("preview") }
        check(card.payload == "preview")
        card.open()
        check(card.loading && card.payload == null)
        card.load { fixture("fresh") }
        check(card.payload == "fresh" && !card.loading)
        card.close()
        card.open()
        check(card.loading && card.payload == null)
        card.load { throw IOException() }
        check(card.failed && card.payload == null)
        card.refresh()
        card.load { fixture("") }
        check(card.failed && card.payload == null)
        card.refresh()
        card.load {
            card.refresh()
            card.load { fixture("latest") }
            fixture("late")
        }
        check(card.payload == "latest" && !card.failed)
    }

    @Test fun rememberedSessionRenewsOnceAndClearsOnLogout() {
        val server = Fixture()
        server.session().signIn("pilot", "fixture", true)
        val session = server.session()
        check(session.restore() != null && server.logins == 1)
        val page = session.page(query, 1)
        check(page.getInt("nextStart") == 2 && page.getJSONArray("rows").length() == 1)
        check(server.logins == 2 && server.requests == 2)
        check(session.profile().getJSONArray("lastLaps").length() == 0)
        check(!session.card().has("qrPayload"))
        session.signOut()
        check(server.saved == null && session.ranking == null)
    }

    @Test fun networkErrorPreservesLoginButIdentityChangeRejectsIt() {
        val server = Fixture()
        server.session().signIn("pilot", "fixture", true)
        server.mode = "offline"
        check(runCatching { server.session().restore() }.exceptionOrNull() is IOException)
        check(server.saved != null && server.logins == 1)
        server.mode = "ready"
        server.member = "19"
        check(runCatching { server.session().restore() }.exceptionOrNull() is PrimoDenied)
        check(server.saved == null)
    }

    @Test fun temporarySignInStaysInMemoryAndRetryIsBounded() {
        val server = Fixture()
        server.mode = "expired"
        val session = server.session()
        session.signIn("pilot", "fixture", false)
        check(runCatching { session.page(query, 1) }.exceptionOrNull() is PrimoExpired)
        check(server.logins == 2 && server.requests == 2)
        check(server.saved == null && server.session().restore() == null)
    }

    @Test fun portraitCannotSendCookiesToOtherHosts() {
        val session = Fixture().session()
        session.signIn("pilot", "fixture", false)
        check(runCatching { session.photo("https://example.org/gokarts/image") }.exceptionOrNull() is IOException)
    }
}
