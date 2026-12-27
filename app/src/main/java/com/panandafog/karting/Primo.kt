package com.panandafog.karting

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

internal data class PrimoRecord(val rank: Int, val name: String, val time: Int)
internal data class PrimoGroup(val title: String?, val subtitle: String?, val archive: Boolean, val rows: List<PrimoRecord>)
internal data class PrimoKart(val number: Int, val best: Int, val average: Int, val count: Int, val runs: List<PrimoKartRun>)
internal class PrimoKartRun(data: JSONObject) {
    val kart = data.getInt("kart")
    val time = data.getInt("time")
    val pilot = data.value("pilot")
    val race = Race(data.getLong("heat"), data.getString("name"), data.getString("date"),
        data.getString("clock"), null, data.value("configuration"))
}

internal object Primo {
    private val club = Club.PRIMO

    fun call(operation: String, data: JSONObject = JSONObject()): String {
        val request = data.put("operation", operation).toString().encodeToByteArray()
        return NativeArchive.primo(request)?.decodeToString() ?: throw IOException("Invalid Primo response")
    }

    private suspend fun optional(url: String, accept: String = "text/html") = try {
        PublicReads.load(club, url, accept).decodeToString()
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        null
    }

    suspend fun results(url: String, heat: Long) = withContext(Dispatchers.IO) {
        val replayUrl = JSONObject(call("sources", JSONObject().put("heat", heat))).getString("replay")
        val replay = async { optional(replayUrl, "application/json") }
        val html = PublicReads.load(club, url).decodeToString()
        parseResults(heat, html, replay.await())
    }

    fun parseResults(heat: Long, html: String, replay: String?): List<Driver> =
        Archive.decodeDrivers(call("results", JSONObject().put("html", html).put("heat", heat).put("replay", replay)))

    suspend fun records() = withContext(Dispatchers.IO) {
        val urls = JSONObject(call("sources"))
        val widget = async { optional(urls.getString("widget")) }
        val archive = optional(urls.getString("archive"))
        parseRecords(archive, widget.await()).also {
            if (it.isEmpty()) throw IOException("Public records unavailable")
        }
    }

    fun parseRecords(html: String?, widget: String?) =
        JSONArray(call("records", JSONObject().put("html", html).put("widget", widget))).objects().map { group ->
            PrimoGroup(group.value("title"), group.value("subtitle"), group.getBoolean("archive"),
                group.getJSONArray("rows").objects().map {
                    PrimoRecord(it.getInt("rank"), it.getString("name"), it.getInt("lapTime"))
                })
        }

    suspend fun karts(days: Int) = withContext(Dispatchers.IO) {
        require(days in 1..30)
        val start = Instant.now().epochSecond - days * 86400L
        var state = kartPage(start)
        val seen = mutableSetOf<Long>()
        val runs = mutableListOf<PrimoKartRun>()
        while (true) {
            val url = state.value("url") ?: break
            val cursor = state.optLong("next", 0)
            if (!seen.add(cursor)) throw IOException("Repeated archive cursor")
            val html = PublicReads.load(club, url).decodeToString()
            ensureActive()
            state = kartPage(start, html, state)
            state.getJSONArray("runs").objects().mapTo(runs, ::PrimoKartRun)
        }
        val byKart = runs.groupBy { it.kart }
        state.getJSONArray("rows").objects().map {
            val number = it.getInt("number")
            val history = byKart[number].orEmpty().distinctBy { run -> run.race.id }.sortedByDescending { run -> run.race.id }
            PrimoKart(number, it.getInt("best"), it.getInt("average"), it.getInt("count"), history)
        }
    }

    fun kartPage(start: Long, html: String? = null, state: JSONObject? = null) =
        JSONObject(call("kartPage", JSONObject().put("start", start).put("html", html)
            .put("cursor", state?.opt("next")).put("samples", state?.optJSONArray("samples"))))

    fun polling(read: suspend (String) -> String = { PublicReads.load(club, it).decodeToString() }) = flow {
        TimingStream(club.key, direct = false).use { stream ->
            var poll = stream.poll(null)
            while (currentCoroutineContext().isActive) {
                val response = read(poll.getString("url"))
                poll = stream.poll(response)
                val payload = poll.optString("payload")
                if (payload.isEmpty()) {
                    // HTTP 200 without a delta keeps the transport alive. An
                    // explicit "init|n" is still handled as a real grid reset.
                    emit(Board("", emptyList(), null, state = BoxPhase.WAITING, heartbeat = true))
                } else {
                    stream.apply(payload)?.let { emit(it) }
                }
                delay(10_000)
            }
        }
    }.flowOn(Dispatchers.IO)
}
