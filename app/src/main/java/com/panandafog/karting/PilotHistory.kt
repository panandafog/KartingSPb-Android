package com.panandafog.karting

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** Only a result for the selected driver may supply a time or position. */
internal data class PilotAppearance(
    val person: String?, val publicId: Long?, val best: String?, val kart: String?, val position: Int?
) {
    companion object {
        fun from(driver: Driver): PilotAppearance? {
            if (driver.person == null && driver.publicId == null) return null
            return PilotAppearance(driver.person, driver.publicId, driver.best, driver.bestKart ?: driver.kart,
                driver.position.removePrefix("P").toIntOrNull()?.takeIf { it > 0 })
        }
    }

    fun matches(row: PilotRow): Boolean {
        if (row.id != null && publicId != null) return publicId == row.id &&
            (person == null || row.person == null || person == row.person)
        return person != null && person == row.person
    }
}

internal data class PilotResult(
    val archive: PilotHeat? = null, val box: PersonalRace? = null, val finish: Long? = null,
    val title: String, val date: String, val timestamp: Long?, val best: String?, val kart: String?, val position: Int?,
    val firstSeen: Long? = null
) {
    val key get() = archive?.let { "a:${it.id}" } ?: box?.let { "b:${it.id}" } ?: "f:$finish"
    // First observation can date a live result, but only a confirmed start can match another protocol.
    val displayTimestamp get() = timestamp ?: firstSeen
    fun sharedLabel(row: PilotRow): Int? = when {
        row.me || box == null -> null
        row.person != null && row.person == box.winnerPersonId -> R.string.pilot_winner_race
        else -> R.string.pilot_common_race
    }
    val progress get() = ProgressRun(key, displayTimestamp, best, "$title · $date", position)
    fun combine(other: PilotResult) = copy(
        archive = archive ?: other.archive, box = box ?: other.box, finish = finish ?: other.finish,
        title = title.ifBlank { other.title }, best = best ?: other.best, kart = kart ?: other.kart,
        position = position ?: other.position
    )
}

internal fun pilotHistory(
    row: PilotRow, heats: List<PilotHeat>, personal: List<PersonalRace>,
    participants: Map<String, List<PilotAppearance>>, finishes: List<PilotResult>
): List<PilotResult> {
    val archive = heats.distinctBy { it.id }.map {
        PilotResult(archive = it, title = it.name, date = it.date, timestamp = it.timestamp,
            best = it.best.ifBlank { null }, kart = it.kart, position = null)
    }
    val shared = personal.distinctBy { it.id }.mapNotNull { race ->
        val win = row.person != null && row.person == race.winnerPersonId
        val appearance = participants[race.id]?.singleOrNull { it.matches(row) }
        if (!win && !row.me && appearance == null) return@mapNotNull null
        PilotResult(box = race, title = race.name.orEmpty(), date = race.date,
            timestamp = race.start?.atZone(ProgressRun.moscow)?.toEpochSecond(),
            best = appearance?.best ?: race.best.takeIf { row.me }, kart = appearance?.kart,
            position = if (win) 1 else appearance?.position ?: race.position.takeIf { row.me })
    }
    // Like iOS, only join unique start minutes. Ambiguous heats remain independently accessible.
    val entries = archive + shared + finishes
    return entries.groupBy { it.timestamp?.div(60) }.flatMap { (minute, group) ->
        if (minute == null || group.count { it.archive != null } > 1 || group.count { it.box != null } > 1 ||
            group.count { it.finish != null } > 1) group
        else listOf(group.reduce(PilotResult::combine))
    }.sortedByDescending { it.displayTimestamp }
}

internal fun Club.listedHeats(id: Long, day: Long, cursor: Long, html: String): Pair<List<PilotHeat>, Long?> {
    val input = JSONObject().put("operation", "pilotDay").put("html", html).put("cursor", cursor)
        .put("start", day).put("rows", JSONArray().put(PilotRow(id, null, "").json()))
    val page = JSONObject(directory(input))
    val rows = page.getJSONArray("heats").objects().map {
        val timestamp = it.getLong("timestamp")
        PilotHeat(it.getLong("id"), it.getString("name"), timestamp.rankDate(), null, "", timestamp)
    }
    return rows to page.optLong("next").takeIf { it > day && it < cursor }
}

internal suspend fun Club.morePilotHeats(id: Long, day: Long, known: Set<Long>) = withContext(Dispatchers.IO) {
    var cursor = day + 86400
    val found = linkedMapOf<Long, PilotHeat>()
    while (true) {
        ensureActive()
        val url = requests.archive(0, cursor, publicCatalog = true).url
        val (heats, next) = listedHeats(id, day, cursor, PublicReads.load(this@morePilotHeats, url).decodeToString())
        heats.filterNot { it.id in known }.forEach { found[it.id] = it }
        cursor = next ?: break
    }
    found.values.chunked(3).flatMap { batch ->
        batch.map { heat ->
            async {
                val driver = Archive.results(this@morePilotHeats, heat.id, publicCatalog = true)
                    .singleOrNull { it.publicId == id }
                heat.copy(best = driver?.best.orEmpty(), kart = driver?.bestKart ?: driver?.kart)
            }
        }.awaitAll()
    }
}
