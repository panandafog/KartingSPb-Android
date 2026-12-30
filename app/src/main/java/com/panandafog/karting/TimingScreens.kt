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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter

internal suspend fun <T> read(block: suspend () -> List<T>): Load<T> = try {
    Load.Ready(block())
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) { Load.Error }

@Composable
fun PersonalPanel(account: BoxAccount, club: BoxClub, exit: () -> Unit, initialRace: PersonalRace? = null,
                  initialPeriod: String = "all", initialStart: Long? = null, openArchive: (() -> Unit)? = null) {
    val track = Club.entries.first { it.key == club.key }
    val session = account.sessionScope(track)
    var pilot by remember(track, session) { mutableStateOf<PilotRow?>(null) }
    val openPilot: (Long) -> Unit = { pilot = PilotRow(it, null, "") }
    var protocol by remember { mutableStateOf<Load<Driver>>(Load.Loading) }
    var race by remember(initialRace) { mutableStateOf(initialRace) }
    var driver by remember { mutableStateOf<Driver?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    val period = rememberProfilePeriod(track, session, initialPeriod = initialPeriod, initialStart = initialStart)
    var winner by rememberSaveable(track, session, period.period, period.start) { mutableStateOf<String?>(null) }
    val historyScroll = rememberLazyListState()
    val rosterScroll = rememberLazyListState()
    val history = if (initialRace == null) cachedList(account.historyPages, club, refresh) { account.history(club) }
        else Load.Ready(listOf(initialRace))
    val allRaces = if (initialRace == null) (history as? Load.Ready)?.items.orEmpty() else emptyList()
    // Keep the period and filtered list alive while a protocol is on top of the history.
    val progress = rememberProfileProgress(track, allRaces, period, ::ProgressRun)
    val book = LocalPilots.current
    LaunchedEffect(book, race) {
        if (race != null && book.signedIn) book.load()
    }
    LaunchedEffect(book, race, retry) {
        val selected = race ?: return@LaunchedEffect
        val loaded = read { account.results(club, selected) }
        protocol = loaded
        if (loaded is Load.Ready) {
            val linked = book.identify(selected, loaded.items, personal = true)
            val index = loaded.items.indexOfFirst { it === driver }
            if (index >= 0) driver = linked[index]
            protocol = Load.Ready(linked)
            book.verifyProtocol(selected, linked)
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
            val selected = race
            when {
                person != null -> LapTable(person, openPilot)
                selected != null -> {
                    Results(protocol, rosterScroll, { protocol = Load.Loading; retry++ },
                        header = selected.resultHeader(protocol, openArchive)) { items ->
                        item { RaceCardsLink(account, club, selected) }
                        driverRows(items, profile = openPilot, book = book, source = Provider.ACTIVITY_BOX) { driver = it }
                    }
                }
                else -> {
                    val view = remember(progress.items, winner) { WinnerSelection(progress.items, winner) }
                    val colors = remember(view) { PaceColors(view.races.mapNotNull { displayedLap(it.best) }) }
                    Results(history, historyScroll, { refresh++ }) {
                        if (progress.hasDates) item { ProgressPeriodPicker(progress) }
                        if (view.winners.isNotEmpty()) item {
                            PersonalWinners(view, select = { winner = it }, open = { pilot = it })
                        }
                        if (view.races.isEmpty() && !progress.loading && !progress.failed) {
                            item { Caption(stringResource(R.string.empty)) }
                        }
                        items(view.races, key = { it.id }) { row ->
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
    }
    pilot?.let { row ->
        if (row.person != null) {
            // The victory count belongs to this period, not the driver's overall profile.
            PilotWindow(row.copy(wins = null), progress.period, progress.data?.start) { pilot = null }
        } else PilotWindow(row) { pilot = null }
    }
}

@Composable
fun RankingPanel(club: Club, refresh: Int, preferBox: Boolean, openPilot: (Long) -> Unit,
                 initialKarts: Boolean = false, initialDays: Int = 14) {
    val book = LocalPilots.current
    var page by rememberSaveable { mutableStateOf<PilotList?>(null) }
    val rankingState = rememberSaveableStateHolder()
    var karts by rememberSaveable { mutableStateOf(initialKarts) }
    var days by rememberSaveable { mutableIntStateOf(initialDays) }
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
        if (karts) KartRankings(club, days, refresh, records, useBox, published, initialKarts) { retry++ }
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
internal fun LivePanel(club: Club, primo: PrimoAccount, account: () -> Unit) {
    val monitor = LocalMonitor.current
    val feed = monitor.feeds.getValue(club)
    val data = feed.board
    val book = LocalPilots.current
    val portraits = livePortraits(data)
    val now = timingClock()
    val mine = feed.participant(now)
    val scales = remember(data?.rows) { LiveScales(data?.rows.orEmpty()) }
    val debug = diagnostics()
    var radioSettings by rememberSaveable(club) { mutableStateOf(false) }
    RaceAssistant.active?.takeIf { it.voiceActive }?.let { run ->
        EngineerBar(run) { radioSettings = true }
    }
    if (radioSettings) RadioSettings { radioSettings = false }
    debug?.Live(club, data, display = false)
    var selected by remember(book) { mutableStateOf<LiveDriverResult?>(null) }
    var actions by remember(book) { mutableStateOf<LiveDriverResult?>(null) }
    actions?.let {
        LiveDriverActions(it, feed, portraits, now, book.rows, book::setFavorite) { actions = null }
    }
    selected?.let { result ->
        if (club == Club.PRIMO) {
            val target = remember(result) { PrimoLiveTarget(result.target.initial, result.target.driver) }
            PrimoLiveScreen(target, feed, primo, { selected = null }, account)
        } else LiveDriverResults(result, feed, portraits, now) { selected = null }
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
        items(data.rows, key = { it.id }) { row ->
            val personal = mine === row
            val person = row.person ?: when {
                personal && book.ownerPerson != null -> book.ownerPerson
                row.publicId != null -> book.rows.singleOrNull { it.id == row.publicId }?.person
                else -> portraits[LivePortrait(row)]
            }
            val name = if (personal) row.name + " · " + stringResource(R.string.you) else row.name
            fun selection() = LiveDriverResult(DisplayTarget(club, data, row), person)
            LiveDriverCard(row, name, scales, Modifier.lapFill(row, lapClock, now), avatar = {
                if (personal && club == Club.PRIMO) PrimoAvatar(primo.directory, primo.pilot?.member, row.name)
                else PublicAvatar(row.publicId, row.name, person)
            }, actions = { actions = selection() }) { selected = selection() }
        }
    }
}

private val PersonalRace.knownWinner get() = winnerPersonId?.takeIf { it.isNotBlank() && !winner.isNullOrBlank() }

internal fun listOfWinners(races: List<PersonalRace>): List<PilotRow> =
    races.filter { it.knownWinner != null }.groupBy { it.winnerPersonId }
        .map { (id, wins) ->
            val latest = wins.maxBy { it.start ?: LocalDateTime.MIN }
            PilotRow(null, id, requireNotNull(latest.winner), wins = wins.size)
        }.sortedWith(compareByDescending<PilotRow> { it.wins }.thenBy { it.person })

internal class WinnerSelection(periodRaces: List<PersonalRace>, winner: String?) {
    val winners = listOfWinners(periodRaces)
    val selected = winners.firstOrNull { it.person == winner }
    val missing = periodRaces.size - winners.sumOf { it.wins ?: 0 }
    val races = if (selected == null) periodRaces else periodRaces.filter { it.knownWinner == selected.person }
}

@Composable
private fun PersonalWinners(view: WinnerSelection, select: (String?) -> Unit, open: (PilotRow) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        val active = view.selected
        TextButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
            DisclosureLabel(stringResource(R.string.club_winners), expanded)
        }
        if (active != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                FilterChip(true, { select(null) }, modifier = Modifier.weight(1f, fill = false),
                    label = { Text(active.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = { Text("×") })
                TextButton({ open(active) }) { Text(stringResource(R.string.pilot_profile)) }
            }
        }
        if (expanded) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(view.winners, key = { it.key }) { row ->
                    FilterChip(active == row, onClick = {
                        select(if (active == row) null else row.person)
                    }, leadingIcon = { PilotAvatar(row) }, label = { Text(row.name + " · " + row.wins) })
                }
            }
            if (view.missing > 0) Caption(stringResource(R.string.winner_period_missing, view.missing))
        }
        HorizontalDivider()
    }
}
