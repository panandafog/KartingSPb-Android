package com.panandafog.karting

import org.json.JSONObject
import java.io.IOException

class License private constructor(val venue: String, val code: String) {
    companion object {
        fun parse(input: String, track: String): License? {
            if (input.length > 256) return null
            val bytes = NativeArchive.scan(input.encodeToByteArray(), track) ?: return null
            val data = JSONObject(bytes.decodeToString())
            return License(data.getString("venue"), data.getString("code"))
        }
    }
}

class BoxClub(val key: String, val title: Int, internal val config: JSONObject) {
    val venue = config.getString("venue")

    internal fun step(
        step: String, session: JSONObject? = null, response: String? = null,
        guest: String? = null, code: String? = null, action: String? = null, race: String? = null,
        previous: JSONObject? = null, email: String? = null, person: String? = null,
        started: Long? = null, earlier: Boolean = false, fields: JSONObject? = null, photo: ByteArray? = null,
        points: Boolean = false, periodEnd: Long? = null, bill: String? = null
    ): JSONObject {
        val input = JSONObject().put("step", step).put("club", config).put("previous", previous).put("session", session)
            .put("fields", fields).put("photo", photo?.let { java.util.Base64.getEncoder().encodeToString(it) })
            .put("started", started).put("earlier", earlier)
            .put("points", points).put("periodEnd", periodEnd).put("bill", bill)
            .put("email", email).put("person", person).put("response", response).put("guest", guest).put("code", code).put("action", action).put("race", race)
        val output = NativeArchive.account(input.toString().encodeToByteArray(), key)
            ?: throw IOException("Invalid Activity Box response")
        val data = JSONObject(output.decodeToString())
        if (data.optBoolean("rejected")) throw Rejected()
        return data
    }
}

internal class BoxSession(val club: BoxClub, output: JSONObject, emailCode: String? = null) {
    @Volatile var data = output.getJSONObject("session")
        private set
    // The session envelope is encrypted as a whole when Remember sign-in is enabled.
    val code = data.value("scannedCode") ?: emailCode?.takeIf { data.has("signInAddress") }
    init { if (data.has("signInAddress") && code != null) data.put("emailCode", code) }
    val license = output.value("license")
    val transfer = output.value("transfer")
    fun has(route: String) = data.getJSONObject("routes").has(route)

    // Visible portraits can read the previous catalogue while a club read refreshes it.
    // Publish both fields together and leave previously issued snapshots unchanged.
    fun replaceRoutes(refreshed: JSONObject) {
        data = JSONObject(data.toString())
            .put("routes", refreshed.getJSONObject("routes"))
            .put("version", refreshed.getString("version"))
    }

    companion object {
        fun restore(club: BoxClub, saved: JSONObject): BoxSession {
            val data = if (saved.has("routes")) saved else migrate(club, saved)
            val code = data.value("emailCode")
            return BoxSession(club, club.step("restore", data, code = code), code)
        }

        // Older Android builds stored resolved paths alongside the encrypted tokens.
        private fun migrate(club: BoxClub, old: JSONObject): JSONObject {
            val suffix = "/" + club.venue
            val routes = JSONObject()
            for (key in old.keys()) {
                if (!key.contains('.')) continue
                val path = old.getString(key)
                require(path.endsWith(suffix))
                val method = if (key == "login.basicLogin") "POST" else "GET"
                routes.put(key, JSONObject().put("method", method).put("url", path.removeSuffix(suffix) + "/{clientKey}"))
            }
            return JSONObject().put("routes", routes).put("venue", club.venue)
                .put("host", old.getString("host")).put("accessToken", old.getString("access"))
                .put("version", old.getString("version")).put("deviceToken", old.getString("device"))
                .put("raceLicenseTag", old.value("tag")).put("scannedCode", old.value("code"))
        }
    }
}
