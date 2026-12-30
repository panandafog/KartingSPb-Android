package com.panandafog.karting

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class Rejected(val status: Int? = null, val invalidCode: Boolean = status == null) : IOException()
internal class RateLimited : IOException()

internal class EmailChallenge(val session: BoxSession, val email: String)

internal class ActivityBox(catalog: JSONObject, private val request: (JSONObject) -> String = ::sendRequest) {
    constructor(context: Context) : this(context.assets.open("ActivityBoxVenues.json").bufferedReader().use { JSONObject(it.readText()) })
    val clubs = Club.entries.filter { it.usesBox }.map { BoxClub(it.key, it.title, catalog.getJSONObject(it.key)) }

    fun login(club: BoxClub, qr: License): BoxSession {
        require(qr.venue == club.venue)
        return confirm(club, qr.code)
    }

    fun requestCode(club: BoxClub, email: String): EmailChallenge {
        val session = start(club)
        val response = request(club.step("email", session.data, email = email))
        club.step("sent", response = response)
        return EmailChallenge(session, email)
    }

    fun confirmEmail(club: BoxClub, challenge: EmailChallenge, code: String): BoxSession {
        require(challenge.session.club == club)
        return confirm(club, code.trim().lowercase(), challenge = challenge)
    }

    private fun confirm(club: BoxClub, code: String, previous: BoxSession? = null,
                        challenge: EmailChallenge? = null): BoxSession {
        val session = challenge?.session ?: start(club)
        val response = try {
            request(club.step("login", session.data, code = code))
        } catch (error: Rejected) {
            // A forbidden profile or an unavailable catalogue is not a rejected sign-in.
            if (error.status == 401) throw Rejected(401, invalidCode = true)
            throw error
        }
        return BoxSession(club, club.step("confirm", session.data, response, code = code,
            previous = previous?.data, email = challenge?.email), code)
    }

    fun signInSaved(club: BoxClub, saved: SavedBoxLogin, input: String = saved.code): BoxSession {
        require(saved.venue == club.venue && input.isNotBlank())
        return confirmEmail(club, EmailChallenge(start(club), saved.email), input)
    }

    // A read may renew once. A failed login, forbidden route or transport error never replays credentials.
    suspend fun <T> withRenewal(
        current: BoxSession,
        retryRead: Boolean = false,
        checkSession: () -> Unit = {},
        onRenewed: suspend (BoxSession) -> Unit = {},
        fetch: (BoxSession) -> T
    ): Pair<BoxSession, T> {
        val provider = ProviderRequests(current.club.key)
        suspend fun read(): T {
            checkSession()
            return withContext(Dispatchers.IO) { fetch(current) }
        }
        val renewed = try {
            return current to if (retryRead) provider.readWithRetry { read() } else read()
        } catch (e: Rejected) {
            val code = current.code
            if (code == null || !provider.failure(e.status, authenticated = true).renew) throw e
            checkSession()
            withContext(Dispatchers.IO) { confirm(current.club, code, current) }
        }
        // A successful sign-in is independent of the second GET. Keep it even
        // if that request times out, is cancelled or cannot be parsed.
        onRenewed(renewed)
        return renewed to withContext(Dispatchers.IO) { fetch(renewed) }
    }

    internal fun guestCatalogue(club: BoxClub): BoxSession {
        require(club in clubs)
        val guest = request(club.step("connect"))
        val catalogue = request(club.step("catalogue", guest = guest))
        return BoxSession(club, club.step("routes", response = catalogue, guest = guest))
    }

    fun start(club: BoxClub): BoxSession {
        val session = guestCatalogue(club)
        val device = request(club.step("device", session.data))
        return BoxSession(club, club.step("register", session.data, device))
    }

    private fun BoxSession.withRoute(route: String): BoxSession {
        if (has(route)) return this
        val catalogue = request(club.step("catalogue", data))
        val refreshed = club.step("routes", data, catalogue).getJSONObject("session")
        // Older installations may predate the directory and image routes.
        data.put("routes", refreshed.getJSONObject("routes"))
        data.put("version", refreshed.getString("version"))
        return this
    }

    private fun BoxSession.read(action: String, race: String? = null) =
        request(club.step("read", data, action = action, race = race))

    fun liveEndpoint(session: BoxSession): LiveEndpoint {
        val raw = session.withRoute("livetiming.settings").read("livetiming.settings")
        return LiveEndpoint.parse(raw, session.club.key, session.club.venue)
    }

    fun history(session: BoxSession): List<PersonalRace> {
        val raw = rawHistory(session)
        return PersonalResults.history(session.club.key, raw)
    }

