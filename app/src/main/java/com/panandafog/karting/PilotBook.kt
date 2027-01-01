package com.panandafog.karting

import android.content.Context
import androidx.core.content.edit
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun Club.directory(input: JSONObject): String =
    NativeArchive.directory(input.toString().encodeToByteArray(), key)?.decodeToString()
        ?: throw IOException("Invalid directory data")

internal data class PilotRow(
    val id: Long?, val person: String?, val name: String, val alias: String? = null,
    val best: Int? = null, val wins: Int? = null, val me: Boolean = false, val favorite: Boolean = false
) {
    val key get() = id?.let { "a:$it" } ?: "b:$person"
    fun json() = JSONObject().put("id", id).put("person", person).put("name", name)
        .put("alias", alias).put("favorite", favorite)

    fun same(other: PilotRow) = (id != null && id == other.id) || (person != null && person == other.person)

    companion object {
        fun decode(o: JSONObject) = PilotRow(o.optLong("id").takeIf { it > 0 }, o.value("person"),
            o.optString("name"), o.value("alias"), o.positive("best"), o.positive("wins"),
            o.optBoolean("me"), o.optBoolean("favorite"))
    }
}

internal val LocalPilots = staticCompositionLocalOf<PilotBook> { error("No active club") }

private val archiveClock = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
internal fun Race.archiveStart() = runCatching {
    LocalDateTime.parse("$date $time", archiveClock).atZone(ProgressRun.moscow).toEpochSecond()
}.getOrNull()

// One per club, recreated on an account change. Private history and account details stay in memory.
internal class PilotBook(context: Context, val club: Club, val account: BoxAccount) {
    private val appContext = context.applicationContext
    val radioScope = Any()
    private val prefs = context.getSharedPreferences("pilots-" + club.key, Context.MODE_PRIVATE)
    private val evidence = PilotEvidence(context.cacheDir, club)
    val historyStore = LiveHub.history(context, club)
    private var choices = PilotChoices.read(prefs.getString("choices", null))
    private val members = linkedMapOf<String, PilotRow>()
    private var favorites = runCatching {
        JSONArray(prefs.getString("favorites", "[]")).objects().map(PilotRow::decode)
    }.getOrDefault(emptyList())
    private var selected by mutableStateOf(prefs.getString("me", null)?.let {
        runCatching { PilotRow.decode(JSONObject(it)) }.getOrNull()
    })
    private val seeds = linkedMapOf<Long, PilotRow>()
    private var archiveDirty = false
    val rosters = ArchiveRosters(context.cacheDir, club)
    val directoryRankings = DirectoryRankings(club)
    private val facts = linkedMapOf<Pair<Long, Long>, JSONObject>()
    private val lock = Mutex()
    private val loadLock = Mutex()
    val target = account.signedIn(club)
    val signedIn = target != null
    private var owner by mutableStateOf<PilotRow?>(null)
    val ownerPerson get() = owner?.person
    val myArchiveId get() = if (signedIn) rows.singleOrNull { it.me && it.person == owner?.person && it.person != null }?.id else selected?.id
    val identified get() = signedIn || selected?.id != null

    // A one-shot read for the engineer. Never persist an inferred link or change link preferences.
    suspend fun previousEngineerId(person: String): Long? {
        val session = target ?: return null
        val revision = account.sessionScope(club)
        val cached = lock.withLock {
            withContext(Dispatchers.IO) { evidence.restore(); evidence.index }
        }
        return withContext(PortraitReads(18)) {
            previousEngineerPilot(club, person, cached, rankings = {
                if (account.sessionScope(club) === revision) account.rankings(session, 7) else null
            }, history = { Archive.races(club, it, publicCatalog = true).races },
                drivers = { Archive.results(club, it, publicCatalog = true) })
        }?.takeIf { account.sessionScope(club) === revision }
    }

    fun acceptsEngineerId(person: String, id: Long): Boolean {
        fun conflicts(row: PilotRow) = row.id == id && row.person != null && row.person != person
        return (ownerPerson == null || ownerPerson == person) && rows.none(::conflicts) &&
            choices.links.none { conflicts(it) || (it.person == person && it.id != id) }
    }

