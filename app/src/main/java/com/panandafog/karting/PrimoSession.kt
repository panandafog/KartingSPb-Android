package com.panandafog.karting

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

internal class PrimoDenied : IOException()
internal class PrimoExpired : IOException()

internal fun cabinet(operation: String, input: JSONObject = JSONObject()): JSONObject {
    val bytes = NativeArchive.primoCabinet(input.put("operation", operation).toString().encodeToByteArray())
        ?: throw IOException("Unrecognized Primo page")
    val output = JSONObject(bytes.decodeToString())
    when (output.value("error")) {
        "credentials" -> throw PrimoDenied()
        "expired" -> throw PrimoExpired()
    }
    return output
}

private fun String.cabinetUrl(mobile: Boolean = false): HttpUrl = toHttpUrl().also {
    val host = if (mobile) "app.primokarting.ru" else "www.apex-timing.com"
    if (!it.isHttps || it.host != host || it.port != 443 ||
        !it.encodedPath.startsWith("/gokarts/") || it.username.isNotEmpty() || it.password.isNotEmpty()
    ) throw IOException("Unexpected Primo URL")
}

// One isolated jar per account. Session cookies may be restored between launches,
// but are only sent back to the cabinet and must pass a server-side membership check.
private class CabinetJar : CookieJar {
    private val entries = mutableListOf<Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (cookie in cookies) {
            entries.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.value.isNotEmpty() && cookie.expiresAt > System.currentTimeMillis()) entries.add(cookie)
        }
    }

    override fun loadForRequest(url: HttpUrl) = entries.filter {
        it.expiresAt > System.currentTimeMillis() && it.matches(url)
    }.sortedByDescending { it.path.length }

    fun snapshot() = JSONArray(entries.map { it.toString() })

    fun restore(url: HttpUrl, saved: JSONArray?) {
        entries.clear()
        if (saved != null) saveFromResponse(url, (0 until saved.length()).mapNotNull { Cookie.parse(url, saved.getString(it)) })
    }
}

internal interface PrimoStorage {
    fun read(): JSONObject?
    fun write(data: JSONObject?)
}

// Access is serialized by PrimoAccount, including refresh, retries and sign-out.
internal class PrimoSession(private val storage: PrimoStorage, builder: OkHttpClient.Builder = OkHttpClient.Builder()) {
    private val jar = CabinetJar()
    private val client = builder.cookieJar(jar).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(25, TimeUnit.SECONDS).build()
    private val mobileJar = CabinetJar()
    private val mobileClient = client.newBuilder().cookieJar(mobileJar).build()
    private val mobileRoutes by lazy { personal("routes") }
    private val mobileLogin get() = mobileRoutes.getString("login").cabinetUrl(true)
    private var mobileReady = false
    private val routes by lazy { cabinet("routes") }
    private val loginUrl get() = routes.getString("login").cabinetUrl()
    private var credentials: JSONObject? = null
    private var remember = false
    var ranking: JSONObject? = null
        private set

    private fun Response.checkSession(login: HttpUrl) {
        val redirect = if (isRedirect) header("Location")?.let { request.url.resolve(it) } else null
        if (code == 401 || redirect != null && redirect.isHttps && redirect.host == login.host &&
            redirect.port == login.port && redirect.encodedPath == login.encodedPath
        ) throw PrimoExpired()
    }

    private fun request(url: String, form: JSONObject? = null, referer: String? = null, password: String? = null,
                        mobile: Boolean = false): String {
        val target = url.cabinetUrl(mobile)
        val login = if (mobile) mobileLogin else loginUrl
        val transport = if (mobile) mobileClient else client
        val request = Request.Builder().url(target).header("Accept-Language", "en")
        if (mobile && target.encodedPath.startsWith("/gokarts/functions/")) request.header("X-Requested-With", "XMLHttpRequest")
        if (form != null) {
            val body = FormBody.Builder()
            for (key in form.keys()) body.add(key, form.getString(key))
            if (password != null) body.add("password", password)
            request.post(body.build()).header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", requireNotNull(referer)).header("Origin", "https://" + target.host)
        }
        transport.newCall(request.build()).execute().use { response ->
            response.checkSession(login)
            if (!response.isSuccessful) throw ProviderReadFailure(response.code, response.header("Retry-After") != null)
            val body = response.body?.bounded()?.string() ?: throw IOException()
            if (target != login && (body.contains("class=\"login_form ax-form\"") || body.trim() == "not_log")) throw PrimoExpired()
            return body
        }
    }

