package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalPreferBox = compositionLocalOf { true }
private val LocalKartCard = compositionLocalOf<String?> { null }

@Composable
internal fun KartLink(raw: String) {
    val number = kartKey(raw)
    val book = LocalPilots.current
    val title = stringResource(R.string.kart, raw)
    val primo = book.club == Club.PRIMO
    val primoNumber = if (primo) primoKartNumber(raw, LocalPrimoKartPath.current) else null
    if (number == null || LocalKartCard.current == number || (primo && primoNumber == null)) {
        Text(title)
        return
    }
    var open by remember(book, number) { mutableStateOf(false) }
    TextButton({ open = true }, contentPadding = PaddingValues(0.dp)) {
        Text(title)
        Chevron(Modifier.padding(start = 4.dp), ChevronDirection.FORWARD)
    }
    if (open) {
        if (primoNumber != null) PrimoKartWindow(primoNumber, { open = false })
        else KartWindow(number, close = { open = false })
    }
}

// A card owns its period. Returning to the original window reuses the ranking's
// fleet and scroll state. Live history never starts a request for an unbounded period.
@Composable
internal fun KartWindow(number: String, initialDays: Int = 14, close: () -> Unit, adjusted: Boolean = false,
                        ranking: (@Composable () -> Unit)? = null) {
    val book = LocalPilots.current
    val title = stringResource(R.string.kart, number) + " · " + stringResource(book.club.title)
    CompositionLocalProvider(LocalKartCard provides number) {
        DetailPage(title, close) {
            KartPeriods(initialDays, book.club.usesBox) { days ->
                when {
                    days == null -> SavedKartHistory(book.historyStore, number)
                    days == initialDays && ranking != null -> ranking()
                    else -> DirectKartCard(number, days, fromRanking = ranking != null, adjusted = adjusted)
                }
            }
        }
    }
}