    suspend fun ownerId(): String? {
        if (target != null && owner == null) {
            val info = account.member(target)
            lock.withLock {
                owner = PilotRow(null, info.personId, info.name, info.alias)
                rebuild()
            }
        }
        return owner?.person
    }
    private var records: String? = null
    private var recordsAt = 0L
    // Both ranking tabs share these results. Replacing the signed-in book clears them.
    val leaderboard = Snapshots<Int, List<BoxRank>>(3, budget = 6000, weight = { it.size })
    private val periods = mutableMapOf<Int, String>()
    private val liveLock = Mutex()
    private data class LiveQuery(val race: String?, val start: Long, val finished: Boolean)
    private val liveCache = Snapshots<LiveQuery, List<String>>(1, lifetime = 60_000)

    // The race detector and the visible Live tab share one request per minute.
    suspend fun liveRankings(board: Board): List<String> = liveLock.withLock {
        val session = target ?: return@withLock emptyList()
        val start = board.started ?: return@withLock emptyList()
        val key = LiveQuery(board.heatKey, start, board.state == BoxPhase.FINISHED)
        liveCache[key] ?: liveCache.refresh(key) { account.raceRankings(session, start) }
    }

    suspend fun ranking(days: Int): List<BoxRank> {
        val raw = account.rankings(target ?: throw IOException("Sign in required"), days)
        val list = withContext(Dispatchers.Default) { BoxRank.decode(club, raw) }
        lock.withLock {
            periods[days] = raw
            rebuild()
        }
        return list
    }
    private data class RaceQuery(val start: Long, val end: Long, val raceID: String?)
    private val raceRecords = linkedMapOf<RaceQuery, List<String>>()
    private var indexRecords = emptyList<String>()
    private val searched = linkedSetOf<Long>()
    private var history: String? = null
    var personalRaces by mutableStateOf(emptyList<PersonalRace>())
        private set
    // The book belongs to one club and one sign-in. Search data never goes to disk.
    val protocolRosters = Snapshots<String, List<ProtocolPilot>>(256, budget = 6000, weight = { it.size })

    private val sessionAtCreation = account.sessionScope(club)
    fun checkSearchScope() {
        if (sessionAtCreation !== account.sessionScope(club) || target == null || !account.canRestore(target)) {
            throw CancellationException()
        }
    }
    fun rememberProtocols(index: ProtocolIndex, recentOnly: Boolean) {
        checkSearchScope()
        if (!recentOnly && !index.historyError) personalRaces = index.races
        val latest = personalRaces.take(100).mapTo(mutableSetOf()) { it.id }
        // A refresh publishes partial batches. Keep previous successful lookups until
        // an updated list arrives for that race or the race leaves the current history.
        searchParticipants = buildMap {
            for (id in latest) {
                val people = index.rosters[id]?.mapNotNull { it.appearance } ?: searchParticipants[id]
                if (people != null) put(id, people)
            }
        }
    }

    // Full results take precedence over a name-only roster when both are available.
    private var searchParticipants by mutableStateOf(emptyMap<String, List<PilotAppearance>>())
    private var openedParticipants by mutableStateOf(emptyMap<String, OpenedRoster>())
    val participants by derivedStateOf {
        searchParticipants + openedParticipants.mapValues { (id, opened) ->
            opened.withRoster(searchParticipants[id].orEmpty())
        }
    }
    private var loaded = false
    var rows by mutableStateOf(favorites)
        private set
    var unidentified by mutableStateOf(emptyList<UnidentifiedRanking>())
        private set
    var next by mutableStateOf<Long?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var unavailable by mutableStateOf(emptySet<Int>())
        private set

    private suspend fun <T> optional(source: Int, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        unavailable = unavailable + source
        null
    }

    suspend fun includeArchive(pilots: List<PilotRow>) = lock.withLock {
        for (row in pilots) {
            val id = row.id ?: continue
            val known = seeds[id]
            if (known == null || (known.alias == null && !row.alias.isNullOrBlank())) {
                add(known?.copy(alias = row.alias) ?: row)
                archiveDirty = true
            }
        }
        if (archiveDirty) rebuild()
    }

