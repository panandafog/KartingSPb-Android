package com.panandafog.karting

import androidx.compose.runtime.*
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
    if (verified.publicId != id) return null
    return PilotRow(id, person, driver.name, record.name)
}

private suspend fun <T> optionalPortraitEvidence(load: suspend () -> T): T? = try {
    load()
} catch (e: CancellationException) { throw e }
catch (_: Exception) { null }

internal suspend fun verifiedHistory(club: Club, unresolved: List<Driver>, raw: List<String>): List<PilotRow> {
    val results = withContext(Dispatchers.Default) {
        raw.flatMap { optionalPortraitEvidence { BoxRank.decode(club, it) }.orEmpty() }.distinct()
    }
    val names = results.filter { it.person != null && it.kart != null }.mapNotNull { it.name.aliasKey() }.toSet()
    val targets = unresolved.filter { driver -> driver.publicId != null && driver.names().any { it in names } }
        .distinctBy { it.publicId }.take(12)
    val proofs = mutableMapOf<Long, List<Driver>>()
    val links = mutableListOf<PilotRow>()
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
        for ((driver, profile) in profiles) {
            if (profile == null) continue
            for ((heat, record) in historyCandidates(driver, profile, results)) {
                if (heat.id !in proofs && proofs.size >= 8) continue
                val roster = proofs[heat.id] ?: optionalPortraitEvidence { Archive.results(club, heat.id) }
                    .orEmpty().also { proofs[heat.id] = it }
                val match = confirmedPilot(driver, record, roster) ?: continue
                links += match
                break
            }
        }
    }
    return links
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
        LaunchedEffect(keys, board.state == BoxPhase.FINISHED) {
            val records = optionalPortraitEvidence { book.liveRankings(board) } ?: return@LaunchedEffect
            links = optionalPortraitEvidence {
                withContext(Dispatchers.Default) { livePortraitLinks(book.club, start, keys, records) }
            }.orEmpty()
        }
        links
    }
}
