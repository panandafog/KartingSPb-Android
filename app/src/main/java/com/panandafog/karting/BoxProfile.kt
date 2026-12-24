package com.panandafog.karting

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class BoxFields(val firstName: String, val name: String, val alias: String) {
    fun json() = JSONObject().put("firstName", firstName).put("name", name).put("alias", alias)
    fun trimmed() = BoxFields(firstName.trim(), name.trim(), alias.trim())
}

private fun JSONObject.moscowDate(key: String, withTime: Boolean = false): String? {
    if (isNull(key)) return null
    val date = Instant.ofEpochSecond(getLong(key)).atZone(ZoneId.of("Europe/Moscow"))
    return date.format(DateTimeFormatter.ofPattern(if (withTime) "dd.MM.yyyy  HH:mm" else "dd.MM.yyyy"))
}

internal class ClubBill(val club: BoxClub, val id: String, val number: String?)

internal class ClubOrder(row: JSONObject, club: BoxClub) {
    val title = row.value("displayName")
    val date = row.moscowDate("placed", true)
    val bills = row.optJSONArray("bills")?.objects().orEmpty().mapNotNull { item ->
        item.value("id")?.let { ClubBill(club, it, item.value("number")) }
    }
}

internal class RaceCards(row: JSONObject) {
    val text = row.value("text")
    val images = row.optJSONArray("images")?.let { cards ->
        List(cards.length()) { cards.optString(it) }.mapNotNull { encoded ->
            try {
                java.util.Base64.getDecoder().decode(encoded).takeIf { it.size in 1..MAX_PHOTO_BYTES }
            } catch (_: IllegalArgumentException) { null }
        }
    }.orEmpty()
}

internal class InboxMessage(row: JSONObject) {
    val title = row.value("title")
    val text = row.value("text")
    val date = row.moscowDate("sent", true)
    val unread = !row.isNull("isRead") && !row.optBoolean("isRead")
}

internal class BoxMembership(row: JSONObject) {
    val name = row.value("name")
    val expires = row.moscowDate("expires")
}

class BoxProfile internal constructor(private val data: JSONObject) {
    val personId = data.getString("personId")
    val name = data.getString("name")
    val alias = data.value("alias")
    val best = data.value("best")
    val races = data.count("races")
    val first = data.count("first")
    val second = data.count("second")
    val third = data.count("third")
    val since = data.moscowDate("since")
    val latest = data.moscowDate("latest")
    val editable = data.optBoolean("editable")
    internal val fields = data.getJSONObject("fields").let {
        BoxFields(it.getString("firstName"), it.getString("name"), it.getString("alias"))
    }
    internal val memberships = data.getJSONArray("memberships").objects().map(::BoxMembership)

    private fun JSONObject.count(key: String) = optInt(key, -1).takeIf { it >= 0 }

    internal fun updated(club: BoxClub, changes: BoxFields): BoxProfile {
        val raw = changes.json().put("personId", personId)
        val newName = club.step("profile", response = raw.toString())
        return BoxProfile(JSONObject(data.toString()).put("fields", changes.json())
            .put("name", newName.getString("name")).put("alias", newName.value("alias")))
    }

}