    // Search needs names, including non-starters. Request laps only when a protocol is opened.
    fun searchRoster(session: BoxSession, race: String): List<ProtocolPilot> {
        val current = session.withRoute("racestatistics.session")
        val track = Club.entries.first { it.key == current.club.key }
        return protocolRoster(track, race) { action ->
            if (current.has(action)) current.read(action, race) else null
        }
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

    fun periodRecords(session: BoxSession, days: Int, cutoff: Long = System.currentTimeMillis() / 1000): String {
        require(days == 1 || days == 7 || days == 14)
        val current = session.withRoute("ranking.settingsV2").withRoute("ranking.recordsV2")
        val settings = current.read("ranking.settingsV2")
        return request(current.club.step("ranking", current.data, settings,
            started = cutoff - days * 86400L, periodEnd = cutoff))
    }

    fun directorySettings(session: BoxSession) =
        session.withRoute("ranking.settingsV2").withRoute("ranking.recordsV2").read("ranking.settingsV2")

    fun directoryRecords(session: BoxSession, settings: String, slice: DirectorySlice, cutoff: Long): String {
        val current = session.withRoute("ranking.recordsV2")
        return request(current.club.step("ranking", current.data, settings,
            started = slice.start(cutoff), periodEnd = slice.end(cutoff), points = slice.points))
    }

    fun pilotRecords(session: BoxSession, started: Long? = null): List<String> {
        val current = session.withRoute("ranking.settingsV2").withRoute("ranking.recordsV2")
        val settings = current.read("ranking.settingsV2")
        if (started == null) return listOf(request(current.club.step("ranking", current.data, settings)))
        return (0..3).mapNotNull { order ->
            try {
                request(current.club.step("ranking", current.data, settings, started = started,
                    earlier = order % 2 == 1, points = order >= 2))
            } catch (e: Rejected) { throw e }
            catch (_: IOException) { null }
        }.ifEmpty { throw IOException("Rankings unavailable") }
    }

    fun raceRecords(session: BoxSession, start: Long, end: Long, race: String?, preceding: Boolean = false,
                    checkActive: () -> Unit = {}): List<String> {
        val current = session.withRoute("ranking.settingsV2").withRoute("ranking.recordsV2")
        val settings = current.read("ranking.settingsV2")
        val resource = if (race != null && JSONObject(settings).getJSONArray("resources").length() > 1) {
            val details = JSONObject(current.read("activity-history.details", race))
            if (details.value("id") != race) throw IOException("Unexpected race")
            details.value("resourceId") ?: throw IOException("Missing race resource")
        } else null
        val step = if (preceding) "precedingQueries" else "raceQueries"
        val calls = current.club.step(step, current.data, settings,
            started = start, periodEnd = end, action = resource).getJSONArray("calls")
        if (preceding && calls.length() > 12) return emptyList()
        return rankingResponses(calls, checkActive)
    }

    fun visitRecords(session: BoxSession, start: Long, checkActive: () -> Unit = {}): List<String> {
        val current = session.withRoute("ranking.settingsV2").withRoute("ranking.recordsV2")
        val settings = current.read("ranking.settingsV2")
        val calls = current.club.step("visitQueries", current.data, settings, started = start).getJSONArray("calls")
        // Optional history checks must not monopolize the account while photos are loading.
        if (calls.length() > 6) return emptyList()
        return rankingResponses(calls, checkActive)
    }

    private fun rankingResponses(calls: JSONArray, checkActive: () -> Unit): List<String> {
        return calls.objects().mapNotNull { call ->
            checkActive()
            try { request(call) } catch (e: Rejected) { throw e }
            catch (e: RateLimited) { throw e }
            catch (_: IOException) { null }
        }.distinct().ifEmpty { throw IOException("Rankings unavailable") }
    }

    // Three slices share one settings request and cutoff. Rotate daily to cover more than the first page.
    fun indexRecords(session: BoxSession, cutoff: Long, plan: Int): List<String> {
        val current = session.withRoute("ranking.settingsV2").withRoute("ranking.recordsV2")
        val settings = current.read("ranking.settingsV2")
        val slices = when (plan) {
            1 -> listOf(Triple(0, 4, true), Triple(4, 9, true), Triple(9, 14, true))
            2 -> listOf(Triple(0, 7, false), Triple(7, 14, false), Triple(0, 7, true))
            else -> listOf(Triple(0, 7, false), Triple(0, 7, true), Triple(7, 14, true))
        }
        return slices.map { (end, start, points) ->
            request(current.club.step("ranking", current.data, settings,
                started = cutoff - start * 86400L, periodEnd = cutoff - end * 86400L, points = points))
        }
    }

    fun rawHistory(session: BoxSession) = session.withRoute("activity-history.list").read("activity-history.list")

    fun portraitRequest(session: BoxSession, person: String): JSONObject {
        val current = session.withRoute("person.picture")
        return current.club.step("portrait", current.data, person = person)
    }

    fun portrait(call: JSONObject): ByteArray = sendBytes(call, image = true)

    fun profile(session: BoxSession): BoxProfile {
        val data = session.club.step("profile", response = session.read("profile"))
        return BoxProfile(data)
    }

    fun recoverLicense(session: BoxSession): BoxSession {
        if (session.license != null) return session
        val route = "person.hasPerson"
        return try {
            val raw = session.withRoute(route).read(route)
            val result = session.club.step("license", session.data, raw, code = session.code)
            BoxSession(session.club, result, session.code)
        } catch (_: IOException) {
            // Some clubs do not provide this optional endpoint. The signed-in profile is still valid.
            session
        }
    }

    fun hours(session: BoxSession): List<ClubDay> {
        val route = "dashboard.dataV7"
        val response = session.withRoute(route).read(route)
        val schedule = session.club.step("schedule", response = response)
        return schedule.getJSONArray("days").objects().map {
            ClubDay(it.getString("day"), it.value("value") ?: schedule.value("closed"), it.optBoolean("isCurrent"))
        }
    }

    fun membership(session: BoxSession): Boolean {
        val route = "person.hasValidMembershipsV2"
        val raw = session.withRoute(route).read(route)
        return session.club.step("membership", response = raw).getBoolean("hasMembership")
    }

    fun messages(session: BoxSession): List<InboxMessage> {
        val route = "inbox.messages"
        val raw = session.withRoute(route).read(route)
        return session.club.step("messages", response = raw).getJSONArray("messages").objects().map(::InboxMessage)
    }

    fun orders(session: BoxSession): List<ClubOrder> {
        val route = "orders.listV2"
        val raw = session.withRoute(route).read(route)
        val orders = session.club.step("orders", response = raw).getJSONArray("orders")
        return orders.objects().sortedByDescending { it.optLong("placed", Long.MIN_VALUE) }
            .map { ClubOrder(it, session.club) }
    }

    fun receipt(session: BoxSession, bill: ClubBill, download: (JSONObject) -> ByteArray = { sendBytes(it, pdf = true) }): ByteArray {
        require(bill.club == session.club)
        val current = session.withRoute("orders.downloadReceipt")
        val bytes = download(current.club.step("receipt", current.data, bill = bill.id))
        if (bytes.size !in 5..MAX_PAGE_BYTES || !bytes.copyOfRange(0, 5).contentEquals("%PDF-".encodeToByteArray())) {
            throw IOException("Invalid receipt")
        }
        return bytes
    }

    fun raceCards(session: BoxSession, race: PersonalRace): RaceCards {
        val route = "activity-history.activity-results"
        return RaceCards(JSONObject(session.withRoute(route).read(route, race.id)))
    }

    // Only the preflight GET may renew. Never replay a POST when its result is uncertain.
    fun prepareEdit(session: BoxSession, owner: String, fields: BoxFields?, jpeg: ByteArray?): JSONObject {
        val route = if (fields != null) "person.setProfile" else "person.setPicture"
        val current = session.withRoute(route)
        val profile = current.read("profile")
        return session.club.step("update", current.data, profile, person = owner, fields = fields?.json(), photo = jpeg)
    }

    fun submitEdit(club: BoxClub, call: JSONObject) {
        club.step("saved", response = request(call))
    }
}

private fun sendRequest(call: JSONObject) = sendBytes(call).decodeToString()

private fun sendBytes(call: JSONObject, image: Boolean = false, pdf: Boolean = false): ByteArray {
    val connection = URL(call.getString("url")).openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 12_000
        connection.readTimeout = if (pdf) 60_000 else 15_000
        connection.requestMethod = call.getString("method")
        val headers = call.getJSONObject("headers")
        for (key in headers.keys()) connection.setRequestProperty(key, headers.getString(key))
        val payload = call.value("upload")?.let { java.util.Base64.getDecoder().decode(it) }
            ?: call.value("body")?.encodeToByteArray()
        if (payload != null) {
            if (call.has("upload")) connection.readTimeout = 45_000
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
        }
        val status = connection.responseCode
        if (status == 429) throw RateLimited()
        if (status == 401 || status == 403 || (payload != null && status == 400)) throw Rejected(status)
        if (image && (status == 404 || status == 410)) return byteArrayOf()
        if (status !in 200..299) throw ProviderReadFailure(status, connection.getHeaderField("Retry-After") != null)
        return connection.inputStream.use { input ->
            input.readBounded(connection.contentLengthLong, if (image) MAX_PHOTO_BYTES else MAX_PAGE_BYTES)
        }
    } finally { connection.disconnect() }
}
