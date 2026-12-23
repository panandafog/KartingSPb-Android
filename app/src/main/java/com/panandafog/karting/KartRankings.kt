package com.panandafog.karting

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

private enum class Sort(val label: Int) {
    BEST(R.string.best), AVERAGE(R.string.average), ADJUSTED(R.string.adjusted)
}

@Composable
internal fun KartRankings(club: Club, days: Int, refresh: Int, records: Load<Record>, reload: () -> Unit) {
    var sort by rememberSaveable { mutableStateOf(Sort.BEST) }
    var retry by remember { mutableIntStateOf(0) }
    val detailed = sort != Sort.BEST
    val cache = PublicSnapshots.kartAnalysis
    val key = club to days
    var metrics by remember(key) {
        mutableStateOf<Load<KartMetrics>>(cache[key]?.let { Load.Ready(it) } ?: Load.Loading)
    }
    var lastRequest by remember(key) { mutableStateOf(refresh to retry) }
    LaunchedEffect(key, detailed, records, refresh, retry) {
        if (!detailed || records !is Load.Ready || records.items.isEmpty()) return@LaunchedEffect
        val attempt = refresh to retry
        val saved = cache[key]
        if (saved != null && lastRequest == attempt && saved.size == records.items.size &&
            saved.map { it.id }.toSet() == records.items.map { it.id }.toSet()) {
            metrics = Load.Ready(saved, records.stale)
            return@LaunchedEffect
        }
        if (metrics !is Load.Ready) metrics = Load.Loading
        val fresh = read { cache.refresh(key) { KartAnalysis.load(club, days, records.items) } }
        lastRequest = attempt
        metrics = if (fresh == Load.Error) metrics.afterFailure() else fresh
    }
    Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Sort.entries.forEach { option ->
            FilterChip(sort == option, { sort = option }, { Text(stringResource(option.label)) })
        }
    }
    key(sort, days) {
        val scroll = rememberLazyListState()
        if (!detailed || records !is Load.Ready || records.items.isEmpty()) {
            Results(records, scroll, reload) { list ->
                itemsIndexed(list) { index, record ->
                    Entry(stringResource(R.string.kart, record.name), record.time, { Rank(index) }, {})
                }
            }
        } else {
            Results(metrics, scroll, { if (records.stale) reload() else retry++ }) { list ->
                val adjusted = sort == Sort.ADJUSTED
                val ranked = if (adjusted) list.filter { it.percent != null && it.group != null }
                    .sortedWith(compareBy({ it.group }, { it.percent }, { it.id }))
                else list.filter { it.average != null }.sortedWith(compareBy({ it.average }, { it.id }))
                val groups = ranked.groupBy { if (adjusted) it.group else null }
                item {
                    Caption(stringResource(if (adjusted) R.string.adjusted_hint else R.string.average_hint))
                    if (list.size < records.items.size) {
                        TextButton(onClick = { retry++ }) {
                            Text(stringResource(R.string.partial_directory, stringResource(R.string.karts)))
                        }
                    }
                    if (ranked.isEmpty()) Text(stringResource(R.string.no_comparison), Modifier.padding(vertical = 14.dp))
                    else if (ranked.size < list.size) Caption(stringResource(R.string.unranked, list.size - ranked.size))
                }
                for ((group, fleet) in groups) {
                    if (group != null && groups.size > 1) item {
                        Text(stringResource(R.string.fleet, group), Modifier.padding(vertical = 6.dp))
                    }
                    itemsIndexed(fleet, key = { _, row -> row.id }) { index, row ->
                        val value = if (adjusted) row.percent?.let { String.format(LocalConfiguration.current.locales[0], if (it == 0.0) "%.1f%%" else "%+.1f%%", it) }
                            else row.average?.let(::lapTime)
                        Entry(stringResource(R.string.kart, row.id.toString()), value, { Rank(index) }, {
                            if (adjusted) Caption(stringResource(R.string.comparisons, row.comparisons ?: 0))
                            else Caption(stringResource(R.string.race_count, row.count))
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun Rank(index: Int) {
    Text((index + 1).toString(), Modifier.width(42.dp), color = MaterialTheme.colorScheme.primary)
}