@Composable
internal fun KartPeriods(initialDays: Int, canShowSaved: Boolean, content: @Composable (Int?) -> Unit) {
    var days by rememberSaveable(initialDays, canShowSaved) { mutableStateOf<Int?>(initialDays) }
    val choices = if (canShowSaved) listOf(1, 7, 14, null) else listOf(1, 7, 14)
    SlidingTabs(choices, days, { days = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        compact = true) { item ->
        Text(if (item == null) stringResource(R.string.kart_all_time) else period(item),
            style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    key(days) { content(days) }
}

// A card opened from the ranking needs the other karts in the new period to
// recompute head-to-head and adjusted pace. A protocol only requests its own kart.
@Composable
private fun DirectKartCard(number: String, days: Int, fromRanking: Boolean, adjusted: Boolean) {
    val book = LocalPilots.current
    val club = book.club
    val method = LocalKartSettings.current.kartMethod
    val insights = LocalKartSettings.current.kartInsights
    val trends = LocalKartSettings.current.kartTrends && days > 1 && (adjusted || !fromRanking)
    val useBox = LocalPreferBox.current && club.usesBox
    val finishes = if (useBox) book.historyStore.races.collectAsState().value else emptyList()
    var retry by remember { mutableIntStateOf(0) }
    val ranking = if (useBox && book.signedIn) cachedList(book.leaderboard, days, retry) {
        book.ranking(days)
    } else null
    val published = (ranking as? Load.Ready)?.items.orEmpty()
    val rankKey = RankingKey(club, true, days)
    val rankingRecords = if (fromRanking) cachedList(PublicSnapshots.rankings, rankKey, retry) {
        PublicTiming.ranking(club, true, days)
    } else null
    val archive = (rankingRecords as? Load.Ready)?.items ?: PublicSnapshots.rankings[rankKey].orEmpty()
    val request = remember(archive, number, fromRanking, rankingRecords is Load.Ready) {
        KartCardRequest(number, archive, fromRanking && rankingRecords is Load.Ready)
    }
    val pages by key(book, days, request, retry) {
        produceState<Load<KartPage>>(Load.Loading, rankingRecords == Load.Loading) {
            if (rankingRecords == Load.Loading) return@produceState
            val cache = PublicSnapshots.kartSamples
            val cacheKey = club to days
            val cached = cache[cacheKey].orEmpty()
            val missing = request.missing(cached, retry > 0)
            if (missing.isEmpty()) {
                value = Load.Ready(request.relevant(cached))
            } else {
                val fresh = read { KartAnalysis.pages(club, days, missing) }
                val combined = request.merge(cached, (fresh as? Load.Ready)?.items.orEmpty())
                // A direct lookup must not extend the lifetime of unrelated cached samples.
                if (fresh is Load.Ready && (cached.isEmpty() || request.fleet && fresh.items.size == request.records.size)) {
                    cache[cacheKey] = fresh.items
                }
                value = Load.Ready(combined, stale = fresh !is Load.Ready || fresh.items.size < missing.size)
            }
        }
    }
    val samples = (pages as? Load.Ready)?.items.orEmpty()
    val metrics by key(samples, finishes, retry, method, trends, insights) {
        produceState<Load<KartMetrics>>(Load.Loading) {
            value = read { withContext(Dispatchers.Default) {
                KartAnalysis.scores(club, days, samples.map { it.raw }, finishes, method = method, trends = trends, insights = insights)
            } }
        }
    }
    val entry = remember(request, published, metrics, samples) {
        KartAnalysis.combine(request.records, published, (metrics as? Load.Ready)?.items.orEmpty(),
            samples.map { it.id }.toSet()).firstOrNull { it.number == number }
    }
    val pending = ranking == Load.Loading || rankingRecords == Load.Loading || pages == Load.Loading || metrics == Load.Loading
    val incomplete = listOf(ranking, rankingRecords, pages, metrics).any { it is Load.Error || (it is Load.Ready && it.stale) }
    if (entry != null) KartResults(entry, pending, { retry++ }, trends,
        (metrics as? Load.Ready)?.items.orEmpty(), days, incomplete)
    else Column(Modifier.padding(16.dp)) {
        if (pending) LoadingRows(4)
        else {
            Caption(stringResource(if (incomplete) R.string.failed else R.string.kart_empty))
            TextButton({ retry++ }) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
internal fun KartResults(entry: KartEntry, pending: Boolean, retry: () -> Unit,
                         trends: Boolean, fleet: List<KartMetrics>, days: Int, incomplete: Boolean = false) {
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
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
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
            else if (entry.missing || incomplete) TextButton(retry) { Text(stringResource(R.string.kart_unavailable)) }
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
                Caption(listOfNotNull(heat.date?.rankDate() ?: heat.label, heat.driver.takeIf { heat.driverId == null },
                    stringResource(origin)).joinToString(" · "))
                heat.driverId?.let { id ->
                    val name = heat.driver ?: "#$id"
                    TextButton({ member = PilotRow(id, null, name) }, contentPadding = PaddingValues(0.dp)) {
                        Text(name)
                        Chevron(Modifier.padding(start = 4.dp), ChevronDirection.FORWARD)
                    }
                }
            }, tint = tint[heat.ms]) { selected = heat }
        }
        val kartId = entry.number.toLongOrNull()?.takeIf { it > 0 }
        if (kartId != null && (entry.archiveBest != null || heats.any { it.archive != null })) item {
            val context = LocalContext.current
            val requests = LocalPilots.current.club.requests
            val url = remember(requests, kartId, days) { runCatching { requests.kartProfile(kartId, days) }.getOrNull() }
            if (url != null) TextButton({ context.openClubLink(url) }) { Text(stringResource(R.string.pilot_on_site)) }
        }
    }
    selected?.let { heat ->
        if (heat.finish != null) FinishDetails(heat.finish) { selected = null }
        else ArchiveKartRace(heat) { selected = null }
    }
    member?.let { PilotWindow(it) { member = null } }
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
