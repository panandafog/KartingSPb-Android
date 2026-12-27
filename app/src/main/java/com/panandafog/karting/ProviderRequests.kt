package com.panandafog.karting

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.ConnectException
import java.util.concurrent.TimeUnit

internal data class ArchiveRoute(val url: String, val kartChrono: Boolean)
internal data class ReadDecision(val renew: Boolean, val retryMillis: Long?, val alternate: Boolean)

internal class ProviderRequests(private val track: String) {
    private fun plan(operation: String, fields: JSONObject.() -> Unit = {}): JSONObject {
        val input = JSONObject().put("operation", operation).apply(fields)
        val data = NativeArchive.provider(input.toString().encodeToByteArray(), track)
            ?: throw IOException("Unsupported provider request")
        return JSONObject(data.decodeToString())
    }

    val location by lazy { ClubLocation(plan("location")) }
    private val config by lazy { plan("configuration") }
    val usesBox get() = config.getBoolean("usesBox")
    private val publicConfig by lazy { plan("configuration") { put("preferActivityBox", false) } }
    val directLive get() = directLive(true)
    fun directLive(preferBox: Boolean) = (if (preferBox) config else publicConfig).getBoolean("directLive")
    val publicFallback get() = config.getBoolean("publicFallback")
    val timeoutMillis get() = config.getLong("timeoutMillis")
    val subscription get() = config.getString("subscription")
    fun socket(): Request = Request.Builder().url(config.getString("socket"))
        .header("Origin", config.getString("origin")).build()

    fun archive(id: Long, cursor: Long? = null, publicCatalog: Boolean = false): ArchiveRoute {
        val route = plan(if (id == 0L) "history" else "heat") {
            put("id", id)
            put("cursor", cursor)
            put("publicCatalog", publicCatalog)
        }
        return ArchiveRoute(route.getString("url"), route.getBoolean("kartChrono"))
    }

    fun profile(id: Long) = plan("profile") { put("id", id) }.getString("url")
    fun kartProfile(id: Long, days: Int) = plan("profile") {
        put("id", id)
        put("karts", true)
        put("days", days)
    }.getString("url")

    fun ranking(karts: Boolean, days: Int) = plan("ranking") {
        put("days", days)
        put("karts", karts)
    }.getString("url")

    fun failure(status: Int?, authenticated: Boolean = false, malformed: Boolean = false, transient: Boolean = false): ReadDecision {
        val decision = plan("failure") {
            put("status", status)
            put("transient", transient)
            put("authenticated", authenticated)
            put("malformed", malformed)
        }
        return ReadDecision(decision.getBoolean("renew"), decision.optLong("retryMillis").takeIf { it > 0 },
            decision.getBoolean("alternate"))
    }
}

internal class ProviderReadFailure(val status: Int, val backoff: Boolean = false) : IOException("HTTP $status")

// Wrap a single idempotent GET, never a login or the whole session renewal.
internal suspend fun <T> ProviderRequests.readWithRetry(read: suspend () -> T): T {
    currentCoroutineContext().ensureActive()
    return try {
        read()
    } catch (error: IOException) {
        val response = error as? ProviderReadFailure
        val transient = error is SocketTimeoutException || error is ConnectException
        if (response?.backoff == true || (response == null && !transient)) throw error
        delay(failure(response?.status, transient = transient).retryMillis ?: throw error)
        read()
    }
}

internal object PublicReads {
    private val portraits = PortraitArchive()
    private val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(25, TimeUnit.SECONDS).build()

    suspend fun load(club: Club, url: String, accept: String = "text/html"): ByteArray {
        val request = Request.Builder().url(url).header("Accept", accept).build()
        fun read() = client.newCall(request).execute().use {
            if (it.code == 429) portraits.pause(request.url.host, it.header("Retry-After"))
            if (!it.isSuccessful) throw ProviderReadFailure(it.code, it.header("Retry-After") != null)
            it.body?.bounded()?.bytes() ?: throw IOException("Empty archive response")
        }
        currentCoroutineContext().ensureActive()
        currentCoroutineContext()[PortraitReads]?.let { budget ->
            // No retries for optional evidence. Avoid contending with visible screens.
            return portraits.load(request.url.host, "${club.key}:$accept:$url", budget, ::read)
        }
        return club.requests.readWithRetry { read() }
    }
}
