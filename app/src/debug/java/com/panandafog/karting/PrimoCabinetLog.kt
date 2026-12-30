package com.panandafog.karting

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

internal const val PRIMO_ORIGIN = "https://www.apex-timing.com"
internal const val PRIMO_HOME = "$PRIMO_ORIGIN/gokarts/leaderboards.php?center=51"

private val endpoint = Regex("/gokarts/(?:[A-Za-z_-]+/)*[A-Za-z_-]+[.]php")
private val auth = Regex("login|logout|password|token|forgot|register|kiosk", RegexOption.IGNORE_CASE)
private val field = Regex("[A-Za-z][A-Za-z0-9_]{0,39}")
private val sensitive = Regex(
    "pass|pwd|token|secret|auth|cookie|session|mail|phone|credential|sid|qr|pin|key|address|birth|login|code",
    RegexOption.IGNORE_CASE
)

internal fun cabinetPath(raw: String, document: Boolean): String? {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawAuthority !in listOf("www.apex-timing.com", "www.apex-timing.com:443")) return null
    val path = uri.rawPath ?: return null
    if (!path.startsWith("/gokarts/") || uri.normalize().rawPath != path || '%' in path) return null
    if (path.endsWith(".php", ignoreCase = true) && auth.containsMatchIn(path)) return null
    return path.takeIf { !document || endpoint.matches(it) }
}

// A borrowed session cookie is always host-only, HTTPS-only and never made persistent.
internal fun Cookie.cabinetHeader(): String? {
    if (!matches(PRIMO_HOME.toHttpUrl()) || expiresAt <= System.currentTimeMillis()) return null
    return Cookie.Builder().name(name).value(value).hostOnlyDomain("www.apex-timing.com")
        .path(path).secure().apply { if (this@cabinetHeader.httpOnly) httpOnly() }.build().toString()
}

// Never retain a URL, a response, a form value or arbitrary JavaScript text.
// The legacy WebView fallback calls request() on WebView's IO thread.
internal class PrimoCabinetLog {
    private val entries = ArrayDeque<String>()
    private var received = 0

    @Synchronized fun report(): String =
        (listOf("Primo web cabinet · network diagnostics",
            "Events: $received · showing last ${entries.size}") + entries).joinToString("\n")

    fun request(raw: String, method: String, page: Boolean, status: Int = 0) {
        val path = cabinetPath(raw, document = true) ?: return
        val keys = URI(raw).rawQuery.orEmpty().split('&', limit = 31).take(30).mapNotNull { item ->
            runCatching { URLDecoder.decode(item.substringBefore('='), "UTF-8") }.getOrNull()
        }
        append(if (page) "Page" else "Request", method, path, status, -1, keys)
    }

    fun message(text: String) {
        if (text.length > 8192) return
        val data = runCatching { JSONObject(text) }.getOrNull() ?: return
        val kind = data.optString("kind").takeIf { it == "Fetch" || it == "XHR" } ?: return
        fun JSONArray?.keys() = if (this == null) emptyList() else
            (0 until minOf(length(), 30)).mapNotNull { opt(it) as? String }
        append(kind, data.optString("method"), data.optString("path"), data.optInt("status"),
            data.optInt("ms", -1), data.optJSONArray("query").keys(),
            data.optJSONArray("fields").keys(), data.optJSONArray("response").keys())
    }

    private fun append(kind: String, method: String, path: String, status: Int, elapsed: Int,
                       query: List<String>, fields: List<String> = emptyList(), response: List<String> = emptyList()) {
        if (path.length > 160 || !endpoint.matches(path) || auth.containsMatchIn(path)) return
        val parts = mutableListOf(kind)
        if (method in listOf("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS")) parts += method
        parts += path
        if (status in 100..599) parts += "HTTP $status"
        if (elapsed in 0..600_000) parts += "$elapsed ms"
        fun addKeys(label: String, keys: List<String>) {
            val safe = keys.filter { field.matches(it) && !sensitive.containsMatchIn(it) }.toSortedSet()
            if (safe.isNotEmpty()) parts += "$label $safe"
        }
        addKeys("query", query)
        addKeys("form", fields)
        addKeys("json", response)
        synchronized(this) {
            if (entries.size == 160) entries.removeFirst()
            entries.addLast("${++received}. ${parts.joinToString(" · ")}")
        }
    }
}
