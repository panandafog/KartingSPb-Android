package com.panandafog.karting

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class BoxProfile(val name: String, val alias: String?, val races: Int?, val best: String?, val personId: String)
class Rejected(val status: Int? = null) : IOException()

internal class ActivityBox(catalog: JSONObject, private val request: (JSONObject) -> String = ::sendRequest) {
    constructor(context: Context) : this(context.assets.open("ActivityBoxVenues.json").bufferedReader().use { JSONObject(it.readText()) })
    val clubs = Club.entries.filter { it.usesBox }.map { BoxClub(it.key, it.title, catalog.getJSONObject(it.key)) }

    fun login(club: BoxClub, qr: License): BoxSession {
        require(qr.venue == club.venue)
        return confirm(club, qr.code)
    }

    private fun confirm(club: BoxClub, code: String, previous: BoxSession? = null): BoxSession {
        val session = start(club)
        val response = request(club.step("login", session.data, code = code))
        return BoxSession(club, club.step("confirm", session.data, response, code = code, previous = previous?.data))
    }

    // A GET may renew once. A failed login, forbidden route or transport error never replays credentials.
    fun <T> withRenewal(current: BoxSession, fetch: (BoxSession) -> T): Pair<BoxSession, T> {
        return try {
            current to fetch(current)
        } catch (e: Rejected) {
            val code = current.code
            if (code == null || !ProviderRequests(current.club.key).failure(e.status, authenticated = true).renew) throw e
            val renewed = confirm(current.club, code, current)
            renewed to fetch(renewed)
        }
    }

    fun start(club: BoxClub): BoxSession {
        require(club in clubs)
        val guest = request(club.step("connect"))
        val catalogue = request(club.step("catalogue", guest = guest))
        val session = BoxSession(club, club.step("routes", response = catalogue, guest = guest))
        val device = request(club.step("device", session.data))
        return BoxSession(club, club.step("register", session.data, device))
    }

    private fun BoxSession.withRoute(route: String): BoxSession {
        if (has(route)) return this
        val catalogue = request(club.step("catalogue", data))
        return BoxSession(club, club.step("routes", data, catalogue))
    }

    private fun BoxSession.read(action: String, race: String? = null) =
        request(club.step("read", data, action = action, race = race))

    fun liveEndpoint(session: BoxSession): LiveEndpoint {
        val raw = session.withRoute("livetiming.settings").read("livetiming.settings")
        return LiveEndpoint.parse(raw, session.club.key, session.club.venue)
    }

    fun history(session: BoxSession): List<PersonalRace> {
        val raw = session.withRoute("activity-history.list").read("activity-history.list")
        return PersonalResults.history(session.club.key, raw)
    }

    fun results(session: BoxSession, race: PersonalRace): List<Driver> {
        val current = session.withRoute("racestatistics.session")
        fun fetch(route: String): String? {
            if (!current.has(route)) return null
            return try {
                current.read(route, race.id)
            } catch (e: Rejected) {
                throw e
            } catch (_: IOException) { null }
        }
        return PersonalResults.drivers(current.club.key, race, fetch("racestatistics.session"),
            fetch("activity-history.details"), fetch("racestatistics.laps"))
    }

    fun profile(session: BoxSession): BoxProfile {
        val data = session.club.step("profile", response = session.read("profile"))
        return BoxProfile(data.getString("name"), data.value("alias"), data.optInt("races", -1).takeIf { it >= 0 },
            data.value("best"), data.getString("personId"))
    }
}

private fun sendRequest(call: JSONObject): String {
    val connection = URL(call.getString("url")).openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 12_000
        connection.readTimeout = 15_000
        connection.requestMethod = call.getString("method")
        val headers = call.getJSONObject("headers")
        for (key in headers.keys()) connection.setRequestProperty(key, headers.getString(key))
        call.value("body")?.let { body ->
            connection.doOutput = true
            connection.outputStream.use { it.write(body.encodeToByteArray()) }
        }
        val status = connection.responseCode
        if (status == 401 || status == 403 || (call.has("body") && status == 400)) throw Rejected(status)
        if (status !in 200..299) throw IOException()
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally { connection.disconnect() }
}
