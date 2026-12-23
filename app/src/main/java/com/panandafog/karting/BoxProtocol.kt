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
        previous: JSONObject? = null
    ): JSONObject {
        val input = JSONObject().put("step", step).put("club", config).put("previous", previous).put("session", session)
            .put("response", response).put("guest", guest).put("code", code).put("action", action).put("race", race)
        val output = NativeArchive.account(input.toString().encodeToByteArray(), key)
            ?: throw IOException("Invalid Activity Box response")
        val data = JSONObject(output.decodeToString())
        if (data.optBoolean("rejected")) throw Rejected()
        return data
    }
}

internal class BoxSession(val club: BoxClub, output: JSONObject) {
    val data = output.getJSONObject("session")
    val code = data.value("scannedCode")
    val license = output.value("license")
    val transfer = output.value("transfer")
    fun has(route: String) = data.getJSONObject("routes").has(route)

    companion object {
        fun restore(club: BoxClub, saved: JSONObject): BoxSession {
            val data = if (saved.has("routes")) saved else migrate(club, saved)
            return BoxSession(club, club.step("restore", data))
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
