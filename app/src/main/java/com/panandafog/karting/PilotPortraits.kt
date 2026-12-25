package com.panandafog.karting

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*

private val unnamed = setOf("", "без имени", "-", "—", "unnamed")
private fun String?.aliasKey() = this?.trim()?.lowercase()?.takeUnless { it in unnamed }

private fun Driver.names() = setOfNotNull(name.aliasKey(), nickname.aliasKey())

// A daily leaderboard can list an earlier, faster race. A name is only a search hint.
// Require the public profile AND the actual protocol to corroborate the ranking.
internal fun historyCandidates(driver: Driver, profile: PilotProfile, results: List<BoxRank>): List<Pair<PilotHeat, BoxRank>> {
    val names = driver.names() + listOfNotNull(profile.name.aliasKey())
    return results.mapNotNull { result ->
        val date = result.date ?: return@mapNotNull null
        if (result.kart == null || result.name.aliasKey() !in names) return@mapNotNull null
        val heat = profile.heats.singleOrNull { heat ->
            heat.timestamp != null && date - heat.timestamp in -3600..1800 &&
                result.kart == heat.kart && displayedLap(heat.best) == result.ms
        } ?: return@mapNotNull null
        heat to result
    }.takeIf { pairs -> pairs.map { it.second.person }.distinct().singleOrNull() != null }.orEmpty()
}

internal fun confirmedPilot(driver: Driver, record: BoxRank, roster: List<Driver>): PilotRow? {
    val id = driver.publicId ?: return null
    val person = record.person ?: return null
    val kart = record.kart ?: return null
    val name = record.name.aliasKey() ?: return null
    val verified = roster.singleOrNull {
        name in it.names() && (it.bestKart ?: it.kart) == kart && displayedLap(it.best) == record.ms
    } ?: return null
    if (verified.publicId != id || (verified.person != null && verified.person != person)) return null
    return PilotRow(id, person, driver.name, record.name)
}

private suspend fun <T> optionalPortraitEvidence(load: suspend () -> T): T? = try {
    load()
} catch (e: CancellationException) { throw e }
catch (_: Exception) { null }

private suspend fun portraitRanks(club: Club, raw: List<String>) = withContext(Dispatchers.Default) {
    raw.distinct().flatMap { optionalPortraitEvidence { BoxRank.decode(club, it) }.orEmpty() }.distinct()
}

internal data class PortraitVisit(val heat: Long, val start: Long, val drivers: List<Driver>)

// Prefer one protocol shared by several unresolved pilots. A day on the calendar is
// only a hint: the archive must list that specific pilot in a specific heat.
internal fun portraitVisits(profiles: Map<Driver, PilotProfile>, current: Long?): List<PortraitVisit> =
    profiles.flatMap { (driver, profile) ->
        profile.heats.mapNotNull { heat ->
            val start = heat.timestamp ?: return@mapNotNull null
            if (current != null && kotlin.math.abs(start - current) < 60) return@mapNotNull null
            (heat.id to start) to driver
        }
    }.groupBy({ it.first }, { it.second }).map { (key, drivers) ->
        PortraitVisit(key.first, key.second, drivers.distinctBy { it.publicId })
    }.sortedWith(compareByDescending<PortraitVisit> { it.drivers.size }.thenByDescending { it.start })

internal fun visitLinks(visit: PortraitVisit, roster: List<Driver>, records: List<BoxRank>): List<PilotRow> =
    visit.drivers.mapNotNull { driver ->
        val id = driver.publicId ?: return@mapNotNull null
        val row = roster.singleOrNull { it.publicId == id } ?: return@mapNotNull null
        val kart = row.bestKart ?: row.kart ?: return@mapNotNull null
        val lap = displayedLap(row.best) ?: return@mapNotNull null
        val aliases = row.names()
        val matches = records.filter { record ->
            record.date != null && record.date - visit.start in -3600..1800 &&
                record.name.aliasKey() in aliases && record.ms == lap && record.kart == kart
        }
        if (matches.map { it.person }.distinct().singleOrNull() == null) return@mapNotNull null
        confirmedPilot(driver, matches.first(), roster)
    }

private suspend fun Club.calendarHeats(day: Long, drivers: List<Driver>) = withContext(Dispatchers.IO) {
    var cursor = day + 86400
    val found = mutableMapOf<Driver, List<PilotHeat>>()
    // Later sessions can push an earlier heat onto the next archive page.
    for (page in 1..3) {
        val url = requests.archive(0, cursor, publicCatalog = true).url
        val html = optionalPortraitEvidence { PublicReads.load(this@calendarHeats, url).decodeToString() } ?: break
        var next: Long? = null
        for (driver in drivers) {
            if (driver in found) continue
            val listed = listedHeats(checkNotNull(driver.publicId), day, cursor, html)
            if (listed.first.isNotEmpty()) found[driver] = listed.first
            next = listed.second
        }
        if (found.size == drivers.size) break
        cursor = next ?: break
    }
    found
}

// Do not scan a public grid's entire visit history for guest rows. A published ID
// is a search hint only. Personal protocols and explicitly opened profiles can
// still find an alias change or a driver missing from the day's leaderboard.
internal fun portraitTargets(unresolved: List<Driver>, results: List<BoxRank>, publicRace: Boolean): List<Driver> {
    val names = results.asSequence().filter { it.person != null }.mapNotNull { it.name.aliasKey() }.toSet()
    val eligible = unresolved.filter { it.publicId != null }.distinctBy { it.publicId }
    val (hinted, others) = eligible.partition { driver -> driver.names().any { it in names } }
    return (if (publicRace) hinted else hinted + others).take(12)
}

