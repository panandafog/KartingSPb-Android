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
internal fun PrimoRankings(refresh: Int, account: PrimoAccount, signIn: () -> Unit, covered: Boolean,
                           history: Load<Race>, open: (Race) -> Unit, widget: WidgetRequest? = null) {
    val config = account.ranking
    var showPublic by rememberSaveable(config?.value("memberID")) { mutableStateOf(false) }
    val initialKarts = widget?.target == WidgetTarget.KARTS
    var karts by rememberSaveable { mutableStateOf(initialKarts) }
    var days by rememberSaveable { mutableIntStateOf(if (initialKarts) widget.instance.options.period.days else 14) }
    var retry by remember { mutableIntStateOf(0) }
    RankingControls(karts, { karts = it }) {
        if (karts) RankingPeriod(days) { days = it }
        else if (config != null) {
            RankingMenu(listOf(false, true), showPublic, {
                stringResource(if (it) R.string.primo_public else R.string.primo_times)
            }) { showPublic = it }
        }
    }
    if (!karts && config != null && !showPublic) {
        diagnostics()?.Source(Provider.APEX)
        RankingDivider()
        PrimoBestTimes(account, config, refresh, covered, widget?.takeIf { it.target == WidgetTarget.RANK }?.instance?.query?.period)
        return
    }
    if (karts) {
        diagnostics()?.Source(Provider.KART_CENTER)
        var selected by rememberSaveable(days) { mutableStateOf<Int?>(null) }
        var average by rememberSaveable { mutableStateOf(initialKarts) }
        val scores = cachedList(PublicSnapshots.primoKarts, days, refresh to retry) { Primo.karts(days) }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!average, { average = false }, { Text(stringResource(R.string.best)) })
            FilterChip(average, { average = true }, { Text(stringResource(R.string.average)) })
        }
        RankingDivider()
        key(days, average) {
            Results(scores, rememberLazyListState(), { retry++ }) { rows ->
                if (average) item { Caption(stringResource(R.string.average_hint)) }
                val sorted = rows.sortedWith(compareBy<PrimoKart> { if (average) it.average else it.best }.thenBy { it.number })
                itemsIndexed(sorted) { rank, row ->
                    Entry(stringResource(R.string.kart, row.number.toString()), lapTime(if (average) row.average else row.best),
                        { RankBadge(rank + 1) },
                        { Caption(stringResource(R.string.race_count, row.count)) }) { selected = row.number }
                }
            }
        }
        selected?.let { number ->
            PrimoKartWindow(number, { selected = null }, days, scores) { retry++ }
        }
    } else {
        if (config == null) {
            if (account.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else TextButton(signIn, Modifier.fillMaxWidth()) { Text(stringResource(R.string.primo_prompt)) }
        }
        val records = cachedList(PublicSnapshots.primoGroups, Unit, refresh to retry) { Primo.records() }
        (records as? Load.Ready)?.items?.let { groups ->
            diagnostics()?.Source(when {
                groups.all { it.archive } -> Provider.KART_CENTER
                groups.none { it.archive } -> Provider.APEX
                else -> Provider.APEX_AND_CENTER
            })
        }
        var search by rememberSaveable { mutableStateOf("") }
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true, label = { Text(stringResource(R.string.primo_search)) })
        Spacer(Modifier.height(6.dp))
        RankingDivider()
        val query = search.trim()
        val rows = (records as? Load.Ready)?.items.orEmpty()
        val groups = remember(query, rows) {
            rows.map { group -> group.copy(rows = group.rows.filter { it.name.contains(query, ignoreCase = true) }) }
                .filter { it.rows.isNotEmpty() }
        }
        val races = remember(query, history) { primoMatches((history as? Load.Ready)?.items.orEmpty(), query) }
        key(query) {
            LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = pagePadding(),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (records == Load.Loading || (query.isNotEmpty() && history == Load.Loading)) {
                    item { LoadingRows() }
                }
                if ((records as? Load.Ready)?.stale == true) item { CachedNotice { retry++ } }
                if (records == Load.Error) item { PrimoRetry { retry++ } }
                if (races.isNotEmpty()) {
                    item { Caption(stringResource(R.string.primo_recent)) }
                    items(races, key = { it.id }) { race ->
                        Entry(race.name, race.time, {}, {
                            Caption(listOfNotNull(race.date, race.configuration).joinToString(" · "))
                        }) { open(race) }
                    }
                }
                if (groups.isEmpty() && races.isEmpty() && records is Load.Ready && history != Load.Loading) {
                    item { Caption(stringResource(if (query.isEmpty()) R.string.empty else R.string.primo_missing)) }
                }
                if (groups.isNotEmpty()) item { Caption(stringResource(R.string.primo_records)) }
                groups.forEach { group ->
                    item {
                        Text(group.title ?: stringResource(R.string.primo_archive_records), style = MaterialTheme.typography.titleMedium)
                        val source = if (group.archive) R.string.public_archive else R.string.club_records
                        Caption(listOfNotNull(stringResource(source), group.subtitle).joinToString(" · "))
                    }
                    items(group.rows) { row ->
                        Entry(row.name, lapTime(row.time), {
                            RankBadge(row.rank)
                        }, {})
                    }
                }
            }
        }
    }
}

// These are links to races, never an identity match based on a display name.
internal fun primoMatches(races: List<Race>, query: String): List<Race> {
    if (query.isBlank()) return emptyList()
    return races.filter { race ->
        race.primo?.optJSONArray("rows")?.objects()?.any { it.value("name")?.contains(query, ignoreCase = true) == true } == true
    }
}

@Composable
internal fun PrimoKartResults(number: Int, records: Load<PrimoKart>, retry: () -> Unit, open: (Race) -> Unit) {
    val kart = (records as? Load.Ready)?.items?.firstOrNull { it.number == number }
    if (kart == null) {
        Column(Modifier.padding(16.dp)) {
            when (records) {
                Load.Loading -> LoadingRows(4)
                Load.Error -> TextButton(retry) { Text(stringResource(R.string.kart_unavailable)) }
                is Load.Ready -> {
                    if (records.stale) CachedNotice(retry)
                    Caption(stringResource(R.string.kart_empty))
                }
            }
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (records.stale) item { CachedNotice(retry) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Metric(R.string.best, lapTime(kart.best))
                Metric(R.string.average, lapTime(kart.average))
                Metric(R.string.archive, kart.count.toString())
            }
            Caption(stringResource(R.string.average_hint))
        }
        items(kart.runs, key = { it.race.id }) { run ->
            val race = run.race
            Entry(run.pilot ?: race.name, lapTime(run.time), {}, {
                Caption(listOfNotNull(race.date, race.time, race.configuration).joinToString(" · "))
            }) { open(race) }
        }
    }
}
