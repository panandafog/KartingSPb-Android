package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalPreferBox = compositionLocalOf { true }
private val LocalKartCard = compositionLocalOf<String?> { null }

@Composable
internal fun KartLink(raw: String) {
    val number = raw.trim().let { it.toLongOrNull()?.toString() ?: it }
    val book = LocalPilots.current
    val title = stringResource(R.string.kart, raw)
    if (book.club == Club.PRIMO || number in listOf("", "0", "–", "-", "—") || LocalKartCard.current == number) {
        Text(title)
        return
    }
    var open by remember(book, number) { mutableStateOf(false) }
    TextButton({ open = true }, contentPadding = PaddingValues(0.dp)) {
        Text(title)
        Chevron(Modifier.padding(start = 4.dp), ChevronDirection.FORWARD)
    }
    if (open) DirectKartCard(number) { open = false }
}

// Opening a kart from a protocol fetches just that kart. Use fleet comparisons if already cached.
@Composable
private fun DirectKartCard(number: String, close: () -> Unit) {
    val book = LocalPilots.current
    val club = book.club
    val days = 14
    val method = LocalKartSettings.current.kartMethod
    val insights = LocalKartSettings.current.kartInsights
    val useBox = LocalPreferBox.current && club.usesBox
    val finishes = if (useBox) book.historyStore.races.collectAsState().value else emptyList()
    var retry by remember { mutableIntStateOf(0) }
    val ranking = if (useBox && book.signedIn) cachedList(book.leaderboard, days, retry) {
        book.ranking(days)
    } else null
    val published = (ranking as? Load.Ready)?.items.orEmpty()
    val id = number.toLongOrNull()?.takeIf { it > 0 }
    val cached = remember(book, retry) { PublicSnapshots.kartSamples[club to days].orEmpty() }
    val record = remember(book, number, retry) {
        PublicSnapshots.rankings[RankingKey(club, true, days)]?.firstOrNull { it.id == id }
            ?: id?.let { Record(number, "", true, it) }
    }
    var pages by remember(book, retry) { mutableStateOf<Load<KartPage>>(Load.Loading) }
    LaunchedEffect(book, retry) {
        pages = if (record == null || cached.any { it.id == id }) Load.Ready(cached)
        else read { cached + KartAnalysis.pages(club, days, listOf(record)) }
    }
    val samples = (pages as? Load.Ready)?.items.orEmpty()
    val metrics by produceState<Load<KartMetrics>>(Load.Loading, samples, finishes, retry, method, insights) {
        value = read { withContext(Dispatchers.Default) {
            KartAnalysis.scores(club, days, samples.map { it.raw }, finishes, method = method, insights = insights)
        } }
    }
    val entry = remember(record, published, metrics, samples) {
        KartAnalysis.combine(listOfNotNull(record), published, (metrics as? Load.Ready)?.items.orEmpty(),
            samples.map { it.id }.toSet()).firstOrNull { it.number == number }
    }
    val pending = ranking == Load.Loading || pages == Load.Loading || metrics == Load.Loading
    if (entry != null) KartCard(entry, days, pending, { retry++ }, false, (metrics as? Load.Ready)?.items.orEmpty(), close)
    else DetailPage(stringResource(R.string.kart, number), close) {
        Column(Modifier.padding(16.dp)) {
            if (pending) LoadingRows(4)
            else {
                Caption(stringResource(if (pages == Load.Error || metrics == Load.Error || ranking == Load.Error)
                    R.string.failed else R.string.kart_empty))
                TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
            }
        }
    }
}

