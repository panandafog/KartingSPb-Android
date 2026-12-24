package com.panandafog.karting

import android.content.Context
import androidx.core.content.edit
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.*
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

// One per club, recreated on an account change. Private history and account details stay in memory.
internal class PilotBook(context: Context, val club: Club, val account: BoxAccount) {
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
    private val facts = linkedMapOf<Pair<Long, Long>, JSONObject>()
    private val lock = Mutex()
    private val loadLock = Mutex()
    val target = account.signedIn(club)
    val signedIn = target != null
    private var owner by mutableStateOf<PilotRow?>(null)
    val ownerPerson get() = owner?.person
    val myArchiveId get() = if (signedIn) rows.singleOrNull { it.me && it.person == owner?.person && it.person != null }?.id else selected?.id
    val identified get() = signedIn || selected?.id != null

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
    // Both ranking tabs share these results. Replacing the signed-in book clears them.
    val leaderboard = Snapshots<Int, List<BoxRank>>(3, budget = 6000, weight = { it.size })
    private val periods = mutableMapOf<Int, String>()

    suspend fun ranking(days: Int): List<BoxRank> {
        val raw = account.rankings(target ?: throw IOException("Sign in required"), days)
        val list = withContext(Dispatchers.Default) { BoxRank.decode(club, raw) }
        lock.withLock {
            periods[days] = raw
            rebuild()
        }
        return list
    }
    private val raceRecords = linkedMapOf<Long, List<String>>()
    private var indexRecords = emptyList<String>()
    private val searched = linkedSetOf<Long>()
    private var history: String? = null
    var personalRaces by mutableStateOf(emptyList<PersonalRace>())
        private set
    // Keep only verified participants from opened protocols, scoped to this club and sign-in.
    var participants by mutableStateOf(emptyMap<String, List<PilotAppearance>>())
        private set
    private var loaded = false
    var rows by mutableStateOf(favorites)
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

