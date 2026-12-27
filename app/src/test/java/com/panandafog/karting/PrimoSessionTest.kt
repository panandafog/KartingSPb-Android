package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.IOException

class PrimoSessionTest {
    private class Fixture : PrimoStorage {
        var saved: String? = null
        var logins = 0
        var requests = 0
        var photos = 0
        var profiles = 0
        var writes = 0
        var failWrites = false
        var mode = "ready"
        var member = "8"
        var nextMember: String? = null
        override fun read() = saved?.let { JSONObject(it) }
        override fun write(data: JSONObject?) {
            writes++
            if (failWrites) throw IOException("storage unavailable")
            saved = data?.toString()
        }

        fun session() = PrimoSession(this, OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.pathSegments.last()
            check(request.url.host == "www.apex-timing.com")
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            val content = when (path) {
                "login.php" -> "start"
                "request_login.php" -> {
                    logins++
                    if (mode == "login-outage") response.code(503)
                    if (mode == "maintenance") "<h1>Service Unavailable</h1>" else "ok"
                }
                "results.php" -> {
                    if (mode == "offline") throw IOException()
                    val id = nextMember ?: member
                    nextMember = null
                    "var results_config = {\nmember_log_id: $id,\ncount: 20\n};"
                }
                "photo.php" -> {
                    photos++
                    when (mode) {
                        "expired" -> response.code(401)
                        "redirect" -> if (photos == 1) response.code(302).header("Location", "/gokarts/login.php")
                        "unrelated" -> response.code(302).header("Location", "https://example.org/gokarts/login.php")
                        "offline" -> response.code(503)
                    }
                    return@addInterceptor response.body("photo".toResponseBody("image/png".toMediaType())).build()
                }
                "member.php" -> {
                    profiles++
                    when (mode) {
                        "brief" -> if (profiles == 1) response.code(503)
                        "limited" -> response.code(429)
                        "backoff" -> response.code(503).header("Retry-After", "90")
                    }
                    "var member_config = {\nmember_id: $member,\nown_profile: true\n};"
                }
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

    @Test fun rememberedSessionRenewsOnceAndClearsOnLogout() = runBlocking {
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

    @Test fun maintenanceDuringAutomaticLoginPreservesCredentials() = runBlocking {
        val server = Fixture()
        server.session().signIn("pilot", "fixture", true)
        val before = checkNotNull(server.saved)
        val current = server.session()
        for (mode in listOf("login-outage", "maintenance")) {
            server.nextMember = "19"
            server.mode = mode
            val error = runCatching { current.restore() }.exceptionOrNull()
            check(error is IOException && error !is PrimoDenied)
            check(server.saved == before && current.ranking == null)
        }
        server.mode = "ready"
        check(current.restore()?.getString("memberID") == "8")
    }

    @Test fun profileRetriesOneTransientReadButNeitherThrottlingNorLoginPosts() = runBlocking {
        val server = Fixture()
        val session = server.session()
        session.signIn("pilot", "fixture", true)
        server.mode = "brief"
        session.profile()
        check(server.profiles == 2 && server.logins == 1)
        for (mode in listOf("limited", "backoff")) {
            server.mode = mode
            check(runCatching { session.profile() }.exceptionOrNull() is ProviderReadFailure)
        }
        check(server.profiles == 4 && server.saved != null)
        server.mode = "login-outage"
        check(runCatching { session.signIn("pilot", "fixture", true) }.exceptionOrNull() is ProviderReadFailure)
        check(server.logins == 2 && server.saved != null)
    }

    @Test fun networkErrorPreservesLoginButIdentityChangeRejectsIt() = runBlocking {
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

    @Test fun temporarySignInStaysInMemoryAndRetryIsBounded() = runBlocking {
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

    @Test fun rotatedCookiesAreRetriedAfterAStorageOutageWithoutBlockingReads() = runBlocking {
        val server = Fixture()
        server.session().signIn("pilot", "fixture", true)
        val session = server.session()
        val expired = JSONArray().put("session=old; Max-Age=0; Path=/gokarts/; Secure")
        server.saved = requireNotNull(server.read()).put("cookies", expired).toString()
        server.failWrites = true
        check(session.restore() != null && server.writes == 2)
        server.failWrites = false
        session.profile()
        check(server.writes == 3 && server.read()?.getJSONArray("cookies")?.length() == 0)
        session.profile()
        session.card()
        check(server.writes == 3 && server.logins == 1)
    }

    @Test fun explicitSignInStillReportsFailedStorageAndDoesNotReplaceTheMember() {
        val server = Fixture()
        val session = server.session()
        session.signIn("pilot", "fixture", true)
        server.member = "19"
        server.failWrites = true
        check(runCatching { session.signIn("other", "fixture", true) }.exceptionOrNull() is IOException)
        check(session.ranking?.getString("memberID") == "8" && server.read()?.getString("memberID") == "8")
    }

    @Test fun restoreChecksTheSavedIdentityBeforeUsingAnotherMembersCookie() = runBlocking {
        val server = Fixture()
        server.session().signIn("pilot", "fixture", true)
        server.nextMember = "19"
        check(server.session().restore()?.getString("memberID") == "8")
        check(server.logins == 2 && server.saved != null)
    }

    @Test fun portraitRenewsOnlyOnSessionExpiryAndOnlyOnce() {
        val photo = "https://www.apex-timing.com/gokarts/photo.php"
        val server = Fixture()
        val session = server.session()
        session.signIn("pilot", "fixture", true)
        server.mode = "redirect"
        check(session.photo(photo).decodeToString() == "photo")
        check(server.photos == 2 && server.logins == 2)
        for (mode in listOf("offline", "unrelated")) {
            server.mode = mode
            check(runCatching { session.photo(photo) }.exceptionOrNull() is IOException)
            check(server.logins == 2)
        }
        server.mode = "expired"
        check(runCatching { session.photo(photo) }.exceptionOrNull() is PrimoExpired)
        check(server.photos == 6 && server.logins == 3 && server.saved != null)
    }
}
