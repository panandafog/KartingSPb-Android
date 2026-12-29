package com.panandafog.karting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.panandafog.karting.DisplayField.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.format.DateTimeFormatter

// Only advance the displayed result with packets belonging to this driver and heat.
internal data class LiveDriverResult(
    val target: DisplayTarget,
    val person: String?,
    private val confirmedLaps: Int = if (target.driver.hasLapCount) target.driver.laps else 0,
    private val confirmedStart: Long? = target.initial.actualStart
) {
    fun update(board: Board?, portraits: Map<LivePortrait, String>): LiveDriverResult? {
        if (board == null || board.disconnected || board.received < target.initial.received) return null
        val row = target.resolve(board, allowNameFill = true) ?: return null
        if (board.phase != null && confirmedStart != null && board.actualStart != null && confirmedStart != board.actualStart) return null
        if (row.hasLapCount && row.laps < confirmedLaps) return null
        if (person != null && row.person != null && row.person != person) return null
        val previous = target.driver
        val filledName = previous.unnamed && previous.kart != null && previous.kart == row.kart
        if (previous.name != row.name && !filledName && (previous.person == null || previous.person != row.person)) return null
        val identified = row.person ?: person ?: portraits[LivePortrait(row)]
        // Partial packets must not erase the identity or the lap count used to reject a reused row.
        val timed = when {
            board.state != BoxPhase.FINISHED -> row
            board === target.initial -> previous
            else -> row.finishTimes(previous)
        }
        val driver = if (timed.publicId == null && previous.publicId != null) timed.copy(publicId = previous.publicId) else timed
        return LiveDriverResult(target.copy(initial = board, driver = driver), identified,
            if (row.hasLapCount) row.laps else confirmedLaps, confirmedStart ?: board.actualStart)
    }
}

internal data class LiveDriverState(val result: LiveDriverResult, val present: Boolean)

@Composable
internal fun rememberLiveDriver(selection: LiveDriverResult, board: Board?,
                               portraits: Map<LivePortrait, String> = emptyMap()): LiveDriverState {
    var last by remember(selection) { mutableStateOf(selection) }
    val current = remember(last, board, portraits) { last.update(board, portraits) }
    if (current != null) SideEffect { last = current }
    return LiveDriverState(current ?: last, current != null)
}

private val packetTime = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ProgressRun.moscow)

@Composable
internal fun LiveDriverResults(selection: LiveDriverResult, feed: ClubFeed, portraits: Map<LivePortrait, String>,
                               now: Long, close: () -> Unit) = key(selection) {
    val monitor = LocalMonitor.current
    val (result, present) = rememberLiveDriver(selection, feed.board, portraits)
    val disconnected = feed.board?.disconnected != false
    LiveDriverPage(result.target, now, disconnected, present, close, openDisplay = {
        if (monitor.openDisplay(result.target)) close()
    }) { LivePilotHeader(result) }
}

