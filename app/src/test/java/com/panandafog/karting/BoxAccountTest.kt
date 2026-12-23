package com.panandafog.karting

import org.json.JSONObject
import org.junit.Test
import java.io.IOException
import java.net.URI

class BoxAccountTest {
    private val config = JSONObject().apply {
        for (key in listOf("premium", "narvskaya", "revo", "pulkovo")) {
            put(key, JSONObject().put("venue", key).put("server", "backend.sms-timing.com").put("message", "a+b"))
        }
    }

    private val catalogue = """
        {"version":"1","features":[
         {"name":"device","actions":[{"name":"token","method":"GET","url":"api/device/{clientKey}"}]},
         {"name":"login","actions":[{"name":"basicLogin","method":"POST","url":"api/login/{clientKey}"}]},
         {"name":"person","actions":[{"name":"profile","method":"GET","url":"api/profile/{clientKey}"}]}]}
    """
    private var logins = 0
    private var accepted = true
    private val api = ActivityBox(config) { call ->
        val url = URI(call.getString("url"))
        when (url.path) {
            "/api/connectioninfo/encrypted" -> {
                check(url.rawQuery.contains("message=a%2Bb"))
                """{"ServiceAddress":"mobile-api1.sms-timing.com","AccessToken":"fixture","ClientKey":"premium"}"""
            }
            "/api/features/version/premium" -> catalogue
            "/api/device/premium" -> {
                check(url.query.contains("os=2&kind=1"))
                "\"device\""
            }
            "/api/login/premium" -> {
                logins++
                check(call.getString("method") == "POST")
                check(call.getJSONObject("headers").getString("X-Fast-DeviceToken") == "device")
                check(JSONObject(call.getString("body")).getString("userInput") == "sample11")
                """{"loggedIn":$accepted,"tag":"test0001"}"""
            }
            "/api/profile/premium" -> """{"personId":63000000000000001,"name":"Lee Test","firstName":"Lee","alias":"R","finishedRaces":7}"""
            else -> error("Unexpected call")
        }
    }
    private val club = api.clubs.first { it.key == "premium" }
    private val qr = checkNotNull(License.parse("KartingSPb:login:1:premium:SAMPLE11", club.key))

    @Test fun loginRestoreAndClubIsolation() {
        val other = api.clubs.first { it.key == "revo" }
        check(runCatching { api.login(other, qr) }.isFailure && logins == 0)
        val session = api.login(club, qr)
        val restored = BoxSession.restore(club, JSONObject(session.data.toString()))
        check(restored.code == qr.code)
        check(restored.license == """https://smstim.in?["premium","test0001"]""")
        check(restored.transfer == "KartingSPb:login:1:premium:sample11")
        check(runCatching { BoxSession.restore(other, session.data) }.isFailure)
        val profile = api.profile(restored)
        check(profile.personId == "63000000000000001" && profile.name == "Lee Test" && profile.races == 7)
        check(logins == 1)
    }

    @Test fun readLegacySession() {
        val saved = JSONObject("""{"host":"mobile-api1.sms-timing.com","version":"1","access":"fixture","device":"device",
            "person.profile":"api/profile/premium","code":"sample11","tag":"test0001"}""")
        val session = BoxSession.restore(club, saved)
        check(api.profile(session).alias == "R")
        check(session.code == qr.code && session.license != null && logins == 0)
        check(runCatching { BoxSession.restore(api.clubs.first { it.key == "revo" }, saved) }.isFailure)
    }

    @Test fun renewOnceOnlyAfterUnauthorized() {
        val session = api.login(club, qr)
        for (failure in listOf(Rejected(403), IOException())) {
            check(runCatching { api.withRenewal<Unit>(session) { throw failure } }.exceptionOrNull() === failure)
        }
        check(logins == 1)
        val (fresh, result) = api.withRenewal(session) {
            if (it === session) throw Rejected(401)
            api.profile(it)
        }
        check(fresh.data.getString("authorizationID") == session.data.getString("authorizationID"))
        check(fresh.data.getString("tokenGeneration") != session.data.getString("tokenGeneration"))
        check(fresh !== session && result.races == 7 && logins == 2)
        check(runCatching { api.withRenewal<Unit>(fresh) { throw Rejected(401) } }.isFailure && logins == 3)
        accepted = false
        check(runCatching { api.withRenewal<Unit>(fresh) { throw Rejected(401) } }.exceptionOrNull() is Rejected)
        check(logins == 4)
    }
}