    suspend fun loadDirectory(refresh: Boolean = false) {
        val session = target ?: return
        var settings: String? = null
        val now = System.currentTimeMillis() / 1000
        val cached = buildMap {
            if (now - recordsAt in 0 until 600) records?.let { put(DirectoryWindow.ALL, it) }
            if (leaderboard[14] != null) periods[14]?.let { put(DirectoryWindow.FORTNIGHT, it) }
            if (leaderboard[1] != null) periods[1]?.let { put(DirectoryWindow.TODAY, it) }
        }
        optional(R.string.box_ranking) {
            directoryRankings.load(now, refresh, cached, read = { slice, cutoff ->
                checkSearchScope()
                val config = settings ?: account.directorySettings(session).also { settings = it }
                checkSearchScope()
                account.directoryRecords(session, config, slice, cutoff)
            }) {
                lock.withLock {
                    checkSearchScope()
                    rebuild()
                }
            }
        }
    }

    suspend fun load(older: Boolean = false, refresh: Boolean = false, ranking: List<Record>? = null) = loadLock.withLock {
        if (loaded && !older && !refresh) return@withLock
        val cursor = if (older) next ?: return@withLock else null
        loading = true
        unavailable = emptySet()
        try {
            optional(R.string.public_archive) {
                val page = club.publicPilotPage(cursor)
                page.rows.forEach { add(it) }
                next = page.next
                if (!older) rosters.latest(page)
            }
            if (!older) {
                optional(R.string.rankings) {
                    (ranking ?: PublicTiming.ranking(club, false, 14)).forEach { add(PilotRow(it.id, null, it.name)) }
                }
                lock.withLock { rebuild() }
                if (target != null) {
                    optional(R.string.profile) { account.member(target) }?.let { owner = PilotRow(null, it.personId, it.name, it.alias) }
                    optional(R.string.box_ranking) { account.rankings(target) }?.let {
                        records = it
                        recordsAt = System.currentTimeMillis() / 1000
                    }
                    optional(R.string.mine) {
                        val raw = account.personalHistory(target)
                        personalRaces = withContext(Dispatchers.Default) { PersonalResults.history(club.key, raw) }
                        history = raw
                    }
                }
            }
            lock.withLock { rebuild() }
            loaded = unavailable.isEmpty()
        } finally { loading = false }
    }

    private fun add(row: PilotRow) {
        val id = row.id ?: return
        val previous = seeds[id]
        seeds[id] = row.copy(alias = row.alias ?: previous?.alias ?: previous?.name?.takeIf { it != row.name })
    }

    private fun fact(id: Long, heat: Long, name: String, kart: String?, best: String, time: Long) {
        facts[id to heat] = JSONObject().put("id", id).put("heat", heat).put("name", name)
            .put("kart", kart).put("best", best).put("time", time)
        if (facts.size > 1500) facts.remove(facts.keys.first())
    }

    suspend fun observe(id: Long, profile: PilotProfile) = lock.withLock {
        add(PilotRow(id, null, profile.name))
        for (heat in profile.heats) heat.timestamp?.let { fact(id, heat.id, profile.name, heat.kart, heat.best, it) }
        rebuild()
    }

    suspend fun observe(race: Race, drivers: List<Driver>, fetchRankings: Boolean = true,
                        verifyHistory: Boolean = true) {
        observe(race.id, race.archiveStart(), drivers, fetchRankings, verifyHistory)
    }

    suspend fun observe(heat: Long, timestamp: Long?, drivers: List<Driver>, fetchRankings: Boolean = true,
                        verifyHistory: Boolean = true) = lock.withLock {
        for (driver in drivers) {
            val id = driver.publicId ?: continue
            add(PilotRow(id, null, driver.name, driver.nickname))
            if (driver.best != null && timestamp != null) {
                fact(id, heat, driver.nickname ?: driver.name, driver.bestKart ?: driver.kart, driver.best, timestamp)
            }
        }
        val matched = if (club.usesBox && timestamp != null) {
            historyStore.load()
            val saved = historyStore.nearby(timestamp)
            withContext(Dispatchers.Default) { finishPairs(club, saved, timestamp, drivers) }
        } else emptyList()
        rebuild(matched)
        timestamp
    }?.let { started ->
        if (fetchRankings && drivers.any { it.publicId != null && it.best != null }) {
            val records = rankingsFor(started, drivers)
            if (records.isNotEmpty()) {
                val enriched = optional(R.string.box_ranking) {
                    withContext(Dispatchers.Default) { PilotLinks.enrich(club, drivers, started, records) }
                }
                if (enriched != null) rememberDrivers(enriched)
            }
            if (verifyHistory) verifyOtherHeats(drivers, started, publicRace = true)
        }
    }

