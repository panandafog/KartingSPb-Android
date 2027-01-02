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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalKartSettings = staticCompositionLocalOf<RaceSettings> { error("Missing kart settings") }

private enum class Sort(val label: Int) {
    BEST(R.string.best), AVERAGE(R.string.average), ADJUSTED(R.string.adjusted)
}

@Composable
internal fun kartPercent(value: Double) =
    String.format(LocalConfiguration.current.locales[0], if (value == 0.0) "%.1f%%" else "%+.1f%%", value)

@Composable
internal fun KartRankings(club: Club, days: Int, refresh: Int, records: Load<Record>, useBox: Boolean,
                          published: Load<BoxRank>?, initialAdjusted: Boolean = false, reload: () -> Unit) {
    val book = LocalPilots.current
    val settings = LocalKartSettings.current
    val method = settings.kartMethod
    val minimumDrivers = if (settings.provenKartsOnly) 3 else 1
    var sort by rememberSaveable { mutableStateOf(if (initialAdjusted) Sort.ADJUSTED else Sort.BEST) }
    var selected by remember(book, days, useBox) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val cache = PublicSnapshots.kartSamples
    val key = club to days
    val request = LocalPageRefresh.current
    val archive = (records as? Load.Ready)?.items.orEmpty()
    val box = (published as? Load.Ready)?.items.orEmpty()
    val finishes = if (useBox) book.historyStore.races.collectAsState().value else emptyList()
    val ids = remember(archive) { archive.filter { it.kart }.map { it.id }.toSet() }
    var pages by remember(key, ids) {
        mutableStateOf(cache[key]?.filter { it.id in ids }.orEmpty())
    }
    var busy by remember(key, ids) { mutableStateOf(false) }
    var incomplete by remember(key, ids) { mutableStateOf(false) }
    var previousAttempt by remember(key) { mutableStateOf(refresh to retry) }
    // Show single-request best times immediately. Only load the full fleet when details are requested.
    var details by remember(key) { mutableStateOf(false) }
    val trends = settings.kartTrends && sort == Sort.ADJUSTED && days > 1
    val insights = settings.kartInsights
    val needsPages = details || sort != Sort.BEST || selected != null
    LaunchedEffect(key, needsPages, ids, refresh, retry) {
        if (!needsPages || ids.isEmpty()) return@LaunchedEffect
        details = true
        val attempt = refresh to retry
        if (previousAttempt == attempt && pages.size == ids.size && !incomplete && cache[key] != null) return@LaunchedEffect
        busy = true
        try {
            val result = read { request.duringRefresh { KartAnalysis.pages(club, days, archive) } }
            if (result is Load.Ready) {
                pages = KartAnalysis.refreshedPages(ids, pages, result.items)
                // Cache only successful requests so failed pages can be retried on the next visit.
                cache[key] = result.items
            }
            previousAttempt = attempt
            incomplete = result !is Load.Ready || result.items.size != ids.size
        } finally { busy = false }
    }
    val analysis by key(book, days, useBox, method, trends, insights) {
        produceState<Load<KartMetrics>>(Load.Loading, pages, finishes, retry) {
            value = read {
                withContext(Dispatchers.Default) {
                    KartAnalysis.scores(club, days, pages.map { it.raw }, finishes, method = method,
                        trends = trends, insights = insights)
                }
            }
        }
    }
    val entries = remember(archive, box, analysis, pages) {
        KartAnalysis.combine(archive, box, (analysis as? Load.Ready)?.items.orEmpty(), pages.map { it.id }.toSet())
    }
    val pending = records is Load.Loading || published is Load.Loading || analysis is Load.Loading
    val stale = (records as? Load.Ready)?.stale == true || (published as? Load.Ready)?.stale == true
    val loading = (busy && sort != Sort.BEST) || (entries.isEmpty() && pending)
    val state = when {
        loading -> Load.Loading
        entries.isEmpty() && (records is Load.Error || analysis is Load.Error) -> Load.Error
        else -> Load.Ready(entries, stale)
    }
    Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Sort.entries.forEach { option ->
            FilterChip(sort == option, { sort = option }, { Text(stringResource(option.label)) })
        }
    }
    if (sort == Sort.ADJUSTED) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RankingMenu(KartMethod.entries, method, { stringResource(it.label) }, settings::chooseKartMethod)
            FilterChip(settings.provenKartsOnly, { settings.filterKarts(!settings.provenKartsOnly) },
                { Text(stringResource(R.string.kart_minimum_drivers)) })
        }
    }
    RankingDivider()
    if (useBox && published !is Load.Loading && box.isEmpty()) RankingFallback(published, reload)
    val retryDetails = { retry++; Unit }
    key(sort, days, method, minimumDrivers) {
        val scroll = rememberLazyListState()
        Results(state, scroll, reload) { list ->
            val adjusted = sort == Sort.ADJUSTED
            val ranked = when (sort) {
                Sort.BEST -> list
                Sort.AVERAGE -> list.filter { it.average != null }.sortedBy { it.average }
                Sort.ADJUSTED -> KartAnalysis.rankedByPace(list, minimumDrivers)
            }
            val groups = ranked.groupBy { if (adjusted) it.metrics?.group else null }
            item {
                diagnostics()?.Source(when {
                    box.isEmpty() && finishes.isEmpty() -> Provider.ARCHIVE
                    archive.isEmpty() -> Provider.ACTIVITY_BOX
                    else -> Provider.ARCHIVE_AND_BOX
                })
                if (pending) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (records == Load.Error) TextButton(reload) {
                    Text(stringResource(R.string.partial_directory, stringResource(R.string.public_archive)))
                }
                if (incomplete || analysis == Load.Error) TextButton(retryDetails) {
                    Text(stringResource(R.string.kart_unavailable))
                }
                if (sort != Sort.BEST) {
                    Caption(stringResource(if (adjusted) R.string.adjusted_hint else R.string.kart_explanation))
                    if (adjusted) Caption(stringResource(method.hint))
                    if (ranked.isEmpty() && !pending) Text(stringResource(when {
                        adjusted && minimumDrivers > 1 -> R.string.kart_no_supported
                        adjusted -> R.string.no_comparison
                        else -> R.string.kart_empty
                    }),
                        Modifier.padding(vertical = 14.dp))
                    else if (ranked.size < list.size) Caption(stringResource(R.string.unranked, list.size - ranked.size))
                }
            }
            for ((group, fleet) in groups) {
                if (group != null && groups.size > 1) item {
                    Text(stringResource(R.string.fleet, group), Modifier.padding(vertical = 6.dp))
                }
                itemsIndexed(fleet, key = { _, row -> row.number }) { index, row ->
                    val value = when (sort) {
                        Sort.BEST -> lapTime(row.best)
                        Sort.AVERAGE -> row.average?.let(::lapTime)
                        Sort.ADJUSTED -> row.metrics?.percent?.let { kartPercent(it) }
                    }
                    Entry(stringResource(R.string.kart, row.number), value, { RankBadge(index + 1) }, {
                        if (adjusted) Caption(stringResource(R.string.kart_support, row.metrics?.drivers ?: 0, row.metrics?.comparisons ?: 0))
                        else if (row.average != null) Caption(stringResource(R.string.race_count, row.metrics?.count ?: 0))
                        else if (row.archiveBest == null && row.published.isNotEmpty()) Caption(stringResource(R.string.box_ranking))
                        if (trends) row.metrics?.trend?.change?.let {
                            Caption(stringResource(R.string.kart_trend_row, kartPercent(it.percent)))
                        }
                    }) { selected = row.number }
                }
            }
        }
    }
    selected?.let { number ->
        val entry = entries.firstOrNull { it.number == number }
        KartWindow(number, days, { selected = null }, adjusted = sort == Sort.ADJUSTED) {
            when {
                entry != null -> KartResults(entry, pending || busy, {
                    if (stale || records == Load.Error || published == Load.Error) reload()
                    retryDetails()
                }, trends, (analysis as? Load.Ready)?.items.orEmpty(), days,
                    incomplete || stale || analysis == Load.Error || records == Load.Error || published == Load.Error)
                pending -> LoadingRows(4)
                else -> TextButton(reload) { Text(stringResource(R.string.kart_unavailable)) }
            }
        }
    }
}
