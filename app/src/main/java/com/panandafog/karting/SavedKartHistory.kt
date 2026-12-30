package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal fun kartKey(raw: String): String? {
    val number = kartNumber(raw)
    val numeric = number.toLongOrNull()
    if (numeric != null) return numeric.takeIf { it > 0 }?.toString()
    return number.takeUnless { it.isBlank() || it == "-" || it == "–" || it == "—" }
}

internal data class SavedKartRace(
    val id: Long, val title: String, val date: String, val start: Long, val best: Int
)

// Only a witnessed lap establishes which kart set the time. A driver's last
// kart or overall best can belong to a different stint.
internal fun LiveFinish.kartResult(id: Long, number: String): SavedKartRace? {
    val best = drivers.asSequence().flatMap { it.laps.asSequence() }
        .filter { it.counted && it.milliseconds > 0 && it.live?.kart?.let(::kartKey) == number }
        .minOfOrNull { it.milliseconds } ?: return null
    return SavedKartRace(id, title, date, start ?: seen, best)
}

internal class SavedKartStats(races: List<SavedKartRace>) {
    val points = races.asReversed().map {
        val label = listOf(it.title, it.date).filter(String::isNotBlank).joinToString(" · ")
        TrendPoint(ProgressRun(it.id.toString(), it.start, lapTime(it.best), label), it.best)
    }
    val best = races.minOfOrNull { it.best }
    val average = if (races.size > 1) (races.sumOf { it.best.toDouble() } / races.size).roundToInt() else null
    val scale = PaceColors(races.map { it.best })
}

@Composable
internal fun SavedKartHistory(store: FinishStore, number: String) {
    val recent by store.races.collectAsState()
    val damaged by store.storageError.collectAsState()
    var retry by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Long?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    val history by produceState<Load<SavedKartRace>>(Load.Loading, store, number, recent, retry) {
        if (value == Load.Error) value = Load.Loading
        value = store.kartHistory(number)?.let { Load.Ready(it) } ?: Load.Error
    }
    val rows = (history as? Load.Ready)?.items.orEmpty()
    val stats = remember(rows) { SavedKartStats(rows) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(R.string.kart_saved_title), style = MaterialTheme.typography.titleMedium)
            if (damaged || history == Load.Error) {
                Caption(stringResource(R.string.live_storage_error))
                TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
            }
            if (unavailable) Caption(stringResource(R.string.protocol_open_failed))
            when {
                history == Load.Loading -> LoadingRows(4)
                rows.isEmpty() && !damaged && history is Load.Ready -> Caption(stringResource(R.string.kart_saved_empty))
                rows.isNotEmpty() -> {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Metric(R.string.archive, rows.size.toString())
                        stats.best?.let { Metric(R.string.best, lapTime(it)) }
                        stats.average?.let { Metric(R.string.average, lapTime(it)) }
                    }
                    ProgressPlot(stats.points, runningMean = rows.size > 1)
                    Caption(stringResource(R.string.kart_saved_note))
                }
            }
        }
        items(rows, key = { it.id }) { row ->
            Entry(row.title.ifBlank { stringResource(R.string.race) }, lapTime(row.best), {}, {
                Caption(row.date)
            }, tint = stats.scale[row.best]) {
                unavailable = false
                selected = row.id
            }
        }
    }
    selected?.let { id ->
        val race by produceState<LiveFinish?>(null, store, id) {
            value = store.details(id)
            if (value == null) {
                selected = null
                unavailable = true
            }
        }
        race?.let { FinishDetails(it) { selected = null } }
    }
}