    private suspend fun rankingsFor(started: Long, drivers: List<Driver> = emptyList(), raceID: String? = null): List<String> {
        val session = target ?: return emptyList()
        val key = RaceQuery(started, PilotLinks.raceEnd(started, drivers), raceID)
        raceRecords[key]?.let { return it }
        val rankings = optional(R.string.box_ranking) {
            account.protocolRankings(session, started, key.end, raceID)
        } ?: return emptyList()
        lock.withLock {
            raceRecords[key] = rankings
            if (raceRecords.size > 8) raceRecords.remove(raceRecords.keys.first())
            searched.add(started)
            if (searched.size > 512) searched.remove(searched.first())
            rebuild()
        }
        return rankings
    }

    suspend fun verifyProtocol(race: PersonalRace, drivers: List<Driver>) {
        val start = race.start?.atZone(ProgressRun.moscow)?.toEpochSecond() ?: return
        verifyOtherHeats(drivers, start, race = race.id)
    }

    private val visits = Snapshots<Long, List<String>>(8, budget = 1_000_000, weight = { list -> list.sumOf { it.length } })
    private val visitLock = Mutex()
    private val preceding = Snapshots<Pair<Long, String?>, List<String>>(8, budget = 1_000_000, weight = { list -> list.sumOf { it.length } })

    private suspend fun verifyOtherHeats(drivers: List<Driver>, current: Long?, publicRace: Boolean = false, race: String? = null) {
        val session = target ?: return
        val unresolved = drivers.filter { d ->
            d.publicId != null && d.person == null && rows.none { it.id == d.publicId && it.person != null }
        }
        if (unresolved.isEmpty()) return
        val revision = account.sessionScope(club)
        val lookup = PortraitLookup(club, current, publicRace, race)
        withTimeoutOrNull(15_000) {
            val related = if (current == null) emptyList() else withTimeoutOrNull(5_000) {
                relatedLinks(session, lookup, unresolved)
            }.orEmpty()
            if (account.sessionScope(club) !== revision) return@withTimeoutOrNull
            val remaining = unresolved.filter { driver -> related.none { it.id == driver.publicId } }
            if (related.isNotEmpty()) lock.withLock { rebuild(related) }
            if (remaining.isEmpty()) return@withTimeoutOrNull
            val earlier = current?.let { start ->
                val key = start to race
                withTimeoutOrNull(4_000) {
                    optionalPortraitEvidence {
                        visitLock.withLock {
                            preceding[key] ?: preceding.refresh(key) { account.protocolRankings(session, start, start, race, preceding = true) }
                        }
                    }
                }
            }.orEmpty()
            if (account.sessionScope(club) !== revision) return@withTimeoutOrNull
            val available = raceRecords.values.flatten() + periods.values + indexRecords + listOfNotNull(records) +
                directoryRankings.lapRecords() + directoryRankings.supplementary() + earlier
            val links = optionalPortraitEvidence {
                verifiedHistory(club, lookup, remaining, available) { start ->
                    visitLock.withLock {
                        visits[start] ?: visits.refresh(start) { account.visitRankings(session, start) }
                    }
                }
            }.orEmpty()
            if (links.isNotEmpty()) lock.withLock {
                if (account.sessionScope(club) === revision) rebuild(links)
            }
        }
    }