@Composable
internal fun LiveDriverPage(target: DisplayTarget, now: Long, disconnected: Boolean, present: Boolean,
                            close: () -> Unit, openDisplay: () -> Unit, header: @Composable () -> Unit) {
    val board = target.initial
    val row = target.driver
    val readings = DisplayReadings(board, row, now)
    val status = when {
        disconnected -> R.string.reconnect
        !present -> R.string.driver_missing
        readings.finished -> R.string.finished
        else -> readings.status
    }
    val canDisplay = present && !disconnected && readings.current
    val progress = if (canDisplay) readings.read(PROGRESS) else null
    DetailPage(stringResource(R.string.live_result), close) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            header()
            ResultSection {
                Text(board.title.ifBlank { stringResource(R.string.race) }, style = MaterialTheme.typography.titleMedium)
                Caption(clubName(target.club))
                board.actualStart?.let { Caption(stringResource(R.string.live_start, it.rankDate())) }
                Caption(stringResource(R.string.live_updated, packetTime.format(Instant.ofEpochMilli(board.received))))
                diagnostics()?.Source(if (board.phase != null) Provider.ACTIVITY_BOX else target.club.raceSource)
                status?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.primary) }
                progress?.let { ResultFact(it) }
            }
            ResultSection {
                val summary = listOf(POSITION, KART, LAPS).mapNotNull(readings::read)
                if (summary.isNotEmpty()) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        summary.forEach { Metric(it.label, it.value) }
                    }
                }
                row.kartModel?.let { Caption(it) }
                if (canDisplay && !readings.finished) LapProgress(row)
                val times = listOf(LAST, BEST, AVERAGE, PREVIOUS).mapNotNull(readings::read)
                if (times.isNotEmpty() && summary.isNotEmpty()) HorizontalDivider()
                times.forEach { ResultFact(it) }
                row.lapBeforePrevious?.let { PilotFact(stringResource(R.string.live_prior_lap), lapTime(it)) }
                val gaps = listOf(LEADER, AHEAD, RACE_BEST).mapNotNull(readings::read)
                if (gaps.isNotEmpty() && times.isNotEmpty()) HorizontalDivider()
                gaps.forEach { ResultFact(it) }
                row.currentLapTime?.let { PilotFact(stringResource(R.string.live_on_lap), lapTime(it)) }
                row.sessionTime?.let { PilotFact(stringResource(R.string.report_session_time), lapTime(it)) }
                readings.read(PITS)?.let { ResultFact(it) }
                row.pitTime?.let { PilotFact(stringResource(R.string.report_pit_time), lapTime(it)) }
                row.stint?.let { stint ->
                    HorizontalDivider()
                    Text(stringResource(R.string.report_stint, stint.number), style = MaterialTheme.typography.titleMedium)
                    stint.laps?.let { PilotFact(stringResource(R.string.primo_laps), it.toString()) }
                    stint.best?.let { PilotFact(stringResource(R.string.best), lapTime(it)) }
                    stint.average?.let { PilotFact(stringResource(R.string.average), lapTime(it)) }
                }
            }
            if (canDisplay) {
                Button(openDisplay, Modifier.fillMaxWidth()) {
                    Icon(painterResource(R.drawable.speedometer), null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.driver_display))
                }
            }
        }
    }
}

@Composable
private fun ResultSection(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ResultFact(reading: Reading) {
    val value = reading.gapLaps?.let { pluralStringResource(R.plurals.gap_laps, it, it) } ?: reading.value
    PilotFact(stringResource(reading.label), value)
}

@Composable
private fun LivePilotHeader(result: LiveDriverResult) {
    val book = LocalPilots.current
    val target = result.target
    val row = target.driver
    var profile by remember { mutableStateOf<PilotRow?>(null) }
    var searching by remember { mutableStateOf(false) }
    val linked = remember(book.rows, row.publicId, result.person) {
        when {
            row.publicId != null -> book.rows.firstOrNull { it.id == row.publicId }
            result.person != null -> book.rows.singleOrNull { it.person == result.person }
            else -> null
        }
    }
    var inferredId by remember(result.person) { mutableStateOf<Long?>(null) }
    val id = row.publicId ?: linked?.id ?: inferredId
    val lookup = id == null && target.initial.phase != null && target.initial.raceID != null &&
        row.best != null && row.kart != null && target.club.requests.publicFallback
    var loading by remember { mutableStateOf(false) }
    // Crossing packets must not restart the one-shot archive lookup.
    LaunchedEffect(book, lookup, result.person) {
        if (!lookup) return@LaunchedEffect
        loading = true
        try {
            val snapshot = withTimeoutOrNull(4500) { PublicTiming.boards(target.club).first() }
            val match = PilotLinks.liveId(target.club, row, target.initial, snapshot)
            if (match != null && row.person != null) book.rememberLive(match, row)
            else inferredId = match
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The live result and manual search remain available offline.
        } finally { loading = false }
    }
    val pilot = linked ?: PilotRow(id, result.person, row.name)
    val known = pilot.id != null || pilot.person != null
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Row(Modifier.clickable { if (known) profile = pilot else searching = true }.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PublicAvatar(id, row.name, result.person, Modifier.size(56.dp))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.titleLarge)
                Caption(stringResource(if (known) R.string.pilot_profile else R.string.live_search_driver))
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            if (known) PilotFavoriteButton(pilot)
            Chevron(direction = ChevronDirection.FORWARD)
        }
    }
    if (searching) DetailPage(stringResource(R.string.directory), { searching = false }) {
        PilotDirectoryList({ profile = PilotRow(it, null, "") }, PilotList.DIRECTORY, row.name.takeUnless { it == "–" }.orEmpty())
    }
    profile?.let { PilotWindow(it) { profile = null } }
}
