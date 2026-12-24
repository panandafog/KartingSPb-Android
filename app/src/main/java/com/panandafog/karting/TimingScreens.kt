package com.panandafog.karting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.*
import java.time.format.DateTimeFormatter

internal suspend fun <T> read(block: suspend () -> List<T>): Load<T> = try {
    Load.Ready(block())
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) { Load.Error }

@Composable
fun PersonalPanel(account: BoxAccount, club: BoxClub, exit: () -> Unit, initialRace: PersonalRace? = null) {
    val track = Club.entries.first { it.key == club.key }
    var pilotId by remember { mutableStateOf<Long?>(null) }
    val openPilot: (Long) -> Unit = { pilotId = it }
    var protocol by remember { mutableStateOf<Load<Driver>>(Load.Loading) }
    var race by remember(initialRace) { mutableStateOf(initialRace) }
    var driver by remember { mutableStateOf<Driver?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var winner by remember { mutableStateOf<String?>(null) }
    val historyScroll = rememberLazyListState()
    val rosterScroll = rememberLazyListState()
    val history = if (initialRace == null) cachedList(account.historyPages, club, refresh) { account.history(club) }
        else Load.Ready(listOf(initialRace))
    val book = LocalPilots.current
    LaunchedEffect(book, race) {
        if (race != null && book.signedIn) book.load()
    }
    LaunchedEffect(book, race, retry) {
        val selected = race ?: return@LaunchedEffect
        val loaded = read { account.results(club, selected) }
        protocol = loaded
        if (loaded is Load.Ready) {
            val linked = book.identify(selected, loaded.items)
            val index = loaded.items.indexOfFirst { it === driver }
            if (index >= 0) driver = linked[index]
            protocol = Load.Ready(linked)
        }
    }
    val back = {
        when {
            driver != null -> driver = null
            race != null && initialRace == null -> race = null
            else -> exit()
        }
    }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(painterResource(R.drawable.back), stringResource(R.string.back)) }
                Column(Modifier.weight(1f)) {
                    Caption(stringResource(club.title))
                    if (race == null || driver != null) diagnostics()?.Source(Provider.ACTIVITY_BOX)
                    Text(driver?.name ?: race?.name ?: stringResource(R.string.mine), style = MaterialTheme.typography.titleLarge)
                    race?.let { Caption(it.date) }
                }
            }
            HeaderDivider()
            val person = driver
            when {
                person != null -> LapTable(person, openPilot)
                race != null -> Results(protocol, rosterScroll, { retry++ }) { items ->
                    val personal = items.singleOrNull { it.personal }
                    race?.let { selected -> item { RaceCardsLink(account, club, selected) } }
                    driverRows(items, personal, openPilot, book = book, source = Provider.ACTIVITY_BOX) { driver = it }
                }
                else -> Results(history, historyScroll, { refresh++ }) { list ->
                    val winners = listOfWinners(list)
                    val selected = winner?.takeIf { id -> winners.any { it.person == id } }
                    if (winners.isNotEmpty()) item {
                        PersonalWinners(winners, selected) { winner = it }
                    }
                    val races = if (selected == null) list else list.filter { it.winnerPersonId == selected }
                    val colors = PaceColors(races.mapNotNull { displayedLap(it.best) })
                    items(races, key = { it.id }) { row ->
                        PersonalRaceRow(row, colors) {
                            rosterScroll.requestScrollToItem(0)
                            protocol = Load.Loading
                            race = row
                        }
                    }
                }
            }
        }
    }
    pilotId?.let { id -> PilotPanel(track, id) { pilotId = null } }
}

@Composable
fun RankingPanel(club: Club, refresh: Int, preferBox: Boolean, openPilot: (Long) -> Unit) {
    val book = LocalPilots.current
    var page by rememberSaveable { mutableStateOf<PilotList?>(null) }
    val rankingState = rememberSaveableStateHolder()
    var karts by rememberSaveable { mutableStateOf(false) }
    var days by rememberSaveable { mutableIntStateOf(14) }
    var retry by remember { mutableIntStateOf(0) }
    val current = page
    if (current != null) {
        PilotDirectory(openPilot, current) { page = null }
        return
    }
    val useBox = preferBox && club.usesBox
    val published = if (useBox && book.signedIn) cachedList(book.leaderboard, days, refresh to retry) {
        book.ranking(days)
    } else null
    val boxPilots = !karts && (published === Load.Loading || (published as? Load.Ready)?.items?.isNotEmpty() == true)
    val records = if (boxPilots) Load.Loading else cachedList(PublicSnapshots.rankings, RankingKey(club, karts, days), refresh to retry) {
        PublicTiming.ranking(club, karts, days)
    }
    LaunchedEffect(book, refresh, records) {
        if (!karts && records !is Load.Loading && (records as? Load.Ready)?.stale != true) {
            val seed = if (!karts && days == 14) (records as? Load.Ready)?.items else null
            book.load(refresh = refresh > 0, ranking = seed)
        }
    }
    PilotShortcuts { page = it }
    RankingControls(karts, { karts = it }) {
        RankingPeriod(days) { days = it }
    }
    rankingState.SaveableStateProvider(if (karts) "karts" else "pilots") {
        if (karts) KartRankings(club, days, refresh, records, useBox, published) { retry++ }
        else if (boxPilots) {
            diagnostics()?.Source(Provider.ACTIVITY_BOX)
            BoxPilotRankings(days, published, { retry++ }, openPilot)
        } else {
            diagnostics()?.Source(Provider.ARCHIVE)
            if (useBox) RankingFallback(published) { retry++ }
            PilotRankings(days, records, { retry++ }, openPilot)
        }
    }
}