    private suspend fun relatedLinks(session: BoxClub, lookup: PortraitLookup, targets: List<Driver>): List<PilotRow> {
        val raw = history ?: optionalPortraitEvidence { account.personalHistory(session) } ?: return emptyList()
        val nearby = optionalPortraitEvidence {
            withContext(Dispatchers.Default) {
                val races = PersonalResults.history(club.key, raw).associateBy { it.id }
                lookup.related(targets, raw).mapNotNull { races[it] }
            }
        }.orEmpty()
        return nearby.flatMap { race ->
            optionalPortraitEvidence {
                val start = race.start?.atZone(ProgressRun.moscow)?.toEpochSecond() ?: return@optionalPortraitEvidence emptyList()
                val drivers = account.results(session, race)
                val archived = PilotLinks.forHeat(club, race, drivers).drivers
                val matching = archived.filter { row -> row.publicId != null && targets.any { it.publicId == row.publicId } }
                if (matching.isEmpty()) return@optionalPortraitEvidence emptyList()
                val key = RaceQuery(start, PilotLinks.raceEnd(start, drivers), race.id)
                val rawRanks = raceRecords[key] ?: optionalPortraitEvidence {
                    account.protocolRankings(session, start, key.end, race.id)
                }.orEmpty()
                val ranked = withContext(Dispatchers.Default) {
                    PilotLinks.enrich(club, archived.map { it.copy(person = null) }, start, rawRanks)
                }
                archived.zip(ranked).mapNotNull { (row, rank) ->
                    if (row !in matching || (row.person != null && rank.person != null && row.person != rank.person)) null
                    else row.copy(person = row.person ?: rank.person).verifiedPair()
                }
            }.orEmpty()
        }
    }

    suspend fun lookupPortrait(id: Long, profile: PilotProfile) {
        if (!signedIn || rows.any { it.id == id && it.person != null }) return
        val row = rows.firstOrNull { it.id == id }
        val driver = Driver("", row?.name ?: profile.name, null, null, null, null, null,
            emptyList(), publicId = id, nickname = row?.alias)
        verifyOtherHeats(listOf(driver), null)
    }

    suspend fun identify(race: PersonalRace, drivers: List<Driver>, personal: Boolean = false): List<Driver> = coroutineScope {
        val start = race.start?.atZone(ZoneId.of("Europe/Moscow"))?.toEpochSecond()
        val records = async {
            if (start != null && drivers.any { it.person == null && it.best != null }) rankingsFor(start, drivers, race.id.takeIf { personal })
            else emptyList()
        }
        val linked = PilotLinks.forHeat(club, race, drivers)
        linked.archive?.let { observe(it, linked.roster, fetchRankings = false) }
        val data = records.await()
        val enriched = if (start == null || data.isEmpty()) linked.drivers else {
            optional(R.string.box_ranking) {
                withContext(Dispatchers.Default) { PilotLinks.enrich(club, linked.drivers, start, data) }
            } ?: linked.drivers
        }
        rememberDrivers(enriched)
        // Respect manual links, exclusions and ambiguous results when a public profile exists.
        val resolved = enriched.map { driver ->
            val id = driver.publicId ?: return@map driver
            driver.copy(person = rows.singleOrNull { it.id == id }?.person)
        }
        if (target != null && personal) {
            openedParticipants = (openedParticipants - race.id).entries.toList().takeLast(99).associate { it.toPair() } +
                (race.id to OpenedRoster(resolved.mapNotNull(PilotAppearance::from),
                    enriched.mapNotNullTo(mutableSetOf()) { it.person }))
        }
        resolved
    }

    suspend fun restoreFinishes(finishes: List<LiveFinish>) = lock.withLock {
        members.clear()
        for (finish in finishes) for (driver in finish.drivers) {
            val person = driver.person ?: continue
            members.putIfAbsent(person, PilotRow(null, person, driver.name))
        }
        rebuild()
    }

    suspend fun rememberDrivers(drivers: List<Driver>) = lock.withLock {
        val matches = drivers.mapNotNull { it.verifiedPair() }
        if (matches.isNotEmpty()) rebuild(matches)
    }

    suspend fun rememberLive(id: Long, row: LiveRow) = lock.withLock {
        val person = row.person ?: return@withLock
        rebuild(listOf(PilotRow(id, person, row.name)))
    }