@Composable
internal fun KartCard(entry: KartEntry, days: Int, pending: Boolean, retry: () -> Unit,
                      trends: Boolean, fleet: List<KartMetrics>, close: () -> Unit) {
    val book = LocalPilots.current
    val metrics = entry.metrics
    val insights = LocalKartSettings.current.kartInsights
    val heats = metrics?.heats.orEmpty()
    val points = remember(heats) {
        heats.mapNotNull { heat ->
            val date = heat.date ?: return@mapNotNull null
            val label = listOf(heat.title, date.rankDate()).filter { it.isNotBlank() }.joinToString(" · ")
            TrendPoint(ProgressRun(heat.archive?.toString() ?: "live-$date", date, lapTime(heat.ms), label), heat.ms)
        }.sortedBy { it.run.date }
    }
    val tint = remember(heats) { PaceColors(heats.map { it.ms }) }
    var selected by remember { mutableStateOf<KartHeat?>(null) }
    var member by remember { mutableStateOf<PilotRow?>(null) }
    val title = stringResource(R.string.kart, entry.number) + " · " + stringResource(book.club.title)
    CompositionLocalProvider(LocalKartCard provides entry.number) {
        DetailPage(title, close) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(period(days), style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Metric(R.string.best, lapTime(entry.best))
                        entry.average?.let { average ->
                            Metric(R.string.average, lapTime(average))
                            Metric(R.string.archive, heats.size.toString())
                        }
                    }
                    val sources = listOfNotNull(
                        if (entry.archiveBest != null || heats.any { it.archive != null }) stringResource(R.string.public_archive) else null,
                        if (entry.published.isNotEmpty()) stringResource(R.string.box_ranking) else null,
                        if (heats.any { it.finish != null }) stringResource(R.string.kart_live) else null)
                    Caption(sources.joinToString(" · "))
                    if (pending) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    else if (entry.missing) TextButton(retry) { Text(stringResource(R.string.kart_unavailable)) }
                }
                if (metrics?.percent != null) item {
                    HorizontalDivider()
                    Text(stringResource(metrics.method.label), style = MaterialTheme.typography.titleMedium)
                    Caption(stringResource(metrics.method.hint))
                    Text(stringResource(R.string.kart_adjustment) + "  " + kartPercent(metrics.percent))
                    if (insights && !pending && metrics.group != null) {
                        val values = fleet.filter { it.group == metrics.group }.mapNotNull { it.percent }
                        KartGroupPlot(metrics.percent, values)
                    }
                    Caption(listOfNotNull(metrics.group?.let { stringResource(R.string.fleet, it) },
                        stringResource(R.string.kart_support, metrics.drivers ?: 0, metrics.comparisons ?: 0)).joinToString(" · "))
                    Caption(stringResource(R.string.adjusted_hint))
                }
                if (insights && !pending && metrics != null && metrics.insights.isNotEmpty()) item(key = "insights") {
                    KartInsights(entry.number, metrics.insights)
                }
                if (trends && !pending) item(key = "trends") { KartTrendBlock(entry.number, metrics?.trend) }
                if (metrics != null && metrics.matches.isNotEmpty()) item(key = "direct") {
                    DirectComparison(entry.number, metrics.matches, insights)
                }
                if (points.size >= 2) item {
                    Text(stringResource(R.string.kart_trend), style = MaterialTheme.typography.titleMedium)
                    ProgressPlot(points, runningMean = true)
                }
                if (entry.published.isNotEmpty()) {
                    item { Text(stringResource(R.string.kart_published), style = MaterialTheme.typography.titleMedium) }
                    items(entry.published) { result ->
                        val name = result.name ?: stringResource(R.string.rank_unknown)
                        val person = result.person
                        Entry(name, lapTime(result.ms), { PublicAvatar(null, name, person) }, {
                            result.date?.let { Caption(it.rankDate()) }
                        }, open = person?.let { id ->
                            { member = PilotRow(null, id, name, best = result.ms) }
                        })
                    }
                }
                item {
                    Text(stringResource(R.string.archive), style = MaterialTheme.typography.titleMedium)
                    Caption(stringResource(R.string.kart_explanation))
                    if (heats.isEmpty() && !pending && !entry.missing) Caption(stringResource(R.string.kart_empty))
                }
                items(heats) { heat ->
                    Entry(heat.title.ifBlank { stringResource(R.string.race) }, lapTime(heat.ms), {}, {
                        val origin = if (heat.finish != null) R.string.kart_live else R.string.public_archive
                        Caption(listOfNotNull(heat.date?.rankDate() ?: heat.label, heat.driver,
                            stringResource(origin)).joinToString(" · "))
                    }, tint = tint[heat.ms]) { selected = heat }
                }
            }
            selected?.let { heat ->
                if (heat.finish != null) FinishDetails(heat.finish) { selected = null }
                else ArchiveKartRace(heat) { selected = null }
            }
            member?.let { PilotWindow(it) { member = null } }
        }
    }
}