@Composable
private fun PilotRankings(days: Int, records: Load<Record>, reload: () -> Unit, openPilot: (Long) -> Unit) {
    RankingDivider()
    key(days) {
        Results(records, rememberLazyListState(), reload) { list ->
            itemsIndexed(list) { index, record ->
                Entry(record.name, record.time, {
                    RankBadge(index + 1)
                    PublicAvatar(record.id, record.name)
                }, {}) { openPilot(record.id) }
            }
        }
    }
}

@Composable
internal fun period(days: Int) = stringResource(when (days) {
    1 -> R.string.day
    7 -> R.string.week
    else -> R.string.fortnight
})

@Composable
internal fun LivePanel(club: Club, primo: PrimoAccount, account: () -> Unit, openPilot: (Long) -> Unit) {
    val monitor = LocalMonitor.current
    val feed = monitor.feeds.getValue(club)
    val data = feed.board
    val now = timingClock()
    val mine = feed.participant(now)
    val colors = remember(data) { PaceColors(data?.rows.orEmpty().mapNotNull { it.last }) }
    val debug = diagnostics()
    var radioSettings by rememberSaveable(club) { mutableStateOf(false) }
    if (mine != null || debug?.showEngineerBar == true) {
        EngineerBar(club) { radioSettings = true }
    }
    if (radioSettings) RadioSettings { radioSettings = false }
    debug?.Live(club, data)
    var selected by remember { mutableStateOf<Pair<Board, LiveRow>?>(null) }
    selected?.let { (snapshot, row) ->
        if (club == Club.PRIMO) {
            val target = remember(snapshot, row) { PrimoLiveTarget(snapshot, row) }
            PrimoLiveScreen(target, feed, primo, { selected = null }, account)
        } else LiveDriverInfo(club, snapshot, row, { selected = null }) { id ->
            selected = null
            openPilot(id)
        }
    }
    if (data == null) {
        LoadingRows(6, inset = true)
        return
    }
    val lapClock = if (data.fresh(now)) rememberLapClock(data.rows) else null
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            val phase = when (data.state) {
                BoxPhase.RUNNING -> R.string.running
                BoxPhase.PAUSED -> R.string.paused
                BoxPhase.STOPPED -> R.string.stopped
                BoxPhase.FINISHED -> R.string.finished
                else -> null
            }
            val status = listOfNotNull(phase?.let { stringResource(it) },
                data.actualStart?.let { stringResource(R.string.live_start, it.rankDate()) })
            if (status.isNotEmpty()) Caption(status.joinToString(" · "))
            if (data.disconnected) {
                Text(stringResource(R.string.reconnect), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { LiveHub.retry(club) }) { Text(stringResource(R.string.retry)) }
            } else if (data.rows.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.extraLarge) {
                        Icon(painterResource(R.drawable.live_signal), null, Modifier.padding(16.dp).size(36.dp),
                            tint = MaterialTheme.colorScheme.primary)
                    }
                    Text(stringResource(R.string.waiting), style = MaterialTheme.typography.titleMedium)
                }
            }
            data.title.let { if (it.isNotBlank()) Text(it, style = MaterialTheme.typography.titleLarge) }
            data.lastPassing?.let { at ->
                val timestamp = Instant.ofEpochMilli(at).atZone(ZoneId.of("Europe/Moscow"))
                val time = timestamp.format(DateTimeFormatter.ofPattern("dd.MM HH:mm:ss"))
                Caption(stringResource(R.string.passing, time))
            }
            if (!data.disconnected && data.rows.isNotEmpty() && data.state != BoxPhase.FINISHED && !data.fresh(now)) {
                Text(stringResource(R.string.stale), color = MaterialTheme.colorScheme.primary)
            }
        }
        if (mine != null) item {
            Button({ monitor.display = DisplayTarget(club, data, mine) }, Modifier.fillMaxWidth()) {
                Text(listOfNotNull(stringResource(R.string.driver_display),
                    mine.kart?.let { stringResource(R.string.kart, it) }).joinToString(" · "))
            }
        }
        if (data.rows.any { it.last != null }) {
            item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { Caption(stringResource(R.string.last_lap)) } }
        }
        items(data.rows, key = { it.id }) { row ->
            val personal = mine === row
            val name = if (personal) row.name + " · " + stringResource(R.string.you) else row.name
            Entry(name, row.last?.let(::lapTime), {
                Text(row.position?.toString() ?: "–", Modifier.width(32.dp), color = MaterialTheme.colorScheme.primary)
                if (personal && club == Club.PRIMO) PrimoAvatar(primo.directory, primo.pilot?.member, row.name)
                else PublicAvatar(row.publicId, row.name, row.person)
            }, {
                val kart = row.kart?.let { stringResource(R.string.kart, it) }
                val laps = if (row.hasLapCount) stringResource(R.string.laps, row.laps) else null
                Caption(listOfNotNull(kart, laps, row.gapLabel()).joinToString(" · "))
                row.best?.let { Caption(stringResource(R.string.best) + " · " + lapTime(it)) }
            }, modifier = Modifier.lapFill(row, lapClock, now), tint = colors[row.last]) {
                selected = data to row
            }
        }
    }
}

