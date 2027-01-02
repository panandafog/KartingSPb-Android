package com.panandafog.karting

import android.util.AtomicFile
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal data class PilotPageData(val rows: List<PilotRow>, val heats: List<Long>, val next: Long?)

internal suspend fun Club.publicPilotPage(cursor: Long?): PilotPageData = withContext(Dispatchers.IO) {
    val html = PublicReads.load(this@publicPilotPage, requests.archive(0, cursor, publicCatalog = true).url)
    val page = JSONObject(directory(JSONObject().put("operation", "recent")
        .put("html", html.decodeToString()).put("cursor", cursor)))
    val heats = page.getJSONArray("heats")
    PilotPageData(page.getJSONArray("rows").objects().map(PilotRow::decode),
        List(heats.length()) { heats.getLong(it) }.distinct(), page.optLong("next").takeIf { it > 0 && it != cursor })
}

internal fun Club.decodeRoster(id: Long, data: String): List<PilotRow> {
    val input = JSONObject().put("operation", "publicRoster").put("raceID", id.toString()).put("html", data)
    return JSONArray(directory(input)).objects().map(PilotRow::decode).distinctBy { it.id }
}

internal suspend fun Club.publicRoster(id: Long): List<PilotRow> = withContext(Dispatchers.IO) {
    val url = requests.archive(id, publicCatalog = true).url
    val json = try {
        PublicReads.load(this@publicRoster, url, "application/json")
    } catch (e: ProviderReadFailure) {
        if (e.backoff || !requests.failure(e.status).alternate) throw e
        null
    }
    if (json != null) {
        try {
            return@withContext decodeRoster(id, json.decodeToString())
        } catch (e: IOException) {
            if (!requests.failure(null, malformed = true).alternate) throw e
        }
    }
    ensureActive()
    decodeRoster(id, PublicReads.load(this@publicRoster, url).decodeToString())
}

// Store only public roster fields. The cache is disposable and contains no account or linkage data.
internal class RosterIndex(private val limit: Int = 512 * 1024) {
    private val races = linkedMapOf<Long, List<PilotRow>>()
    private var bytes = 0
    private val costs = mutableMapOf<Long, Int>()
    private var unpublished = emptyList<PilotRow>()
    val rows get() = races.values.flatten()
    operator fun contains(id: Long) = id in races

    private fun encode(id: Long, pilots: List<PilotRow>) = JSONArray().put(id).put(JSONArray(pilots.map {
        JSONArray().put(it.id).put(it.name).put(it.alias)
    }))

    fun record(id: Long, pilots: List<PilotRow>) {
        if (id <= 0 || id in races) return
        val valid = pilots.filter { it.id != null && it.id > 0 && it.name.isNotBlank() }
            .map { PilotRow(it.id, null, it.name, it.alias) }
        val cost = encode(id, valid).toString().encodeToByteArray().size + 1
        if (cost + 2 > limit) return
        while (races.size >= 512 || cost + bytes + 2 > limit) {
            val oldest = races.keys.first()
            races.remove(oldest)
            bytes -= costs.remove(oldest)!!
        }
        costs[id] = cost
        bytes += cost
        races[id] = valid
    }

    fun snapshot() = JSONArray(races.map { (id, pilots) -> encode(id, pilots) }).toString().encodeToByteArray()

    // Keep an interrupted local merge resumable without reading the same heats twice.
    suspend fun publish(progress: suspend (List<PilotRow>) -> Unit, batch: List<PilotRow>? = null) {
        if (batch == null && unpublished.isEmpty()) return
        if (batch != null) unpublished = batch
        progress(unpublished)
        unpublished = emptyList()
    }

    fun restore(data: ByteArray) {
        if (data.size > limit) return
        val entries = JSONArray(data.decodeToString())
        for (i in 0 until entries.length()) {
            val race = entries.getJSONArray(i)
            val pilots = race.getJSONArray(1)
            record(race.getLong(0), List(pilots.length()) { j ->
                val row = pilots.getJSONArray(j)
                PilotRow(row.getLong(0), null, row.getString(1), if (row.isNull(2)) null else row.getString(2))
            })
        }
    }
}

