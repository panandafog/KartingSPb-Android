package com.panandafog.karting

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class FinishItem(val id: Long, val title: String, val date: String, val count: Int, val best: Int?,
                               val result: PilotResult? = null)

// Only the recent working set used by the live index and kart analysis stays in memory.
// The archive itself has no eviction policy. All access, including migration, is serialized per club.
internal class FinishStore(directory: File, club: Club) {
    private val legacy = AtomicFile(directory.resolve("live-${club.key}.json"))
    private val path = directory.resolve("live-${club.key}.db")
    private val mutex = Mutex()
    private val saved = MutableStateFlow<List<LiveFinish>>(emptyList())
    val races = saved.asStateFlow()
    private var loaded = false
    private val failed = MutableStateFlow(false)
    val storageError = failed.asStateFlow()

    private fun <T> database(block: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            var migrated = false
            if (db.version == 0) db.write {
                db.execSQL("""CREATE TABLE finishes (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, heat TEXT NOT NULL, started INTEGER NOT NULL,
                    people TEXT NOT NULL, summary TEXT NOT NULL, body BLOB NOT NULL)""")
                db.execSQL("CREATE INDEX finish_heat ON finishes(heat)")
                db.execSQL("CREATE INDEX finish_date ON finishes(started)")
                if (legacy.baseFile.exists() || File(legacy.baseFile.path + ".bak").exists()) {
                    try {
                        val entries = JSONArray(legacy.readFully().decodeToString())
                        val history = decodeHistory(entries)
                        history.asReversed().forEach { db.store(it) }
                        migrated = entries.length() == history.size
                    } catch (_: JSONException) {
                        // Keep the unreadable file and let future finishes use the new archive.
                    }
                }
                db.version = 1
            }
            if (migrated) legacy.delete()
            block(db)
        }

    private fun SQLiteDatabase.write(block: () -> Unit) {
        beginTransaction()
        try {
            block()
            setTransactionSuccessful()
        } finally { endTransaction() }
    }