internal suspend fun verifiedHistory(
    club: Club, unresolved: List<Driver>, raw: List<String>, current: Long?, publicRace: Boolean,
    visitRecords: suspend (Long) -> List<String>, publish: suspend (List<PilotRow>) -> Unit
) {
    val results = portraitRanks(club, raw)
    val targets = portraitTargets(unresolved, results, publicRace)
    if (targets.isEmpty()) return
    val proofs = mutableMapOf<Long, List<Driver>>()
    suspend fun proof(id: Long): List<Driver> = proofs.getOrPut(id) {
        optionalPortraitEvidence { Archive.results(club, id, publicCatalog = true) }.orEmpty()
    }
    val missing = linkedMapOf<Driver, PilotProfile>()
    for (batch in targets.chunked(3)) {
        val profiles = coroutineScope {
            batch.map { driver -> async {
                val id = checkNotNull(driver.publicId)
                val profile = PublicSnapshots.profiles[club to id]?.firstOrNull()
                    ?: optionalPortraitEvidence { PublicTiming.profile(club, id) }?.also {
                        PublicSnapshots.profiles[club to id] = listOf(it)
                    }
                driver to profile
            } }.awaitAll()
        }
        val links = mutableListOf<PilotRow>()
        for ((driver, profile) in profiles) {
            if (profile == null) continue
            val match = historyCandidates(driver, profile, results).firstNotNullOfOrNull { (heat, record) ->
                if (heat.id !in proofs && proofs.size >= 8) null else confirmedPilot(driver, record, proof(heat.id))
            }
            if (match != null) links += match else missing[driver] = profile
        }
        // Keep completed batches even if a later archive request times out.
        if (links.isNotEmpty()) publish(links)
    }

    if (missing.isEmpty()) return
    val days = missing.flatMap { (driver, profile) ->
        profile.activityDays.filter { day ->
            profile.heats.none { it.timestamp != null && it.timestamp - day in 0L until 86400L }
        }.sortedBy { day -> current != null && current - day in 0L until 86400L }
            .take(2).map { it to driver }
    }.groupBy({ it.first }, { it.second }).entries.sortedWith(
        compareByDescending<Map.Entry<Long, List<Driver>>> { it.value.size }.thenByDescending { it.key })
    for ((day, drivers) in days.take(2)) {
        val listed = optionalPortraitEvidence { club.calendarHeats(day, drivers) } ?: continue
        listed.forEach { (driver, heats) ->
            val profile = missing.getValue(driver)
            missing[driver] = profile.copy(heats = profile.heats + heats)
        }
    }
    val found = mutableSetOf<Long>()
    var budget = if (publicRace) 1 else 2
    for (visit in portraitVisits(missing, current)) {
        if (budget == 0) break
        if (visit.drivers.all { it.publicId in found }) continue
        if (visit.heat !in proofs && proofs.size >= 10) break
        val roster = proof(visit.heat)
        if (roster.none { row -> row.best != null && visit.drivers.any { it.publicId == row.publicId } }) continue
        val candidates = visit.drivers.filter { it.publicId !in found }
        val cached = visitLinks(visit.copy(drivers = candidates), roster, results)
        if (cached.isNotEmpty()) {
            publish(cached)
            found += cached.mapNotNull { it.id }
        }
        val remaining = candidates.filter { it.publicId !in found }
        if (remaining.isEmpty()) continue
        budget--
        val extra = optionalPortraitEvidence { visitRecords(visit.start) }.orEmpty()
        if (extra.isEmpty()) continue
        val links = visitLinks(visit.copy(drivers = remaining), roster, results + portraitRanks(club, extra))
        if (links.isNotEmpty()) {
            publish(links)
            found += links.mapNotNull { it.id }
        }
    }
}

// Do not change the underlying timing board or use inferred photos to start the voice engineer.
internal data class LivePortrait(val id: String, val name: String, val kart: String?, val best: Int?, val person: String?) {
    constructor(row: LiveRow) : this(row.id, row.name, row.kart, row.best, row.person)
}

internal fun livePortraitLinks(club: Club, start: Long, keys: List<LivePortrait>, records: List<String>): Map<LivePortrait, String> {
    val drivers = keys.map { Driver("", it.name, it.kart, it.best?.let(::lapTime), null, null, null, emptyList(), person = it.person) }
    val resolved = PilotLinks.enrich(club, drivers, start, records)
    return keys.mapIndexedNotNull { i, key ->
        if (key.person != null || key.kart == null) null else resolved[i].person?.let { key to it }
    }.toMap()
}

@Composable
internal fun livePortraits(board: Board?): Map<LivePortrait, String> {
    val book = LocalPilots.current
    val start = board?.started ?: return emptyMap()
    if (board.phase == null || !book.signedIn || !board.fresh(System.currentTimeMillis()) ||
        board.rows.none { it.person == null && it.best != null && it.kart != null }) return emptyMap()
    val keys = remember(board.rows) { board.rows.map(::LivePortrait) }
    return key(book, board.raceID, start) {
        var links by remember { mutableStateOf(emptyMap<LivePortrait, String>()) }
        var records by remember { mutableStateOf(emptyList<String>()) }
        // Passing updates can arrive faster than the leaderboard. Only restart the network
        // request when the race changes or finishes, then match the newest standings.
        val finished = board.state == BoxPhase.FINISHED
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle, finished) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                do {
                    optionalPortraitEvidence { book.liveRankings(board) }?.let { records = it }
                    if (!finished) delay(60_000)
                } while (!finished)
            }
        }
        LaunchedEffect(keys, records) {
            val current = records
            links = optionalPortraitEvidence {
                withContext(Dispatchers.Default) { livePortraitLinks(book.club, start, keys, current) }
            }.orEmpty()
        }
        links
    }
}
