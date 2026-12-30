package com.panandafog.karting

import android.util.AtomicFile
import java.io.File
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** Rebuildable data only. Manual links and exclusions live in the club preferences. */
internal class PilotEvidence(private val directory: File, private val club: Club) {
    private val indexFile get() = AtomicFile(directory.resolve("pilot-results-${club.key}"))
    private val pairFile get() = AtomicFile(directory.resolve("pilot-pairs-${club.key}"))
    private var loaded = false
    var index: String? = null
        private set
    private var pairs = emptyList<PilotRow>()
    private var dirty = false

    private fun read(file: AtomicFile, limit: Int) = runCatching {
        if (file.baseFile.length() in 1..limit.toLong()) file.readFully().decodeToString() else null
    }.getOrNull()

    private fun write(file: AtomicFile, text: String) {
        runCatching {
            val stream = file.startWrite()
            try {
                stream.write(text.encodeToByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }
    }

    // Called on the IO dispatcher under the book lock.
    fun restore() {
        if (loaded) return
        loaded = true
        index = read(indexFile, 512 * 1024)
        pairs = runCatching {
            read(pairFile, 128 * 1024)?.let { JSONArray(it).objects().map(PilotRow::decode) }
        }.getOrNull().orEmpty()
    }

    fun prepare(input: JSONObject) {
        input.put("persistIndex", true).put("cachedIndex", index)
        val rows = input.getJSONArray("rows")
        pairs.forEach { rows.put(it.json()) }
    }

    fun remember(confirmed: List<PilotRow>) {
        if (confirmed.isEmpty()) return
        val updated = (confirmed + pairs).distinctBy { it.id to it.person }.take(750)
        if (updated != pairs) {
            pairs = updated
            dirty = true
        }
    }

    fun store(result: JSONObject) {
        result.value("index")?.let {
            index = it
            write(indexFile, it)
        }
        if (dirty) {
            var text = JSONArray(pairs.map { it.json() }).toString()
            while (text.encodeToByteArray().size > 128 * 1024) {
                pairs = pairs.take(pairs.size * 3 / 4)
                text = JSONArray(pairs.map { it.json() }).toString()
            }
            write(pairFile, text)
            dirty = false
        }
    }
}

internal fun Driver.verifiedPair(): PilotRow? {
    val archive = publicId ?: return null
    val member = person ?: return null
    return PilotRow(archive, member, name, nickname)
}

// Use observed crossing times when the supplied start is a schedule slot or missing.
// For unaligned starts KartingCore requires four consecutive matching laps.
internal fun finishPairs(club: Club, races: List<LiveFinish>, start: Long, roster: List<Driver>): List<PilotRow> {
    val nearby = races.filter { abs((it.start ?: it.seen) - start) <= 5400 }
    val aligned = nearby.filter { it.start != null && abs(it.start - start) < 60 }
    return nearby.flatMap { finish ->
        if (finish.drivers.none { it.person != null }) return@flatMap emptyList()
        val exact = aligned.singleOrNull() === finish
        if (!exact && finish.drivers.none { it.laps.size >= 4 }) return@flatMap emptyList()
        PilotLinks.link(club, finish.drivers, listOf(roster), if (exact) listOf(0) else emptyList())
            .mapNotNull { it.verifiedPair() }
    }
}

internal data class PilotChoices(val links: List<PilotRow> = emptyList(), val blocked: Set<String> = emptySet()) {
    fun connect(archive: PilotRow, member: PilotRow): PilotChoices? {
        val id = archive.id ?: return null
        val person = member.person ?: return null
        if (id <= 0 || archive.withArchiveName(null).name.isBlank()) return null
        if (archive.person != null || member.id != null || links.any { it.id == id || it.person == person }) return null
        val link = PilotRow(id, person, archive.name, member.name)
        return PilotChoices(links + link, blocked - person)
    }

    fun disconnect(person: String) = PilotChoices(links.filterNot { it.person == person }, blocked + person)

    fun json() = JSONObject().put("manual", JSONArray(links.map { it.json() })).put("blocked", JSONArray(blocked.toList()))

    companion object {
        fun read(raw: String?): PilotChoices = runCatching {
            val json = JSONObject(raw ?: "{}")
            val denied = json.getJSONArray("blocked")
            PilotChoices(json.getJSONArray("manual").objects().map(PilotRow::decode),
                List(denied.length()) { denied.getString(it) }.toSet())
        }.getOrDefault(PilotChoices())
    }
}