    suspend fun load(older: Boolean = false, refresh: Boolean = false, ranking: List<Record>? = null) = loadLock.withLock {
        if (loaded && !older && !refresh) return@withLock
        val cursor = if (older) next ?: return@withLock else null
        loading = true
        unavailable = emptySet()
        try {
            optional(R.string.public_archive) {
                val page = withContext(Dispatchers.IO) {
                    val url = club.requests.archive(0, cursor, publicCatalog = true).url
                    val html = PublicReads.load(club, url).decodeToString()
                    JSONObject(club.directory(JSONObject().put("operation", "recent").put("html", html).put("cursor", cursor)))
                }
                page.getJSONArray("rows").objects().map(PilotRow::decode).forEach { add(it) }
                next = page.optLong("next").takeIf { it > 0 }
            }
            if (!older) {
                optional(R.string.rankings) {
                    (ranking ?: PublicTiming.ranking(club, false, 14)).forEach { add(PilotRow(it.id, null, it.name)) }
                }
                lock.withLock { rebuild() }
                if (target != null) {
                    optional(R.string.profile) { account.member(target) }?.let { owner = PilotRow(null, it.personId, it.name, it.alias) }
                    optional(R.string.box_ranking) { account.rankings(target) }?.let { records = it }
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

    suspend fun observe(race: Race, drivers: List<Driver>, fetchRankings: Boolean = true) {
        val timestamp = runCatching {
            LocalDateTime.parse(race.date + " " + race.time, DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
                .atZone(ZoneId.of("Europe/Moscow")).toEpochSecond()
        }.getOrNull()
        observe(race.id, timestamp, drivers, fetchRankings)
    }

    suspend fun observe(heat: Long, timestamp: Long?, drivers: List<Driver>, fetchRankings: Boolean = true) = lock.withLock {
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
        if (fetchRankings && drivers.any { it.publicId != null && it.best != null }) rankingsFor(started)
    }

    private suspend fun rankingsFor(started: Long): List<String> {
        val session = target ?: return emptyList()
        raceRecords[started]?.let { return it }
        val rankings = optional(R.string.box_ranking) { account.raceRankings(session, started) } ?: return emptyList()
        lock.withLock {
            raceRecords[started] = rankings
            if (raceRecords.size > 8) raceRecords.remove(raceRecords.keys.first())
            searched.add(started)
            if (searched.size > 512) searched.remove(searched.first())
            rebuild()
        }
        return rankings
    }

    suspend fun identify(race: PersonalRace, drivers: List<Driver>, personal: Boolean = false): List<Driver> = coroutineScope {
        val start = race.start?.atZone(ZoneId.of("Europe/Moscow"))?.toEpochSecond()
        val records = async {
            if (start != null && drivers.any { it.person == null && it.best != null }) rankingsFor(start)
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
            participants = (participants - race.id).entries.toList().takeLast(99).associate { it.toPair() } +
                (race.id to resolved.mapNotNull(PilotAppearance::from))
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
            .put("raceRecords", JSONArray(raceRecords.values.flatten() + indexRecords + periods.values))
            .put("facts", JSONArray(facts.values.toList())).put("owner", owner?.json())
            .put("selected", selected?.json()).put("records", records).put("history", history)
        rows = withContext(Dispatchers.IO) {
            if (!club.usesBox) return@withContext JSONArray(club.directory(input)).objects().map(PilotRow::decode)
            evidence.restore()
            evidence.remember(matches)
            evidence.prepare(input)
            val result = JSONObject(club.directory(input))
            evidence.store(result)
            result.getJSONArray("rows").objects().map(PilotRow::decode)
        }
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
            observe(race, drivers)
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
        if (query.isBlank()) return@withContext all
        val input = JSONObject().put("operation", "filter").put("rows", JSONArray(all.map { it.json() })).put("query", query)
        val indices = JSONArray(club.directory(input))
        List(indices.length()) { all[indices.getInt(it)] }
    }

    suspend fun toggleFavorite(row: PilotRow) = lock.withLock {
        val current = rows.firstOrNull { it.same(row) } ?: row
        val rest = favorites.filterNot { it.same(current) }
        favorites = if (rest.size == favorites.size) rest + current.copy(favorite = true) else rest
        prefs.edit { putString("favorites", JSONArray(favorites.map { it.json() }).toString()) }
        rebuild()
    }

    suspend fun toggleMe(row: PilotRow) = lock.withLock {
        if (signedIn || row.id == null) return@withLock
        selected = if (selected?.id == row.id) null else PilotRow(row.id, null, row.name)
        prefs.edit { putString("me", selected?.json()?.toString()) }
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
        photos[person] = image
        portraitRevision++
    }

    private val missingPhotos = LruCache<String, Long>(128)
    private val photos = Snapshots<String, Bitmap>(64, lifetime = 300_000,
        budget = 4 * 1024 * 1024, weight = { it.allocationByteCount })

    fun cachedPortrait(person: String): Bitmap? = photos[person]

    // A podium and a standings row can request the same photo in the same frame.
    private val photoLocks = Array(8) { Mutex() }

    suspend fun portrait(person: String): Bitmap? =
        photoLocks[Math.floorMod(person.hashCode(), photoLocks.size)].withLock { loadPortrait(person) }

    private suspend fun loadPortrait(person: String): Bitmap? {
        val session = target ?: return null
        photos[person]?.let { return it }
        if ((missingPhotos.get(person) ?: 0L) > android.os.SystemClock.elapsedRealtime()) return null
        val result = try {
            val bytes = account.portrait(session, person)
            val photo = withContext(Dispatchers.Default) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth !in 1..2048 || bounds.outHeight !in 1..2048) return@withContext null
                bounds.inJustDecodeBounds = false
                bounds.inSampleSize = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / bounds.inSampleSize > 768) bounds.inSampleSize *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            }
            photos[person]?.let { return it }
            if (photo != null) photos[person] = photo
            photo
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { null }
        if (result == null) missingPhotos.put(person, android.os.SystemClock.elapsedRealtime() + 60_000)
        return result
    }
}