// A page is explicit user work. At most three reads are in flight, independent of changes to the query.
internal suspend fun RosterIndex.scan(ids: List<Long>, load: suspend (Long) -> List<PilotRow>,
                                      progress: suspend (List<PilotRow>) -> Unit): List<Long> {
    publish(progress)
    val pending = ids.distinct().filterNot { it in this }
    val missing = mutableListOf<Long>()
    var failedBatches = 0
    for (batch in pending.chunked(3)) {
        currentCoroutineContext().ensureActive()
        val responses = coroutineScope {
            batch.map { id -> async {
                try { id to load(id) }
                catch (e: CancellationException) { throw e }
                catch (e: ProviderReadFailure) { if (e.status == 429 || e.backoff) throw e else id to null }
                catch (_: IOException) { id to null }
            } }.awaitAll()
        }
        val failed = responses.filter { it.second == null }.map { it.first }
        val found = responses.flatMap { (id, pilots) ->
            if (pilots != null) record(id, pilots)
            pilots.orEmpty()
        }
        missing.addAll(failed)
        publish(progress, found)
        failedBatches = if (failed.size == batch.size) failedBatches + 1 else 0
        if (failedBatches >= 2) {
            missing.addAll(pending.dropWhile { it != batch.last() }.drop(1))
            break
        }
    }
    return missing
}

internal class ArchiveRosters(cache: File, private val club: Club) {
    private val file = AtomicFile(cache.resolve("public-rosters-" + club.key))
    private val mutex = Mutex()
    private var index: RosterIndex? = null
    private var cursor: Long? = null
    private var lastPage: PilotPageData? = null
    private var failedHeats = emptyList<Long>()
    var names by mutableStateOf(emptyList<PilotRow>())
        private set
    private var job: Job? = null
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var complete by mutableStateOf(false)
        private set
    var checked by mutableIntStateOf(0)
        private set
    var started by mutableStateOf(false)
        private set
    var total by mutableIntStateOf(0)
        private set

    fun stop() = job?.cancel()
    fun latest(page: PilotPageData) {
        if (!loading) {
            lastPage = page
            cursor = null
            complete = false
            failedHeats = emptyList()
            failed = false
            started = false
        }
    }

    private suspend fun restored(merge: suspend (List<PilotRow>) -> Unit): RosterIndex {
        index?.let {
            it.publish(merge)
            return it
        }
        val cached = withContext(Dispatchers.IO) {
            runCatching {
                RosterIndex().also { if (file.baseFile.length() in 1..524288L) it.restore(file.readFully()) }
            }.getOrElse { RosterIndex() }
        }
        names = cached.rows
        if (names.isNotEmpty()) merge(names)
        index = cached
        return cached
    }

    // A cached result can also need a fresh directory merge. Let the user retry a
    // bridge or storage failure just like a failed public read.
    private suspend fun restoreOrReport(merge: suspend (List<PilotRow>) -> Unit) = try {
        restored(merge)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        failed = true
        null
    }

    suspend fun restore(merge: suspend (List<PilotRow>) -> Unit) = mutex.withLock { restoreOrReport(merge) }

    suspend fun search(merge: suspend (List<PilotRow>) -> Unit, retry: Boolean = false) = mutex.withLock {
        if (complete && !retry) return@withLock
        val roster = restoreOrReport(merge) ?: return@withLock
        job = currentCoroutineContext().job
        loading = true
        failed = false
        checked = 0
        total = 0
        try {
            val retrying = retry && failedHeats.isNotEmpty()
            if (!retrying) failedHeats = emptyList()
            val page = if (retrying) null else lastPage ?: club.publicPilotPage(cursor).also { lastPage = it }
            if (page != null) merge(page.rows)
            val ids = page?.heats ?: failedHeats
            total = ids.size
            checked = ids.count { it in roster }
            failedHeats = roster.scan(ids, club::publicRoster) { batch ->
                if (batch.isNotEmpty()) {
                    names = roster.rows
                    merge(batch)
                }
                checked = ids.count { it in roster }
            }
            failed = failedHeats.isNotEmpty()
            if (page != null) {
                started = true
                cursor = page.next
                complete = cursor == null
                lastPage = null
            }
        } catch (e: CancellationException) {
            failed = failedHeats.isNotEmpty()
            throw e
        }
        catch (_: Exception) { failed = true }
        finally {
            loading = false
            job = null
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching {
                    val bytes = roster.snapshot()
                    val stream = file.startWrite()
                    try {
                        stream.write(bytes)
                        file.finishWrite(stream)
                    } catch (e: IOException) { file.failWrite(stream) }
                }
            }
        }
    }
}