    private fun readRanking(): JSONObject =
        cabinet("ranking", JSONObject().put("html", request(routes.getString("results"))))

    private fun authenticate(login: String, password: String): JSONObject {
        jar.restore(loginUrl, null)
        request(routes.getString("login"))
        val fields = cabinet("routes", JSONObject().put("login", login)).getJSONObject("fields")
        val response = request(routes.getString("post"), fields, routes.getString("login"), password)
        cabinet("checkLogin", JSONObject().put("html", response))
        return readRanking()
    }

    private fun persist() {
        if (!remember) return
        val previous = requireNotNull(credentials)
        val cookies = jar.snapshot()
        if (previous.optJSONArray("cookies")?.toString() == cookies.toString()) return
        val updated = JSONObject(previous.toString()).put("cookies", cookies)
        try {
            storage.write(updated)
            credentials = updated
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The login is already saved. Keep the new cookies in memory and retry on the next read.
        }
    }

    fun signIn(login: String, password: String, save: Boolean): JSONObject {
        val previous = jar.snapshot()
        try {
            val result = authenticate(login, password)
            val data = JSONObject().put("login", login).put("password", password).put("memberID", result.getString("memberID"))
            storage.write(if (save) data.put("cookies", jar.snapshot()) else null)
            resetMobile()
            credentials = data
            remember = save
            ranking = result
            return result
        } catch (e: Exception) {
            jar.restore(loginUrl, previous)
            throw e
        }
    }

    fun signOut() {
        resetMobile()
        credentials = null
        ranking = null
        remember = false
        jar.restore(loginUrl, null)
        storage.write(null)
    }

    private fun verify(config: JSONObject): JSONObject {
        if (config.getString("memberID") != credentials?.getString("memberID")) throw PrimoDenied()
        return config
    }

    private fun renew(): JSONObject {
        val saved = credentials ?: throw PrimoExpired()
        return verify(authenticate(saved.getString("login"), saved.getString("password")))
    }

    suspend fun restore(): JSONObject? {
        val saved = storage.read() ?: return null
        resetMobile()
        credentials = saved
        remember = true
        jar.restore(loginUrl, saved.optJSONArray("cookies"))
        return try {
            val restored = try { Club.PRIMO.requests.readWithRetry { readRanking() } } catch (_: PrimoExpired) { null }
            val result = restored?.takeIf { it.getString("memberID") == saved.getString("memberID") } ?: renew()
            persist()
            ranking = result
            result
        } catch (e: PrimoDenied) {
            signOut()
            throw e
        }
    }

    private inline fun <T> authorized(read: (JSONObject) -> T): T {
        val config = ranking ?: throw PrimoExpired()
        val result = try {
            read(config)
        } catch (_: PrimoExpired) {
            val renewed = try { renew() } catch (e: PrimoDenied) {
                signOut()
                throw e
            }
            ranking = renewed
            persist()
            read(renewed)
        }
        persist()
        return result
    }

    fun page(selection: JSONObject, start: Int): JSONObject = authorized { config ->
        val fields = cabinet("fields", JSONObject().put("selection", selection).put("ranking", config).put("start", start))
        val response = request(routes.getString("page"), fields, routes.getString("results"))
        cabinet("page", JSONObject().put("html", response).put("searched", fields.getString("search").isNotEmpty()))
    }

    suspend fun profile(linkedID: String? = null): JSONObject = authorized { config ->
        val params = JSONObject().put("memberID", linkedID ?: config.getString("memberID")).put("own", linkedID == null)
        val url = cabinet("member", params).getString("url")
        val html = Club.PRIMO.requests.readWithRetry { request(url) }
        cabinet("profile", params.put("html", html))
    }

