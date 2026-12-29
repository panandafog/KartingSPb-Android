package com.panandafog.karting

import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class PrimoCabinetTest {
    @Test fun snapshotRequiresAnActiveVerifiedAccountAndEndsAtSignOut() = runBlocking {
        val storage = object : PrimoStorage {
            override fun read() = JSONObject().put("memberID", "8")
                .put("cookies", JSONArray().put("test=fixture; Path=/gokarts/; Secure; HttpOnly"))
            override fun write(data: JSONObject?) = Unit
        }
        var validations = 0
        val session = PrimoSession(storage, OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.encodedPath == "/gokarts/results.php")
            validations++
            val page = "var results_config = {\nmember_log_id: 8,\ncount: 20\n};"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(page.toResponseBody()).build()
        })
        check(runCatching { session.cabinetCookies() }.exceptionOrNull() is PrimoExpired)
        session.restore()
        check(session.cabinetCookies().single().name == "test")
        session.signOut()
        check(runCatching { session.cabinetCookies() }.exceptionOrNull() is PrimoExpired)
        check(validations == 2)
    }

    @Test fun onlyCabinetDocumentsAndFirstPartyResourcesAreAccepted() {
        check(cabinetPath(PRIMO_HOME, true) == "/gokarts/leaderboards.php")
        check(cabinetPath("$PRIMO_ORIGIN:443/gokarts/member.php?center=51", true) == "/gokarts/member.php")
        val script = "$PRIMO_ORIGIN/gokarts/v4.70/javascript/javascript_results.js"
        check(cabinetPath(script, true) == null && cabinetPath(script, false) != null)
        for (blocked in listOf(
            "http://www.apex-timing.com/gokarts/results.php", "https://app.primokarting.ru/gokarts/member.php",
            "https://www.apex-timing.com.example.org/gokarts/results.php",
            "https://user@www.apex-timing.com/gokarts/member.php", "$PRIMO_ORIGIN:8443/gokarts/member.php",
            "file:///gokarts/leaderboards.php", "javascript:void(0)", "$PRIMO_ORIGIN/gokarts/../other.php",
            "$PRIMO_ORIGIN/gokarts/%2e%2e/other.php", "$PRIMO_ORIGIN/gokarts/login.php?center=51",
            "$PRIMO_ORIGIN/gokarts/functions/request_login.php", "$PRIMO_ORIGIN/gokarts/logout.php"
        )) check(cabinetPath(blocked, false) == null)
    }

    @Test fun webSessionCopyOnlyAppliesToCabinetAndNeverInheritsPersistence() {
        val url = PRIMO_HOME.toHttpUrl()
        val cookie = Cookie.Builder().name("example").value("synthetic").domain("apex-timing.com")
            .path("/gokarts/").httpOnly().expiresAt(System.currentTimeMillis() + 600_000).build()
        val snapshot = checkNotNull(Cookie.parse(url, checkNotNull(cookie.cabinetHeader())))
        check(!snapshot.persistent && snapshot.secure && snapshot.httpOnly && snapshot.hostOnly)
        check(snapshot.matches(url) && !snapshot.matches("https://cdn.apex-timing.com/gokarts/photo.php".toHttpUrl()))
        check(cookie.persistent)
        fun other(domain: String, path: String, age: Long = Long.MAX_VALUE) =
            Cookie.Builder().name("fixture").value("test").domain(domain).path(path).expiresAt(age).build()
        check(other("app.primokarting.ru", "/").cabinetHeader() == null)
        check(other("www.apex-timing.com", "/other").cabinetHeader() == null)
        check(other("www.apex-timing.com", "/", 1).cabinetHeader() == null)
    }

    @Test fun requestShapeNeverIncludesValuesOrSensitiveKeys() {
        val log = PrimoCabinetLog()
        log.request("$PRIMO_HOME&search=private&email=private&token=private&qr=private", "GET", true)
        log.message("""{"kind":"XHR","path":"/gokarts/functions/request_results.php","method":"POST",
            "query":["period","password","PHPSESSID","accessToken","cookie","email","phone","qrPayload","secret"],
            "fields":["track","count","track","bad=private","authorization","private\nname"],
            "response":["lap","pin","passcode","qr","login"],"status":200,"ms":42,"body":"private"}""")
        log.message("""{"kind":"Fetch","method":"GET","path":"/gokarts/member.php","ms":17}""")
        log.request("https://invalid.example/gokarts/member.php", "GET", false)
        log.message("""{"kind":"XHR","path":"/gokarts/member.php?login=private"}""")
        log.message("""{"kind":"private","path":"/gokarts/member.php"}""")
        log.message("not JSON")
        val report = log.report()
        check(report.lines().drop(2) == listOf(
            "1. Page · GET · /gokarts/leaderboards.php · query [center, search]",
            "2. XHR · POST · /gokarts/functions/request_results.php · HTTP 200 · 42 ms · query [period] · form [count, track] · json [lap]",
            "3. Fetch · GET · /gokarts/member.php · 17 ms"))
    }

    @Test fun basicWebViewFallbackIsBoundedAndRedactsTheSameNames() {
        val log = PrimoCabinetLog()
        repeat(165) { log.request("$PRIMO_HOME&%74oken=private&kart=secret", "GET", false) }
        val report = log.report()
        check(report.lines().size == 162 && report.contains("Events: 165 · showing last 160"))
        check(report.lines()[2] == "6. Request · GET · /gokarts/leaderboards.php · query [center, kart]")
        check(!report.contains("secret") && !report.contains("private"))
    }
}