@Composable
private fun LiveDriverInfo(club: Club, primary: Board, row: LiveRow, close: () -> Unit, open: (Long) -> Unit) {
    val book = LocalPilots.current
    val linked = row.person?.let { person -> book.rows.singleOrNull { it.person == person && it.id != null } }
    var showMember by remember(row) { mutableStateOf(false) }
    var loading by remember(row) { mutableStateOf(true) }
    val monitor = LocalMonitor.current
    var inferredId by remember(book, row) { mutableStateOf<Long?>(null) }
    val id = row.publicId ?: linked?.id ?: inferredId
    LaunchedEffect(book, row) {
        try {
            if (id == null && row.best != null && row.kart != null) {
                val snapshot = withTimeoutOrNull(4500) { PublicTiming.boards(club).first() }
                val match = PilotLinks.liveId(club, row, primary, snapshot)
                if (match != null && row.person != null) book.rememberLive(match, row)
                else inferredId = match
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            inferredId = null
        } finally { loading = false }
    }
    AlertDialog(onDismissRequest = close, title = { Text(row.name) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val kart = row.kart?.let { stringResource(R.string.kart, it) }
            Text(listOfNotNull(row.position?.let { "P$it" }, kart, stringResource(R.string.laps, row.laps)).joinToString(" · "))
            row.best?.let { Text(stringResource(R.string.best) + " · " + lapTime(it)) }
            row.last?.let { Text(stringResource(R.string.last_lap) + " · " + lapTime(it)) }
            Button({ close(); monitor.display = DisplayTarget(club, primary, row) }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.driver_display))
            }
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                id != null -> diagnostics()?.Source(Provider.ARCHIVE)
                row.person != null -> diagnostics()?.Source(Provider.ACTIVITY_BOX)
                else -> Caption(stringResource(R.string.no_profile))
            }
        }
    }, confirmButton = {
        TextButton({
            if (id != null) open(id) else showMember = true
        }, enabled = id != null || row.person != null) { Text(stringResource(R.string.pilot_profile)) }
    }, dismissButton = { TextButton(close) { Text(stringResource(android.R.string.cancel)) } })
    if (showMember) MemberDialog(PilotRow(null, row.person, row.name), open) { showMember = false }
}

internal fun listOfWinners(races: List<PersonalRace>): List<PilotRow> =
    races.filter { it.winner != null && it.winnerPersonId != null }.groupBy { it.winnerPersonId }
        .map { (id, wins) -> PilotRow(null, id, requireNotNull(wins.first().winner), wins = wins.size) }
        .sortedByDescending { it.wins }

@Composable
private fun PersonalWinners(winners: List<PilotRow>, selected: String?, select: (String?) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        val active = winners.firstOrNull { it.person == selected }
        TextButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
            DisclosureLabel(stringResource(R.string.club_winners), expanded)
        }
        if (active != null) {
            FilterChip(true, { select(null) }, label = { Text(active.name + "  ×") })
        }
        if (expanded) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(winners, key = { it.key }) { row ->
                    FilterChip(selected == row.person, onClick = {
                        select(if (selected == row.person) null else row.person)
                    }, leadingIcon = { PilotAvatar(row) }, label = { Text(row.name + " · " + row.wins) })
                }
            }
        }
        HorizontalDivider()
    }
}
