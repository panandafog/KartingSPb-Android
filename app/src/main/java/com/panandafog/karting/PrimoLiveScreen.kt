package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun PrimoLiveScreen(target: PrimoLiveTarget, feed: ClubFeed, account: PrimoAccount,
                            close: () -> Unit, openAccount: () -> Unit) = key(target) {
    val monitor = LocalMonitor.current
    val board = feed.board
    val current = target.current(board)
    val connected = current != null && board?.disconnected == false
    var last by remember { mutableStateOf(target.selected) }
    if (current != null) SideEffect { last = current }
    val row = current ?: last
    var limit by remember { mutableIntStateOf(30) }
    var retry by remember { mutableIntStateOf(0) }
    var details by remember { mutableStateOf<PrimoLiveDetails?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf<String?>(null) }

    // Apex sends the crossing and updated lap count separately. Coalesce them
    // and ignore updates that only change the position or gap.
    LaunchedEffect(connected, row.laps, row.lapStart, row.last, limit, retry) {
        loading = connected
        if (!connected) return@LaunchedEffect
        failed = false
        if (details != null) delay(350)
        val response = optionalPrimo { target.load(limit) }
        loading = false
        if (target.current(feed.board) == null || feed.board?.disconnected != false) return@LaunchedEffect
        failed = response == null || !response.infoAvailable || !response.lapsAvailable
        if (response != null) details = response.retaining(details)
    }

    val data = details
    val member = data?.member
    DetailPage(row.name, close) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Caption(target.initial.title)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (member != null) PrimoAvatar(account.directory, member, row.name)
                    Text(listOfNotNull(row.position?.let { "P$it" }, row.kart?.let { stringResource(R.string.kart, it) },
                        if (row.hasLapCount) stringResource(R.string.laps, row.laps) else null).joinToString(" · "), style = MaterialTheme.typography.titleMedium)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.last?.let { Metric(R.string.last_lap, lapTime(it)) }
                    row.best?.let { Metric(R.string.best, lapTime(it)) }
                    row.average?.let { Metric(R.string.average, lapTime(it)) }
                }
                if (connected) {
                    val latest = requireNotNull(board)
                    if (latest.fresh(timingClock())) {
                        Button({
                            if (monitor.openDisplay(DisplayTarget(Club.PRIMO, latest, row))) close()
                        }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.driver_display)) }
                    } else Caption(stringResource(R.string.stale))
                }
                if (member != null) {
                    val owner = account.directory?.owner
                    OutlinedButton({
                        if (owner == null || owner == member) openAccount() else profile = member
                    }, Modifier.fillMaxWidth()) {
                        Text(stringResource(if (owner == null) R.string.login else R.string.pilot_profile))
                    }
                }
                when {
                    board?.disconnected == true -> Caption(stringResource(R.string.reconnect))
                    current == null -> Caption(stringResource(R.string.primo_live_changed))
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    failed -> {
                        Caption(stringResource(if (data == null) R.string.primo_error else R.string.primo_live_partial))
                        TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
            if (data != null) {
                val driver = data.driver
                if (driver.laps.size > 1) item {
                    LapChart(listOf(driver)) { _, modifier ->
                        PrimoAvatar(account.directory, member, row.name, modifier)
                    }
                }
                if (data.pits.isNotEmpty()) {
                    item { Text(stringResource(R.string.primo_live_pits), style = MaterialTheme.typography.titleMedium) }
                    items(data.pits, key = { "pit-" + it.id }) { pit ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(pit.lap?.let { stringResource(R.string.lap) + " " + it } ?: "#${pit.id}")
                            Text(lapTime(pit.duration))
                        }
                    }
                }
                if (driver.laps.isEmpty() && data.lapsAvailable) item { Caption(stringResource(R.string.primo_live_empty)) }
                if (driver.laps.isNotEmpty()) item {
                    Text(stringResource(R.string.primo_laps), style = MaterialTheme.typography.titleMedium)
                }
                items(driver.laps.asReversed(), key = { it.number }) { lap ->
                    val best = lap.time == (row.best?.let(::lapTime) ?: driver.best)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(lap.number.toString(), Modifier.widthIn(min = 40.dp))
                        Box(Modifier.weight(1f)) {
                            Caption(lap.sectors.mapIndexedNotNull { index, ms ->
                                ms?.let { "S" + (index + 1) + " · " + lapTime(it) }
                            }.joinToString("   "))
                        }
                        Text(lap.time, style = MaterialTheme.typography.titleMedium,
                            color = if (best) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    HorizontalDivider()
                }
                if (connected && driver.laps.size == limit && (row.laps == 0 || row.laps > limit)) item {
                    TextButton({ limit += 30 }, Modifier.fillMaxWidth(), enabled = !loading) {
                        Text(stringResource(R.string.primo_live_more))
                    }
                }
            }
        }
    }

    profile?.let { id ->
        PrimoPilotPage(account, id, row.name) { profile = null }
    }
}
