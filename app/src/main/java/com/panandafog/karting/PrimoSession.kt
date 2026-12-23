package com.panandafog.karting

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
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

private fun String.cabinetUrl(): HttpUrl = toHttpUrl().also {
    if (!it.isHttps || it.host != "www.apex-timing.com" || it.port != 443 ||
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
    private val routes by lazy { cabinet("routes") }
    private val loginUrl get() = routes.getString("login").cabinetUrl()
    private var credentials: JSONObject? = null
    private var remember = false
    var ranking: JSONObject? = null
        private set

    private fun request(url: String, form: JSONObject? = null, referer: String? = null, password: String? = null): String {
        val target = url.cabinetUrl()
        val request = Request.Builder().url(target).header("Accept-Language", "en")
        if (form != null) {
            val body = FormBody.Builder()
            for (key in form.keys()) body.add(key, form.getString(key))
            if (password != null) body.add("password", password)
            request.post(body.build()).header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", requireNotNull(referer)).header("Origin", "https://" + target.host)
        }
        client.newCall(request.build()).execute().use { response ->
            val redirect = response.header("Location")?.let { target.resolve(it) }
            if (response.code == 401 || response.isRedirect && redirect?.encodedPath == loginUrl.encodedPath) throw PrimoExpired()
            if (!response.isSuccessful) throw IOException("Primo HTTP ${response.code}")
            val body = response.body?.string() ?: throw IOException()
            if (target != loginUrl && (body.contains("class=\"login_form ax-form\"") || body.trim() == "not_log")) throw PrimoExpired()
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
        if (remember) storage.write(requireNotNull(credentials).put("cookies", jar.snapshot()))
    }

    fun signIn(login: String, password: String, save: Boolean): JSONObject {
        val result = authenticate(login, password)
        val data = JSONObject().put("login", login).put("password", password).put("memberID", result.getString("memberID"))
        storage.write(if (save) data.put("cookies", jar.snapshot()) else null)
        credentials = data
        remember = save
        ranking = result
        return result
    }

    fun signOut() {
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

    fun restore(): JSONObject? {
        val saved = storage.read() ?: return null
        credentials = saved
        remember = true
        jar.restore(loginUrl, saved.optJSONArray("cookies"))
        return try {
            val result = try { verify(readRanking()) } catch (_: PrimoExpired) { renew() }
            persist()
            ranking = result
            result
        } catch (e: PrimoDenied) {
            signOut()
            throw e
        }
    }

    private fun <T> authorized(read: (JSONObject) -> T): T {
        val config = ranking ?: throw PrimoExpired()
        val result = try {
            read(config)
        } catch (_: PrimoExpired) {
            val renewed = try { renew() } catch (e: PrimoDenied) {
                signOut()
                throw e
            }
            ranking = renewed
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

    fun profile(linkedID: String? = null): JSONObject = authorized { config ->
        val params = JSONObject().put("memberID", linkedID ?: config.getString("memberID")).put("own", linkedID == null)
        val url = cabinet("member", params).getString("url")
        cabinet("profile", params.put("html", request(url)))
    }

    fun card() = authorized { cabinet("card", JSONObject().put("html", request(routes.getString("dashboard")))) }

    fun photo(url: String) = authorized {
        client.newCall(Request.Builder().url(url.cabinetUrl()).header("Accept", "image/*").build()).execute().use { response ->
            val body = response.body ?: throw IOException()
            if (!response.isSuccessful || body.contentType()?.type != "image" || body.contentLength() > 5_000_000) throw IOException()
            val source = body.source()
            if (source.request(5_000_001)) throw IOException()
            source.readByteArray()
        }
    }
}
