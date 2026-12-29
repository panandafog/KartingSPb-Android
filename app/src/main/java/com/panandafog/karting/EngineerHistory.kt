package com.panandafog.karting

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Each wait owns its evidence. Only dates and heat IDs go to the public archive.
internal suspend fun previousEngineerPilot(
    club: Club, owner: String, cachedIndex: String?,
    rankings: suspend () -> String?,
    history: suspend (Long) -> List<Race>,
    drivers: suspend (Long) -> List<Driver>
): Long? = optionalPortraitEvidence {
    val input = JSONObject().put("operation", "engineer")
        .put("owner", PilotRow(null, owner, "").json()).put("cachedIndex", cachedIndex)
    val visited = mutableSetOf<Long>()
    val loaded = mutableSetOf<Long>()
    val proofs = JSONArray()

    suspend fun plan() = withContext(Dispatchers.Default) { JSONObject(club.directory(input)) }

    suspend fun match(): Long? {
        val slots = plan().getJSONArray("slots")
        if (slots.length() == 0) return null
        for (i in 0 until slots.length()) {
            val slot = slots.getLong(i)
            if (!visited.add(slot)) continue
            currentCoroutineContext().ensureActive()
            val candidates = history(slot + 1800).mapNotNull { race ->
                val start = race.archiveStart() ?: return@mapNotNull null
                if (start - slot in -60L..1200L) race.id to start else null
            }
            // Avoid accepting partial evidence in an ambiguous or unusually dense window.
            check(candidates.size <= 4)
            for ((id, start) in candidates) {
                if (!loaded.add(id)) continue
                currentCoroutineContext().ensureActive()
                val rows = drivers(id)
                val actual = rows.firstOrNull()?.details?.report?.started ?: start
                proofs.put(JSONObject().put("id", id).put("date", actual).put("rows", rosterRows(rows)))
            }
        }
        if (proofs.length() == 0) return null
        input.put("proofs", proofs)
        return plan().optLong("archive").takeIf { it > 0 }
    }

    if (cachedIndex != null) match()?.let { return@optionalPortraitEvidence it }
    currentCoroutineContext().ensureActive()
    input.put("records", rankings() ?: return@optionalPortraitEvidence null)
    match()
}
