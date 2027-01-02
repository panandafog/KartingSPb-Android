package com.panandafog.karting

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal fun archivePilotId(text: String): Long? {
    val digits = text.trim().removePrefix("#")
    if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
    return digits.toLongOrNull()?.takeIf { it > 0 }
}

internal fun Club.filterPilots(all: List<PilotRow>, query: String): List<PilotRow> {
    val text = query.trim()
    if (text.isEmpty() || all.isEmpty()) return all
    // "#123" explicitly requests an archive ID, not a club ID or a matching nickname.
    val id = archivePilotId(text)
    if (id != null && text.startsWith('#')) return all.filter { it.id == id }
    val input = JSONObject().put("operation", "filter").put("rows", JSONArray(all.map { it.json() })).put("query", text)
    val indices = JSONArray(directory(input))
    val matches = List(indices.length()) { all[indices.getInt(it)] }
    // Keep literal name and member matches for a numeric query with leading zeroes.
    if (id == null || text == id.toString() || matches.any { it.id == id }) return matches
    val exact = all.firstOrNull { it.id == id } ?: return matches
    return listOf(exact) + matches
}

// Old protocols can use a previous nickname. Return the canonical row for that
// public ID, keeping the caller's filters (favorites, unlinked profiles, etc.).
internal fun Club.matchPilotHistory(all: List<PilotRow>, query: String, history: List<PilotRow>): List<PilotRow> {
    val direct = filterPilots(all, query)
    val text = query.trim()
    if (text.isEmpty() || history.isEmpty() || (text.startsWith('#') && archivePilotId(text) != null)) return direct
    val ids = history.asSequence().filter {
        it.name.matchesProtocolText(text) || it.alias?.matchesProtocolText(text) == true
    }.mapNotNull { it.id }.toMutableSet()
    ids.removeAll(direct.mapNotNull { it.id }.toSet())
    return if (ids.isEmpty()) direct else direct + all.filter { it.id in ids }
}

// The detailed protocol can omit non-starters. Only add entrants absent from both
// the reported and resolved IDs, so a manual unlink cannot be reversed by a roster.
internal class OpenedRoster(private val details: List<PilotAppearance>, private val reported: Set<String>) {
    fun withRoster(roster: List<PilotAppearance>): List<PilotAppearance> {
        if (roster.isEmpty()) return details
        val known = details.mapNotNullTo(reported.toMutableSet()) { it.person }
        return details + roster.filter { it.person != null && it.person !in known }
    }
}

internal data class ProtocolPilot(val name: String, val person: String?, val position: Int? = null, val best: Int? = null) {
    // Format once on the roster reader, not on the main thread for every search batch.
    val appearance = person?.let { PilotAppearance(it, null, best?.let(::lapTime), null, position) }
}

// History includes entrants who did not set a lap. Avoid downloading full lap charts for a name search.
internal fun protocolRoster(track: Club, race: String, read: (String) -> String?): List<ProtocolPilot> {
    fun load(route: String, field: String): List<ProtocolPilot>? {
        val raw = read(route) ?: return null
        val input = JSONObject().put("operation", "roster").put("raceID", race).put(field, raw)
        return JSONArray(track.directory(input)).objects().map {
            ProtocolPilot(it.getString("name"), it.value("person"), it.positive("position"), it.positive("best"))
        }.ifEmpty { null }
    }
    try {
        load("activity-history.details", "history")?.let { return it }
    } catch (e: Rejected) {
        throw e
    } catch (e: RateLimited) {
        throw e
    } catch (_: IOException) {
        // The session summary is independent of the history endpoint.
    }
    return load("racestatistics.session", "session") ?: throw IOException("Missing participant list")
}

internal fun String.matchesProtocolText(query: String): Boolean {
    if (contains(query, ignoreCase = true)) return true
    if (!contains('ё', ignoreCase = true) && !query.contains('ё', ignoreCase = true)) return false
    return replace('ё', 'е', ignoreCase = true).contains(query.replace('ё', 'е', ignoreCase = true), ignoreCase = true)
}

internal data class ProtocolMatch(val race: PersonalRace, val names: List<String>)

internal data class ProtocolIndex(
    val races: List<PersonalRace> = emptyList(),
    val rosters: Map<String, List<ProtocolPilot>> = emptyMap(),
    val loading: Boolean = true,
    val historyError: Boolean = false
) {
    val missingRosters get() = if (loading) 0 else races.size - rosters.size

    fun matches(text: String): List<ProtocolMatch> {
        val query = text.trim()
        return races.mapNotNull { race ->
            if (query.isEmpty()) return@mapNotNull ProtocolMatch(race, emptyList())
            val roster = rosters[race.id] ?: listOfNotNull(race.winner?.let { ProtocolPilot(it, race.winnerPersonId) })
            val names = roster.mapNotNull { pilot ->
                pilot.name.takeIf { it.matchesProtocolText(query) || pilot.person.equals(query, true) }
            }.distinct()
            if (names.isEmpty() && race.name?.matchesProtocolText(query) != true &&
                !race.date.contains(query) && race.id != query && race.best != query) return@mapNotNull null
            ProtocolMatch(race, names)
        }
    }

    // Only a published club ID can open a card. A name match by itself never links two identities.
    fun pilots(text: String, listed: List<PilotRow>): List<PilotRow> {
        val query = text.trim().takeIf { it.isNotEmpty() } ?: return emptyList()
        val known = listed.mapNotNullTo(mutableSetOf()) { it.person }
        return races.asSequence().flatMap { rosters[it.id].orEmpty() }
            .filter { it.person != null && (it.name.matchesProtocolText(query) || it.person.equals(query, true)) }
            .filter { known.add(checkNotNull(it.person)) }
            .map { PilotRow(null, it.person, it.name) }.sortedBy { it.name.lowercase() }.toList()
    }
}

// One pass per screen, independent of keystrokes. Release the session lock after every race
// so interactive requests and sign-out can run while older results are being indexed.
internal suspend fun searchProtocols(
    races: List<PersonalRace>, cached: (String) -> List<ProtocolPilot>?,
    fetch: suspend (String) -> List<ProtocolPilot>, update: (ProtocolIndex) -> Unit
) {
    val history = races.distinctBy { it.id }
    val rosters = linkedMapOf<String, List<ProtocolPilot>>()
    for (race in history) cached(race.id)?.let { rosters[race.id] = it }
    val pending = history.filterNot { it.id in rosters }
    fun publish(loading: Boolean) = update(ProtocolIndex(history, rosters.toMap(), loading))
    if (pending.isNotEmpty()) publish(true)
    var failures = 0
    for ((index, race) in pending.withIndex()) {
        currentCoroutineContext().ensureActive()
        try {
            rosters[race.id] = fetch(race.id)
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (_: Rejected) {
            break
        } catch (_: RateLimited) {
            break
        } catch (_: Exception) {
            if (++failures >= 4) break
        }
        if (index % 4 == 3 && index < pending.lastIndex) publish(true)
    }
    currentCoroutineContext().ensureActive()
    publish(false)
}
