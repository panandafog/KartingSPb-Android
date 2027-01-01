package com.panandafog.karting

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

// Call inside a key scoped to the club, account and pilot. A failed request can
// resume on a page refresh or foreground transition without reloading successful rows.
@Composable
internal fun rememberPortrait(preview: Bitmap? = null, retry: Int = 0, load: suspend () -> Bitmap?): Bitmap? {
    var image by remember { mutableStateOf<Bitmap?>(null) }
    if (image == null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle, LocalPageRefresh.current, retry) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                if (image == null) image = load()
            }
        }
    }
    return image ?: preview
}

internal suspend fun <T> optionalPortraitEvidence(load: suspend () -> T): T? = try {
    load()
} catch (e: CancellationException) { throw e }
catch (_: Exception) { null }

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

internal fun rosterRows(drivers: List<Driver>) = JSONArray(drivers.map {
    JSONObject().put("id", it.publicId).put("name", it.name).put("alias", it.nickname)
        .put("person", it.person).put("best", it.best).put("kart", it.bestKart ?: it.kart)
})

// All matching and stopping rules live in KartingCore. This object holds only
// the current lookup's inputs and translates the next requested read for JNI.
internal class PortraitLookup(
    private val club: Club, current: Long?, publicRace: Boolean, race: String? = null
) {
    private val state = JSONObject().put("scope", when {
        current == null -> "profile"
        publicRace -> "publicRace"
        else -> "personalRace"
    }).put("race", race)
    private val records = linkedSetOf<String>()
    private val proofs = JSONArray()
    private val requested = JSONArray()
    private val input = JSONObject().put("operation", "lookup").put("lookup", state).put("start", current)

    private fun pilots(drivers: List<Driver>) = JSONArray(drivers.map {
        PilotRow(it.publicId, null, it.name, it.nickname).json()
    })

    private fun read() = JSONObject(club.directory(input))
    private fun JSONArray.longs() = List(length()) { getLong(it) }

    fun related(drivers: List<Driver>, history: String): List<String> {
        input.put("rows", pilots(drivers)).put("history", history)
        val result = try { read() } finally { input.remove("history") }
        val races = result.getJSONArray("related")
        return List(races.length()) { races.getString(it) }
    }

    fun select(drivers: List<Driver>, raw: List<String>): Pair<Int, List<Driver>> {
        records.addAll(raw)
        input.put("rows", pilots(drivers)).put("raceRecords", JSONArray(records))
        val plan = read()
        val targets = plan.getJSONArray("targets").longs().map { id -> drivers.first { it.publicId == id } }
        input.put("rows", pilots(targets))
        return plan.getInt("budget") to targets
    }

    private fun profiles(values: Map<Driver, PilotProfile>) {
        state.put("profiles", JSONArray(values.map { (driver, profile) ->
            JSONObject().put("id", driver.publicId).put("days", JSONArray(profile.activityDays))
                .put("results", JSONArray(profile.heats.mapNotNull { heat ->
                    val date = heat.timestamp ?: return@mapNotNull null
                    JSONObject().put("id", heat.id).put("date", date).put("kart", heat.kart)
                        .put("best", displayedLap(heat.best))
                }))
        }))
    }

    fun days(values: Map<Driver, PilotProfile>, targets: List<Driver>): List<Pair<Long, List<Driver>>> {
        profiles(values)
        return read().getJSONArray("days").objects().map { day ->
            val ids = day.getJSONArray("drivers").longs()
            day.getLong("date") to targets.filter { it.publicId in ids }
        }
    }

    suspend fun resolve(
        values: Map<Driver, PilotProfile>,
        load: suspend (Long) -> List<Driver>?,
        visitRecords: suspend (Long) -> List<String>
    ): List<PilotRow> {
        profiles(values)
        state.put("proofs", proofs).put("requested", requested)
        while (true) {
            currentCoroutineContext().ensureActive()
            val step = read()
            step.optJSONArray("links")?.let { return it.objects().map(PilotRow::decode) }
            val date = step.getLong("date")
            if (step.has("heat")) {
                val id = step.getLong("heat")
                val roster = optionalPortraitEvidence { load(id) }
                proofs.put(JSONObject().put("id", id).put("date", date).put("rows", roster?.let(::rosterRows)))
            } else {
                requested.put(date)
                records.addAll(optionalPortraitEvidence { visitRecords(date) }.orEmpty())
                input.put("raceRecords", JSONArray(records))
            }
        }
    }
}

internal suspend fun verifiedHistory(
    club: Club, lookup: PortraitLookup, unresolved: List<Driver>, raw: List<String>,
    visitRecords: suspend (Long) -> List<String>
): List<PilotRow> {
    val (budget, targets) = withContext(Dispatchers.Default) { lookup.select(unresolved, raw) }
    if (targets.isEmpty()) return emptyList()
    return withContext(PortraitReads(budget)) {
        val profiles = linkedMapOf<Driver, PilotProfile>()
        for (batch in targets.chunked(3)) {
            val loaded = coroutineScope {
                batch.map { driver -> async {
                    val id = checkNotNull(driver.publicId)
                    val profile = PublicSnapshots.profiles[club to id]?.firstOrNull()
                        ?: optionalPortraitEvidence { PublicTiming.profile(club, id) }?.also {
                            PublicSnapshots.profiles[club to id] = listOf(it)
                        }
                    driver to profile
                } }.awaitAll()
            }
            for ((driver, profile) in loaded) if (profile != null) profiles[driver] = profile
        }
        val days = withContext(Dispatchers.Default) { lookup.days(profiles, targets) }
        for ((day, drivers) in days) {
            val listed = optionalPortraitEvidence { club.calendarHeats(day, drivers) } ?: continue
            listed.forEach { (driver, heats) ->
                val profile = profiles[driver] ?: PilotProfile(driver.name, null, null, emptyList())
                profiles[driver] = profile.copy(heats = profile.heats + heats)
            }
        }
        withContext(Dispatchers.Default) {
            lookup.resolve(profiles, { Archive.results(club, it, publicCatalog = true) }, visitRecords)
        }
    }
}

internal data class LivePortrait(val id: String, val name: String, val kart: String?, val best: Int?, val person: String?) {
    constructor(row: LiveRow) : this(row.id, row.name, row.kart, row.best, row.person)
}

internal fun LiveRow.portraitPerson(
    owner: String?, pilots: List<PilotRow>, portraits: Map<LivePortrait, String>
): String? {
    person?.let { return it }
    owner?.let { return it }
    // A public archive ID alone doesn't mean the club profile is already linked.
    if (publicId != null) pilots.singleOrNull { it.id == publicId }?.person?.let { return it }
    return portraits[LivePortrait(this)]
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
    return key(book, board.heatKey, start) {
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