    fun card() = authorized { cabinet("card", JSONObject().put("html", request(routes.getString("dashboard")))) }

    // Validate the active web identity before lending a one-way snapshot to the debug browser.
    // Neither the mobile jar nor the native credentials are shared with the WebView.
    fun cabinetCookies(): List<Cookie> = authorized { config ->
        if (readRanking().getString("memberID") != config.getString("memberID")) throw PrimoExpired()
        jar.loadForRequest(routes.getString("results").cabinetUrl())
    }

    fun history(profile: JSONObject, start: Int): PrimoHistory = authorized { config ->
        val id = config.getString("memberID")
        val params = JSONObject().put("memberID", id).put("start", start).put("count", profile.getInt("historyPageSize"))
        val response = webResults(id, personal("history", params))
        if (start == 1) params.put("profile", profile)
        PrimoHistory(personal("history", params.put("responseText", response)), start)
    }

    private fun webResults(member: String, fields: JSONObject): String {
        val referer = cabinet("member", JSONObject().put("memberID", member).put("own", true)).getString("url")
        return request(mobileRoutes.getString("history"), fields, referer)
    }

    fun standings(session: String): List<PrimoStanding> = authorized { config ->
        val id = config.getString("memberID")
        val params = JSONObject().put("memberID", id).put("session", session)
        val response = webResults(id, personal("standings", params))
        personal("standings", params.put("responseText", response)).getJSONArray("rows").objects().map(::PrimoStanding)
    }

    private fun resetMobile() {
        mobileReady = false
        mobileJar.restore(mobileLogin, null)
    }

    private fun connectMobile() {
        val saved = credentials ?: throw PrimoExpired()
        resetMobile()
        val login = mobileRoutes.getString("login")
        request(login, mobile = true)
        val form = personal("routes", JSONObject().put("login", saved.getString("login"))).getJSONObject("fields")
        val reply = request(mobileRoutes.getString("post"), form, login, saved.getString("password"), mobile = true)
        // Mobile rejection must not discard a working web session.
        try {
            cabinet("checkLogin", JSONObject().put("html", reply))
        } catch (_: PrimoDenied) { throw IOException("Primo mobile sign-in unavailable") }
        mobileReady = true
    }

    private fun mobileRead(form: JSONObject? = null): String {
        if (ranking == null) throw PrimoExpired()
        fun read() = if (form == null) request(mobileRoutes.getString("progress"), mobile = true)
            else request(mobileRoutes.getString("results"), form, mobileRoutes.getString("referer"), mobile = true)
        if (!mobileReady) connectMobile()
        return try { read() } catch (_: PrimoExpired) {
            connectMobile()
            read()
        }.trim()
    }

    fun progress(): List<PrimoTrend> = personal("progress", JSONObject().put("responseText", mobileRead()))
        .getJSONArray("series").objects().map(::PrimoTrend)

    fun roster(session: String): List<PrimoParticipant> {
        val params = JSONObject().put("session", session)
        val html = mobileRead(personal("roster", params))
        return personal("roster", params.put("responseText", html)).getJSONArray("rows").objects().map(::PrimoParticipant)
    }

    fun laps(session: String, pilot: PrimoParticipant): Driver? {
        val params = JSONObject().put("session", session).put("driver", pilot.data)
        val requests = personal("requests", params).getJSONArray("forms").objects()
        for (fields in requests) {
            val result = personal("laps", params.put("responseText", mobileRead(fields)))
            val driver = Archive.decodeDrivers(result.getJSONArray("rows").toString()).single()
            if (driver.laps.isNotEmpty()) return driver
        }
        return null
    }

    fun photo(url: String) = authorized {
        client.newCall(Request.Builder().url(url.cabinetUrl()).header("Accept", "image/*").build()).execute().use { response ->
            response.checkSession(loginUrl)
            val body = response.body ?: throw IOException()
            if (!response.isSuccessful || body.contentType()?.type != "image") throw IOException()
            body.bounded(MAX_PHOTO_BYTES).bytes()
        }
    }
}