@Composable
private fun ArchiveKartRace(heat: KartHeat, close: () -> Unit) {
    val book = LocalPilots.current
    val id = heat.archive ?: return
    var retry by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<Load<Driver>>(Load.Loading) }
    var driver by remember { mutableStateOf<Driver?>(null) }
    var pilot by remember { mutableStateOf<Long?>(null) }
    val open: (Long) -> Unit = { pilot = it }
    LaunchedEffect(book, id, retry) {
        results = Load.Loading
        val race = read { Archive.results(book.club, id, publicCatalog = true) }
        results = race
        if (race is Load.Ready) book.observe(id, heat.date, race.items)
    }
    DetailPage(heat.title.ifBlank { stringResource(R.string.race) }, close) {
        Results(results, rememberLazyListState(), { retry++ }) { roster ->
            driverRows(roster, profile = open, book = book) { driver = it }
        }
        driver?.let { row -> DetailPage(row.name, { driver = null }) { LapTable(row, open) } }
        pilot?.let { PilotWindow(it) { pilot = null } }
    }
}

@Composable
private fun DirectComparison(number: String, matches: List<KartMatch>, showVotes: Boolean) {
    var selected by rememberSaveable(number) { mutableStateOf<String?>(null) }
    val match = matches.firstOrNull { it.opponent == selected } ?: matches.first()
    val locale = LocalConfiguration.current.locales[0]
    @Composable fun gap(ms: Int) = stringResource(R.string.direct_time,
        String.format(locale, if (ms == 0) "%.3f" else "%+.3f", ms / 1000.0))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(stringResource(R.string.direct_title), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.direct_select), modifier = Modifier.weight(1f))
            RankingMenu(matches, match, { stringResource(R.string.kart, it.opponent) }, { selected = it.opponent })
        }
        ComparisonRow(stringResource(R.string.direct_gap, number), gap(match.gapMS))
        if (showVotes) {
            KartVoteBar(number, match)
        } else {
            ComparisonRow(stringResource(R.string.direct_faster, number), stringResource(R.string.direct_votes, match.wins, match.drivers))
            ComparisonRow(stringResource(R.string.direct_faster, match.opponent), stringResource(R.string.direct_votes, match.losses, match.drivers))
            if (match.ties > 0) ComparisonRow(stringResource(R.string.direct_ties), stringResource(R.string.direct_votes, match.ties, match.drivers))
        }
        match.earlier?.let { ComparisonRow(stringResource(R.string.direct_order, number, it.drivers), gap(it.gapMS)) }
        match.later?.let { ComparisonRow(stringResource(R.string.direct_order, match.opponent, it.drivers), gap(it.gapMS)) }
        if (match.drivers < 3) Text(stringResource(R.string.direct_sparse), style = MaterialTheme.typography.labelLarge)
        if (match.reversal) Text(stringResource(R.string.direct_changed), style = MaterialTheme.typography.labelLarge)
        Caption(stringResource(R.string.direct_note))
    }
}

@Composable
internal fun ComparisonRow(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun KartTrendBlock(number: String, trend: KartTrend?) {
    var expanded by rememberSaveable(number) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(stringResource(R.string.kart_trend_title), style = MaterialTheme.typography.titleMedium)
        val change = trend?.change
        if (trend != null && change != null) {
            Caption(stringResource(if (trend.daysPerWindow == 6) R.string.kart_trend_long else R.string.kart_trend_short))
            ComparisonRow(stringResource(R.string.kart_trend_gap), kartPercent(change.percent))
            ComparisonRow(stringResource(R.string.kart_trend_pilots), "${change.earlierDrivers} → ${change.recentDrivers}")
            if (change.percent != 0.0) ComparisonRow(stringResource(R.string.kart_trend_agree),
                stringResource(R.string.direct_votes, change.agreeing, change.opponents))
            Caption(stringResource(R.string.kart_trend_note))
        } else Caption(stringResource(R.string.kart_trend_none))
        if (trend != null) {
            TextButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
                DisclosureLabel(stringResource(R.string.kart_trend_peers), expanded)
            }
            if (expanded) {
                Caption(stringResource(R.string.kart_trend_peers_note))
                trend.peers.forEach {
                    ComparisonRow(stringResource(R.string.kart, it.number), stringResource(R.string.kart_trend_starts, it.heats))
                }
            }
        }
    }
}