    private suspend fun rebuild(matches: List<PilotRow> = emptyList()) {
        val input = choices.json().put("operation", "directory").put("signedIn", signedIn)
            .put("rows", JSONArray((seeds.values + members.values + favorites + listOfNotNull(selected)).map { it.json() }))
            .put("raceRecords", JSONArray(raceRecords.values.flatten() + indexRecords))
            .put("periodRecords", JSONArray((periods.values + directoryRankings.lapRecords())
                .filterNot { it == records }.distinct()))
            .put("supplementaryRecords", JSONArray(directoryRankings.supplementary()))
            .put("facts", JSONArray(facts.values.toList())).put("owner", owner?.json())
            .put("selected", selected?.json()).put("records", records).put("history", history)
        val (pilots, recordsWithoutId) = withContext(Dispatchers.IO) {
            if (!club.usesBox) {
                val public = JSONArray(club.directory(input)).objects().map(PilotRow::decode)
                return@withContext public to emptyList<UnidentifiedRanking>()
            }
            evidence.restore()
            evidence.remember(matches)
            evidence.prepare(input)
            val result = JSONObject(club.directory(input))
            evidence.store(result)
            result.getJSONArray("rows").objects().map(PilotRow::decode) to UnidentifiedRanking.decode(result)
        }
        rows = pilots
        unidentified = recordsWithoutId
        archiveDirty = false
    }

    suspend fun link(archive: PilotRow, member: PilotRow): Boolean = lock.withLock {
        if (!club.usesBox || rows.any { it.person != null && it.id != null &&
                (it.id == archive.id || it.person == member.person) }) return@withLock false
        choices = choices.connect(archive, member) ?: return@withLock false
        prefs.edit { putString("choices", choices.json().toString()) }
        rebuild()
        true
    }

    suspend fun unlink(row: PilotRow) = lock.withLock {
        val person = row.person ?: return@withLock
        val id = row.id ?: return@withLock
        if (rows.none { it.person == person && it.id == id }) return@withLock
        choices = choices.disconnect(person)
        // A combined favorite must not immediately relink the two profiles.
        favorites = favorites.map { if (it.id == id && it.person == person) it.copy(person = null, alias = null) else it }
        add(PilotRow(id, null, row.name))
        members[person] = PilotRow(null, person, row.alias ?: row.name)
        prefs.edit {
            putString("choices", choices.json().toString())
            putString("favorites", JSONArray(favorites.map { it.json() }).toString())
        }
        rebuild()
    }

    suspend fun lookupOlder(profile: PilotProfile, id: Long) {
        if (target == null) return
        val starts = profile.heats.mapNotNull { it.timestamp }.distinct().filterNot { it in searched }.take(3)
        for (time in starts) {
            if (rows.any { it.id == id && it.person != null }) break
            rankingsFor(time)
        }
    }

    suspend fun refreshIndex(now: Long) {
        val session = target ?: return
        val previous = prefs.getLong("indexCheck", 0)
        if (now - previous in 0 until 86_400_000L) return
        // A cancelled or failed pass should only consume one refresh interval.
        prefs.edit { putLong("indexCheck", now - 86_400_000L + 900_000L) }
        load(refresh = true)
        val plan = prefs.getInt("indexPlan", 0)
        optional(R.string.box_ranking) { account.indexRankings(session, now / 1000, plan) }?.let { slices ->
            lock.withLock {
                indexRecords = slices
                rebuild()
            }
            prefs.edit { putInt("indexPlan", (plan + 1) % 3) }
        }
        val done = prefs.getString("reviewed", "").orEmpty().split(',').filter { it.isNotBlank() }
        val processed = mutableListOf<String>()
        val recent = optional(R.string.public_archive) { Archive.races(club).races }.orEmpty()
        for (race in recent.filterNot { "a${it.id}" in done }.take(2)) {
            val drivers = optional(R.string.public_archive) { Archive.results(club, race.id) } ?: continue
            observe(race, drivers, verifyHistory = false)
            processed += "a${race.id}"
        }
        val races = history?.let { raw ->
            optional(R.string.mine) { withContext(Dispatchers.Default) { PersonalResults.history(club.key, raw) } }
        }.orEmpty()
        val race = races.firstOrNull { it.start != null && "b${it.id}" !in done }
        if (race != null) {
            val drivers = optional(R.string.mine) { account.results(session, race) }
            if (drivers != null) {
                identify(race, drivers)
                processed += "b${race.id}"
            }
        }
        if (processed.isNotEmpty() || unavailable.isEmpty()) prefs.edit {
            putLong("indexCheck", now)
            putString("reviewed", (processed + done).take(32).joinToString(","))
        }
    }

