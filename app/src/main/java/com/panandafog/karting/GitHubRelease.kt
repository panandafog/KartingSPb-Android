package com.panandafog.karting

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val RELEASES = "https://github.com/panandafog/KartingSPb-Android/releases"
private const val MAX_APK = 200L * 1024 * 1024
internal const val UPDATE_DAY = 24 * 60 * 60 * 1000L

internal fun elapsedSince(now: Long, then: Long, interval: Long) =
    then <= 0L || now < then || now - then >= interval

// Mirrors scripts/release-version.sh. The first public release predates that scheme.
internal fun releaseCode(version: String): Long {
    require(Regex("""(0|[1-9][0-9]{0,2})(\.(0|[1-9][0-9]{0,2})){2}""").matches(version))
    if (version == "0.1.0") return 1L
    return version.split('.').fold(0L) { code, component -> code * 1000 + component.toLong() }
}

internal data class GitHubRelease(val version: String, val size: Long, val sha: String) {
    val code = releaseCode(version)
    val url get() = "$RELEASES/download/v$version/${apkName(version)}"

    init {
        require(size in 1..MAX_APK && Regex("[a-f0-9]{64}").matches(sha))
    }

    fun cached(): String = JSONObject().put("version", version).put("size", size).put("sha", sha).toString()

    companion object {
        fun restore(value: String): GitHubRelease = with(JSONObject(value)) {
            GitHubRelease(getString("version"), getLong("size"), getString("sha"))
        }

        fun apkName(version: String) = if (version == "0.1.0") "KartingSPb-0.1.0-arm64-v8a.apk"
            else "KartingSPb-arm64-v8a.apk"

        fun newerVersion(location: String, installed: Long): String? {
            val prefix = "$RELEASES/tag/v"
            require(location.startsWith(prefix))
            return location.removePrefix(prefix).takeIf { releaseCode(it) > installed }
        }

        fun fromChecksum(version: String, size: Long, text: String): GitHubRelease {
            val parts = text.trim().split(Regex("""\s+"""))
            require(parts.size == 2 && parts[1] == apkName(version))
            return GitHubRelease(version, size, parts[0])
        }
    }

    fun copyVerified(input: InputStream, output: OutputStream, progress: (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(64 * 1024)
        var total = 0L
        var percent = -1
        while (true) {
            val read = input.read(bytes)
            if (read < 0) break
            total += read
            require(total <= size)
            output.write(bytes, 0, read)
            digest.update(bytes, 0, read)
            val next = (total * 100 / size).toInt()
            if (next != percent) progress(next)
            percent = next
        }
        require(total == size && digest.digest().joinToString("") { "%02x".format(it) } == sha)
    }
}

internal object GitHubUpdates {
    // Separate from the authenticated club clients. No session cookies or credentials.
    private val http = OkHttpClient.Builder().followSslRedirects(false).build()

    private val redirect = http.newBuilder().followRedirects(false).build()

    fun latest(installed: Long): GitHubRelease? {
        // /latest points to a stable tag. Pin all subsequent requests to it even if
        // another version ships between the check and the user's tap.
        val latest = Request.Builder().url("$RELEASES/latest").head().build()
        val version = redirect.newCall(latest).execute().use {
            check(it.isRedirect)
            GitHubRelease.newerVersion(checkNotNull(it.header("Location")), installed)
        } ?: return null
        val url = "$RELEASES/download/v$version/${GitHubRelease.apkName(version)}"
        val checksum = http.newCall(Request.Builder().url("$url.sha256").build()).execute().use {
            check(it.code == 200)
            checkNotNull(it.body).bounded(1024).string()
        }
        val size = http.newCall(Request.Builder().url(url).head().build()).execute().use {
            check(it.code == 200)
            checkNotNull(it.header("Content-Length")).toLong()
        }
        return GitHubRelease.fromChecksum(version, size, checksum)
    }

    fun download(release: GitHubRelease, output: File, progress: (Int) -> Unit) {
        val call = http.newCall(Request.Builder().url(release.url).build())
        call.timeout().timeout(5, TimeUnit.MINUTES)
        call.execute().use { response ->
            check(response.code == 200)
            val body = checkNotNull(response.body)
            require(body.contentLength() == -1L || body.contentLength() == release.size)
            output.outputStream().use { release.copyVerified(body.byteStream(), it, progress) }
        }
    }
}
