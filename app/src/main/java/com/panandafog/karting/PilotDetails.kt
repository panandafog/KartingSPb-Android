package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.*

internal class PilotExpansion(private val profile: PilotProfile?) {
    var extra by mutableStateOf(emptyList<PilotHeat>())
        private set
    val heats by derivedStateOf { profile?.heats.orEmpty() + extra }
    private var remaining by mutableStateOf(profile?.activityDays.orEmpty())
    private var job by mutableStateOf<Job?>(null)
    val busy get() = job != null
    val hasMore get() = remaining.isNotEmpty()
    var failed by mutableStateOf(false)
        private set

    fun cancel() = job?.cancel()

    suspend fun load(book: PilotBook, id: Long) {
        if (busy) return
        job = currentCoroutineContext().job
        failed = false
        try {
            for (day in remaining) {
                val found = book.club.morePilotHeats(id, day, heats.mapTo(mutableSetOf()) { it.id })
                if (found.isNotEmpty()) extra = extra + found
                remaining = remaining.drop(1)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { job = null }
    }
}

internal data class PilotRecordsState(
    val rows: Map<Int, BoxRank> = emptyMap(), val busy: Boolean = false, val failed: Boolean = false,
    val history: Map<DirectoryWindow, BoxRank> = emptyMap()
)

@Composable
internal fun pilotRecords(book: PilotBook, person: String?, retry: Int): PilotRecordsState {
    if (!book.signedIn || person == null || !LocalPreferBox.current) return PilotRecordsState()
    val state by produceState(PilotRecordsState(busy = true), book, person, retry) {
        value = PilotRecordsState(busy = true)
        for (days in listOf(1, 7, 14)) {
            try {
                val entries = book.leaderboard[days] ?: book.leaderboard.refresh(days) { book.ranking(days) }
                val record = entries.filter { it.person == person }.minByOrNull { it.ms } ?: continue
                value = value.copy(rows = value.rows + (days to record))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { value = value.copy(failed = true) }
        }
        book.loadDirectory(refresh = retry > 0)
        value = value.copy(busy = false, failed = value.failed || book.directoryRankings.partial,
            history = book.directoryRankings.best(person))
    }
    return state
}

@Composable
internal fun PilotFact(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun PilotRecords(row: PilotRow, records: PilotRecordsState, races: List<PilotResult>) {
    val entries = records.rows.values + records.history.values
    val best = listOfNotNull(row.best, entries.minOfOrNull { it.ms }).minOrNull()
    val latest = listOfNotNull(entries.mapNotNull { it.date }.maxOrNull(),
        races.firstOrNull { it.box != null }?.timestamp).maxOrNull()
    val aliases = entries.mapNotNull { it.name }.distinctBy { it.lowercase() }
        .filterNot { it.equals(row.name, true) || it.equals(row.alias, true) }
    if (best == null && latest == null && row.wins == null && records.rows.isEmpty()) {
        if (records.busy) LoadingRows(2)
        return
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.pilot_club_stats), style = MaterialTheme.typography.titleMedium)
            diagnostics()?.Source(Provider.ACTIVITY_BOX)
            if (aliases.isNotEmpty()) Caption(aliases.joinToString(" · "))
            best?.let { PilotFact(stringResource(R.string.pilot_published), lapTime(it)) }
            latest?.let { PilotFact(stringResource(R.string.pilot_last), it.rankDate()) }
            row.wins?.let { Caption(stringResource(R.string.wins_in_mine, it)) }
            if (entries.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.pilot_periods), style = MaterialTheme.typography.titleMedium)
                val labels = records.rows.map { (days, result) -> period(days) to result } +
                    records.history.mapNotNull { (window, result) ->
                        if (window == DirectoryWindow.FORTNIGHT && 14 in records.rows) null
                        else window.label?.let { stringResource(it) to result }
                    }
                for ((label, result) in labels) {
                    PilotFact(label, lapTime(result.ms))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Caption(listOfNotNull(result.rank.takeIf { it > 0 }?.let { "P$it" },
                            result.date?.rankDate()).joinToString(" · "))
                        result.kart?.let { KartLink(it) }
                    }
                }
            }
        }
    }
}