    suspend fun search(all: List<PilotRow>, query: String) = withContext(Dispatchers.Default) {
        club.matchPilotHistory(all, query, rosters.names)
    }

    suspend fun setFavorite(row: PilotRow, favorite: Boolean) = lock.withLock {
        val current = rows.firstOrNull { it.same(row) } ?: row
        if (favorites.any { it.same(current) } == favorite) return@withLock
        favorites = if (favorite) favorites + current.copy(favorite = true) else favorites.filterNot { it.same(current) }
        prefs.edit { putString("favorites", JSONArray(favorites.map { it.json() }).toString()) }
        rebuild()
    }

    suspend fun toggleMe(row: PilotRow) = lock.withLock {
        if (signedIn || row.id == null) return@withLock
        selected = if (selected?.id == row.id) null else PilotRow(row.id, null, row.name)
        prefs.edit { putString("me", selected?.json()?.toString()) }
        WidgetStore.invalidate(appContext, club)
        rebuild()
    }

    fun updateOwner(profile: BoxProfile) {
        owner = PilotRow(null, profile.personId, profile.name, profile.alias)
        loaded = false
    }

    var portraitRevision by mutableIntStateOf(0)
        private set

    fun replacePortrait(person: String, image: Bitmap) {
        missingPhotos.remove(person)
        originals.remove(person)
        photos[person] = image
        portraitRevision++
    }

    private val missingPhotos = LruCache<String, Long>(128)
    private val photos = Snapshots<String, Bitmap>(64, lifetime = 300_000,
        budget = 4 * 1024 * 1024, weight = { it.allocationByteCount })

    // Some venues ignore the requested dimensions. Keep small rows and compressed originals separately.
    private val originals = Snapshots<String, ByteArray>(32, lifetime = 300_000,
        budget = 2 * 1024 * 1024, weight = { it.size })

    fun cachedPortrait(person: String): Bitmap? = photos[person]

    // A thumbnail and a full-size portrait share the same compressed original.
    private val photoLocks = Array(32) { Mutex() }
    private val portraitRequests = PortraitRequests<Pair<String, Boolean>, Bitmap?>(account.viewModelScope, 4)

    suspend fun portrait(person: String, full: Boolean = false): Bitmap? {
        if (!signedIn) return null
        checkSearchScope()
        if (!full) photos[person]?.let { return it }
        return portraitRequests.load(person to full) {
            photoLocks[Math.floorMod(person.hashCode(), photoLocks.size)].withLock {
                checkSearchScope()
                if (!full) photos[person]?.let { return@withLock it }
                val revision = portraitRevision
                val bytes = originals[person] ?: downloadPortrait(person) ?: return@withLock photos[person]
                val image = withContext(Dispatchers.Default) { decodePilotPhoto(bytes, full) }
                checkSearchScope()
                if (revision != portraitRevision || image == null) return@withLock photos[person]
                originals[person] = bytes
                if (!full) photos[person] = image
                image
            }
        }
    }

    private suspend fun downloadPortrait(person: String): ByteArray? {
        val session = target ?: return null
        if ((missingPhotos.get(person) ?: 0L) > android.os.SystemClock.elapsedRealtime()) return null
        val bytes = try {
            account.portrait(session, person)
        } catch (e: CancellationException) { throw e }
        catch (_: Rejected) { return null }
        catch (_: IOException) {
            // A temporary connection failure is not proof that the pilot has no photo.
            delay(500)
            checkSearchScope()
            try { account.portrait(session, person) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { return null }
        } catch (_: Exception) { return null }
        if (bytes.isEmpty()) {
            missingPhotos.put(person, android.os.SystemClock.elapsedRealtime() + 60_000)
            return null
        }
        return bytes
    }
}

// Decode at the requested size before allocating pixels, including for large camera uploads.
internal fun decodePilotPhoto(bytes: ByteArray, full: Boolean): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth !in 1..8192 || options.outHeight !in 1..8192) return null
    val limit = if (full) 768 else 192
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) > limit * options.inSampleSize) options.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}