    private fun SQLiteDatabase.store(finish: LiveFinish) {
        val candidates = rawQuery("SELECT id, body FROM finishes WHERE heat = ?", arrayOf(finish.heat)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val prior = decode(cursor.getBlob(1))
                    if (duplicate(finish, listOf(prior)) != null) add(cursor.getLong(0) to prior)
                }
            }
        }
        val duplicate = duplicate(finish, candidates.map { it.second })
        val best = richest(finish, duplicate)
        if (best === duplicate) return
        val row = ContentValues().apply {
            put("heat", best.heat)
            put("started", best.start ?: best.seen)
            put("people", JSONArray(best.drivers.mapNotNull { it.person }.distinct()).toString())
            put("summary", best.copy(drivers = best.drivers.map { it.copy(laps = emptyList()) }).json().toString())
            put("body", best.json().toString().encodeToByteArray())
        }
        val id = candidates.firstOrNull { it.second === duplicate }?.first
        if (id == null) insertOrThrow("finishes", null, row)
        else update("finishes", row, "id = ?", arrayOf(id.toString()))
    }

    suspend fun load() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (loaded) return@withLock
            try {
                saved.value = database { db ->
                    db.rawQuery("SELECT body FROM finishes ORDER BY id DESC", null).use { cursor ->
                        var budget = CACHE_BYTES
                        buildList {
                            while (cursor.moveToNext()) {
                                val bytes = cursor.getBlob(0)
                                budget -= bytes.size
                                if (budget < 0 && isNotEmpty()) break
                                add(decode(bytes))
                            }
                        }
                    }
                }
                loaded = true
                failed.value = false
            } catch (_: Exception) { failed.value = true }
        }
    }

    suspend fun save(finish: LiveFinish) {
        load()
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    database { db -> db.write { db.store(finish) } }
                    failed.value = false
                } catch (_: Exception) { failed.value = true }
                saved.value = recent(finish, saved.value)
            }
        }
    }

    private suspend fun <T> read(query: (SQLiteDatabase) -> T): T? = withContext(Dispatchers.IO) {
        mutex.withLock {
            try { database(query) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                failed.value = true
                null
            }
        }
    }

    private fun people(person: String?) = if (person == null) "1" to emptyArray<String>()
        else "instr(people, ?) > 0" to arrayOf(JSONObject.quote(person))

    suspend fun count(person: String?): Int? = read { db ->
        val (condition, args) = people(person)
        db.rawQuery("SELECT count(*) FROM finishes WHERE $condition", args).use { it.moveToFirst(); it.getInt(0) }
    }

    // Include a single lookahead item to avoid an empty final page.
    suspend fun browse(person: String?, query: String, before: Long? = null): List<FinishItem>? {
        val job = currentCoroutineContext()
        return read { db ->
            val (condition, args) = people(person)
            val sql = "SELECT id, summary FROM finishes WHERE $condition AND id < ? ORDER BY id DESC"
            db.rawQuery(sql, args + (before ?: Long.MAX_VALUE).toString()).use { cursor ->
                buildList {
                    while (size <= PAGE && cursor.moveToNext()) {
                        job.ensureActive()
                        val heat = LiveFinish.decode(JSONObject(cursor.getString(1)))
                        if (!heat.matches(query)) continue
                        val best = heat.drivers.filter { person == null || it.person == person }
                            .mapNotNull { displayedLap(it.best) }.minOrNull()
                        val key = cursor.getLong(0)
                        val result = person?.let { id ->
                            heat.drivers.singleOrNull { it.person == id }?.let { driver ->
                                PilotResult(finish = key, title = heat.title, date = heat.date, timestamp = heat.start,
                                    best = driver.best, kart = driver.bestKart ?: driver.kart,
                                    position = driver.position.removePrefix("P").toIntOrNull()?.takeIf { it > 0 })
                            }
                        }
                        add(FinishItem(key, heat.title, heat.date, heat.drivers.size, best, result))
                    }
                }
            }
        }
    }

    suspend fun details(id: Long): LiveFinish? = read { db ->
        db.rawQuery("SELECT body FROM finishes WHERE id = ?", arrayOf(id.toString())).use {
            if (it.moveToFirst()) decode(it.getBlob(0)) else null
        }
    }

    suspend fun nearby(start: Long): List<LiveFinish> = read { db ->
        val bounds = arrayOf((start - 5400).toString(), (start + 5400).toString())
        db.rawQuery("SELECT body FROM finishes WHERE started BETWEEN ? AND ? ORDER BY id DESC", bounds).use {
            buildList { while (it.moveToNext()) add(decode(it.getBlob(0))) }
        }
    } ?: saved.value

    companion object {
        const val PAGE = 50
        private const val CACHE_BYTES = 1536 * 1024
        private fun decode(bytes: ByteArray) = LiveFinish.decode(JSONObject(bytes.decodeToString()))
        fun decodeHistory(entries: JSONArray) = (0 until entries.length()).mapNotNull { i ->
            runCatching { LiveFinish.decode(entries.getJSONObject(i)).also { it.date } }.getOrNull()
        }

        private fun duplicate(new: LiveFinish, older: List<LiveFinish>): LiveFinish? {
            val candidates = older.filter { it.heat == new.heat }
            return candidates.firstOrNull { new.start != null && it.start == new.start } ?: candidates.singleOrNull {
                (it.start == null || new.start == null) && kotlin.math.abs(it.end - new.end) < 90
            }
        }

        private fun richest(new: LiveFinish, duplicate: LiveFinish?) = listOfNotNull(new, duplicate).maxWith(
            compareBy<LiveFinish>({ heat -> heat.drivers.sumOf { it.laps.size } }, { it.drivers.size },
                { heat -> heat.drivers.count { it.person != null } }, { it.start != null }))

        fun recent(new: LiveFinish, older: List<LiveFinish>): List<LiveFinish> {
            val duplicate = duplicate(new, older)
            var remaining = CACHE_BYTES
            val latest = richest(new, duplicate)
            return (listOf(latest) + older.filterNot { it === duplicate }).takeWhile {
                remaining -= it.encodedSize
                remaining >= 0 || it === latest
            }
        }
    }
}