internal data class PilotFinishes(
    val items: List<PilotResult> = emptyList(), val more: Boolean = false, val loading: Boolean = false,
    val stale: Boolean = false, val next: () -> Unit = {}
)

@Composable
internal fun savedPilotRaces(book: PilotBook, person: String?, retry: Int): PilotFinishes {
    if (person == null || !book.club.usesBox) return PilotFinishes()
    val store = book.historyStore
    val latest by store.races.collectAsState()
    return key(store, latest, retry) {
        var before by remember { mutableStateOf<Long?>(null) }
        var state by remember { mutableStateOf(PilotFinishes(loading = true)) }
        LaunchedEffect(before) {
            state = state.copy(more = false, loading = true)
            val page = store.browse(person, "", before)
            val batch = page.orEmpty().take(FinishStore.PAGE)
            state = PilotFinishes(items = state.items + batch.mapNotNull { it.result },
                more = page.orEmpty().size > FinishStore.PAGE, stale = page == null,
                next = { before = batch.lastOrNull()?.id })
        }
        state
    }
}

internal sealed interface PilotRaceRoute {
    data class Personal(val club: BoxClub, val race: PersonalRace, val archive: PilotHeat?) : PilotRaceRoute
    data class Archive(val heat: PilotHeat) : PilotRaceRoute
    data class Saved(val id: Long) : PilotRaceRoute
}

// The merged row describes the selected pilot. Only the original personal race
// carries the signed-in driver's position and best time.
internal fun PilotResult.route(target: BoxClub?): PilotRaceRoute? = when {
    box != null && target != null -> PilotRaceRoute.Personal(target, box, archive)
    archive != null -> PilotRaceRoute.Archive(archive)
    finish != null -> PilotRaceRoute.Saved(finish)
    else -> null
}

@Composable
internal fun OpenPilotRace(book: PilotBook, race: PilotResult, close: () -> Unit) {
    when (val route = race.route(book.target)) {
        is PilotRaceRoute.Personal -> Dialog(close, properties = fullScreenDialogProperties) {
            var showArchive by remember(book, race.key) { mutableStateOf(false) }
            PersonalPanel(book.account, route.club, close, initialRace = route.race,
                openArchive = if (route.archive != null) ({ showArchive = true }) else null)
            if (showArchive && route.archive != null) PilotRace(book.club, route.archive) { showArchive = false }
        }
        is PilotRaceRoute.Archive -> PilotRace(book.club, route.heat, close)
        is PilotRaceRoute.Saved -> {
            val heat by produceState<LiveFinish?>(null, route.id) {
                value = book.historyStore.details(route.id)
                if (value == null) close()
            }
            heat?.let { FinishDetails(it, close) }
        }
        null -> LaunchedEffect(Unit) { close() }
    }
}

@Composable
internal fun PilotRace(club: Club, race: PilotHeat, close: () -> Unit) {
    val book = LocalPilots.current
    var retry by remember { mutableIntStateOf(0) }
    var driver by remember { mutableStateOf<Driver?>(null) }
    var pilot by remember { mutableStateOf<Long?>(null) }
    val open: (Long) -> Unit = { pilot = it }
    val protocol by produceState<Load<Driver>>(Load.Loading, race, retry) {
        value = Load.Loading
        val loaded = read { Archive.results(club, race.id, publicCatalog = true) }
        value = loaded
        if (loaded is Load.Ready && club.usesBox) book.observe(race.id, race.timestamp, loaded.items)
    }
    DetailPage(race.name.ifBlank { stringResource(R.string.race) }, close) {
        Results(protocol, rememberLazyListState(), { retry++ }) { items ->
            item { Caption(race.date) }
            driverRows(items, profile = open, book = book) { driver = it }
        }
        driver?.let { selected -> DetailPage(selected.name, { driver = null }) { LapTable(selected, open) } }
        pilot?.let { PilotWindow(it) { pilot = null } }
    }
}
