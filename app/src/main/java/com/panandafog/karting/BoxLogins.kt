package com.panandafog.karting

import android.app.Application
import org.json.JSONObject

// Kept separately from the active session so signing out and forgetting a code are distinct.
internal class SavedBoxLogin(val venue: String, val email: String, val code: String, val confirmed: Long) {
    fun canSubmit(input: String, rejected: String?): Boolean {
        val candidate = input.trim().lowercase()
        return candidate.isNotEmpty() && candidate != rejected
    }

    companion object {
        fun fromSession(club: BoxClub, data: JSONObject): SavedBoxLogin? {
            if (data.value("venue") != club.venue) return null
            val address = data.optJSONObject("signInAddress") ?: return null
            val email = address.value("email")?.lowercase() ?: return null
            val code = data.value("emailCode") ?: return null // Never infer a login from a QR or license tag.
            if (address.isNull("verifiedAt")) return null
            // The Swift Codable representation uses the 2001 reference date.
            return SavedBoxLogin(club.venue, email, code, address.getDouble("verifiedAt").toLong() + 978307200L)
        }
    }
}

internal class BoxLoginHints(val email: String, private val logins: List<SavedBoxLogin>) {
    fun match(club: BoxClub, input: String) = logins.firstOrNull {
        it.venue == club.venue && it.email == input.trim().lowercase()
    }

    companion object {
        fun forClub(club: BoxClub, saved: List<SavedBoxLogin>, otherEmail: String?): BoxLoginHints {
            val local = saved.filter { it.venue == club.venue }.sortedByDescending { it.confirmed }
            return BoxLoginHints(local.firstOrNull()?.email ?: otherEmail.orEmpty(), local)
        }
    }
}

internal class BoxLogins(private val app: Application) {
    private fun file(club: BoxClub) = EncryptedSessionFile(app, "box-login-${club.key}",
        "karting.box.logins", "login:" + club.venue)

    private fun entries(club: BoxClub): JSONObject {
        val storage = file(club)
        return if (storage.exists()) storage.load() else JSONObject()
    }

    fun read(club: BoxClub): List<SavedBoxLogin> {
        val data = entries(club)
        return data.keys().asSequence().map { email ->
            val item = data.getJSONObject(email)
            SavedBoxLogin(club.venue, email, item.getString("code"), item.getLong("confirmed"))
        }.toList()
    }

    fun remember(club: BoxClub, login: SavedBoxLogin) {
        require(login.venue == club.venue)
        val data = entries(club)
        val item = JSONObject().put("code", login.code).put("confirmed", login.confirmed)
        file(club).save(data.put(login.email, item))
    }

    fun forget(club: BoxClub, email: String) {
        val data = entries(club)
        if (data.remove(email) == null) return
        if (data.length() == 0) file(club).remove() else file(club).save(data)
    }
}
