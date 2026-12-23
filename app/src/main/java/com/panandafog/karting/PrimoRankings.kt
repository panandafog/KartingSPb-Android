package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun PrimoRankings(refresh: Int, account: PrimoAccount, signIn: () -> Unit, covered: Boolean) {
    val config = account.ranking
    var showPublic by rememberSaveable(config?.value("memberID")) { mutableStateOf(false) }
    var karts by rememberSaveable { mutableStateOf(false) }
    var days by rememberSaveable { mutableIntStateOf(14) }
    var retry by remember { mutableIntStateOf(0) }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!karts, { karts = false }, { Text(stringResource(R.string.pilots)) })
        FilterChip(karts, { karts = true }, { Text(stringResource(R.string.karts)) })
        if (karts) {
            Spacer(Modifier.weight(1f))
            var show by remember { mutableStateOf(false) }
            Box {
                TextButton({ show = true }) { Text(period(days) + " ▾") }
                DropdownMenu(show, { show = false }) {
                    for (value in listOf(1, 7, 14)) {
                        DropdownMenuItem(text = { Text(period(value)) }, onClick = { days = value; show = false })
                    }
                }
            }
        }
    }
    if (!karts && config != null) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!showPublic, { showPublic = false }, { Text(stringResource(R.string.primo_times)) })
            FilterChip(showPublic, { showPublic = true }, { Text(stringResource(R.string.primo_public)) })
        }
        if (!showPublic) {
            PrimoBestTimes(account, config, refresh, covered)
            return
        }
    }
    if (karts) {
        var average by rememberSaveable { mutableStateOf(false) }
        val scores by produceState<Load<PrimoKart>>(Load.Loading, days, refresh, retry) {
            value = Load.Loading
            value = read { Primo.karts(days) }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!average, { average = false }, { Text(stringResource(R.string.best)) })
            FilterChip(average, { average = true }, { Text(stringResource(R.string.average)) })
        }
        key(days, average) {
            Results(scores, rememberLazyListState(), { retry++ }) { rows ->
                if (average) item { Caption("Kart-Center · " + stringResource(R.string.average_hint)) }
                val sorted = rows.sortedWith(compareBy<PrimoKart> { if (average) it.average else it.best }.thenBy { it.number })
                itemsIndexed(sorted) { rank, row ->
                    Entry(stringResource(R.string.kart, row.number.toString()), lapTime(if (average) row.average else row.best),
                        { Text((rank + 1).toString(), Modifier.width(40.dp), color = MaterialTheme.colorScheme.primary) },
                        { Caption(stringResource(R.string.race_count, row.count)) }, null)
                }
            }
        }
    } else {
        if (config == null) {
            if (account.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else TextButton(signIn, Modifier.fillMaxWidth()) { Text(stringResource(R.string.primo_prompt)) }
        }
        val records by produceState<Load<PrimoGroup>>(Load.Loading, refresh, retry) {
            value = Load.Loading
            value = read { Primo.records() }
        }
        Results(records, rememberLazyListState(), { retry++ }) { groups ->
            item { Caption(stringResource(R.string.primo_records)) }
            groups.forEach { group ->
                item {
                    Text(group.title ?: stringResource(R.string.primo_archive_records), style = MaterialTheme.typography.titleMedium)
                    Caption(listOfNotNull(if (group.archive) "Kart-Center" else "Apex Timing", group.subtitle).joinToString(" · "))
                }
                items(group.rows) { row ->
                    Entry(row.name, lapTime(row.time), {
                        Text(row.rank.toString(), Modifier.width(40.dp), color = MaterialTheme.colorScheme.primary)
                    }, {}, null)
                }
            }
        }
    }
}
