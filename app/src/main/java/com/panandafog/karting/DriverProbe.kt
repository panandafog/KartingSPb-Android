package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

/** A read-only second opinion for a single result in My races. No guesses are written to the pilot index. */
internal object DriverProbe {
    // Re-fetching a protocol can return a re-sorted or corrected result. Never fall back to the old array index.
    fun locate(selected: Driver, fresh: List<Driver>) = fresh.indices.singleOrNull { index ->
        val row = fresh[index]
        row.position == selected.position && row.name == selected.name && row.kart == selected.kart &&
            row.best == selected.best && row.personal == selected.personal
    }

    private suspend fun <T> optional(read: suspend () -> T): T? = try {
        currentCoroutineContext().ensureActive()
        read()
    } catch (e: CancellationException) { throw e }
    catch (e: RateLimited) { throw e }
    catch (e: Rejected) { throw e }
    catch (_: Exception) { null }

    suspend fun check(book: PilotBook, race: PersonalRace, selected: Driver): String? {
        val target = requireNotNull(book.target)
        book.checkSearchScope()
        val fresh = book.account.results(target, race)
        val index = locate(selected, fresh) ?: return null
        book.checkSearchScope()
        val roster = optional { book.account.searchRoster(target, race.id) }
        val start = race.start?.atZone(ProgressRun.moscow)?.toEpochSecond()
        val archive = PilotLinks.forHeat(book.club, race, fresh)
        val id = archive.drivers[index].publicId
        book.checkSearchScope()
        val ranked = start?.let {
            optional {
                val records = book.account.protocolRankings(target, it, PilotLinks.raceEnd(it, fresh), race.id)
                withContext(Dispatchers.Default) {
                    PilotLinks.enrich(book.club, fresh.map { row -> row.copy(person = null) }, it, records)
                }
            }
        }
        val saved = if (start != null && id != null && archive.roster.isNotEmpty()) optional {
            val finishes = book.historyStore.nearby(start)
            withContext(Dispatchers.Default) { finishPairs(book.club, finishes, start, archive.roster) }
        } else null
        book.checkSearchScope()
        return report(book.club, selected, fresh[index], roster, id, ranked?.getOrNull(index), saved,
            book.rows, book.participants, book.ownerPerson)
    }

    // Only counts, flags and a fixed conclusion can leave this function.
    fun report(club: Club, selected: Driver, raw: Driver, roster: List<ProtocolPilot>?, archiveId: Long?,
               ranked: Driver?, saved: List<PilotRow>?, directory: List<PilotRow>,
               history: Map<String, List<PilotAppearance>>, owner: String?): String {
        val position = raw.position.removePrefix("P").toIntOrNull()
        val best = displayedLap(raw.best)
        val matches = roster?.filter { row ->
            (row.name.equals(raw.name, true) || row.name.equals(raw.nickname, true)) &&
                ((position != null && row.position == position) || (best != null && row.best == best)) &&
                (row.position == null || position == null || row.position == position) &&
                (row.best == null || best == null || row.best == best)
        }
        val archive = archiveId ?: selected.publicId
        val live = saved?.filter { archive != null && it.id == archive }
        val linked = directory.filter { archive != null && it.id == archive }
        val known = selected.profilePerson(owner)
        val candidates = listOfNotNull(known, raw.profilePerson(owner), ranked?.person, matches?.singleOrNull()?.person) +
            live.orEmpty().mapNotNull { it.person } + linked.mapNotNull { it.person }
        val conflict = candidates.distinct().size > 1 ||
            (archiveId != null && selected.publicId != null && selected.publicId != archiveId)
        val conclusion = when {
            conflict -> "CONFLICT"
            known != null -> "PROFILE_LINKED"
            matches != null && matches.size > 1 -> "AMBIGUOUS_ROSTER"
            candidates.isNotEmpty() -> "UNCONFIRMED_CANDIDATE"
            archive != null -> "ARCHIVE_ONLY"
            else -> "NO_UNIQUE_MATCH"
        }
        val historyCount = history.values.count { appearances ->
            appearances.any { (archive != null && it.publicId == archive) || (known != null && it.person == known) }
        }
        return buildString {
            appendLine("Driver identification · " + club.key)
            appendLine("Protocol: provider ID=" + (raw.person != null) + ", own row=" + raw.personal)
            appendLine("Kart=" + (raw.kart != null) + ", best=" + (best != null) + ", timed laps=" +
                raw.laps.count { it.number > 0 && it.milliseconds > 0 })
            appendLine("Roster: matches=" + (matches?.size ?: "unavailable") +
                ", unique provider ID=" + (matches?.singleOrNull()?.person != null))
            appendLine("Public archive: linked=" + (archiveId != null) + ", displayed=" + (selected.publicId != null))
            appendLine("Race rankings: " + if (ranked == null) "unavailable" else "matched=" + (ranked.person != null))
            appendLine("Saved Live links: " + (live?.size ?: "unavailable"))
            appendLine("Directory links: " + linked.count { it.person != null } + ", indexed appearances=" + historyCount)
            append("Result: " + conclusion)
        }
    }
}

@Composable
internal fun DriverCheckPage(book: PilotBook, race: PersonalRace, driver: Driver, copy: @Composable (() -> String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.debug_driver_check)
    TextButton({ open = true }, Modifier.fillMaxWidth()) { Text(title) }
    if (!open) return
    DetailPage(title, { open = false }) {
        var attempt by remember { mutableIntStateOf(0) }
        var result by remember(attempt) { mutableStateOf<String?>(null) }
        var failure by remember(attempt) { mutableIntStateOf(0) }
        LaunchedEffect(attempt) {
            try {
                result = DriverProbe.check(book, race, driver)
                if (result == null) failure = R.string.debug_driver_ambiguous
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failure = R.string.debug_driver_error }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Caption(stringResource(R.string.debug_driver_info))
            val text = result
            when {
                text != null -> { Text(text); copy { text } }
                failure != 0 -> {
                    Text(stringResource(failure))
                    TextButton({ attempt++ }) { Text(stringResource(R.string.retry)) }
                }
                else -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}
