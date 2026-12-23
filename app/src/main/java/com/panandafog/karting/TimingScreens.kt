package com.panandafog.karting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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
fun PersonalPanel(account: BoxAccount, club: BoxClub, exit: () -> Unit) {
    val track = Club.entries.first { it.key == club.key }
    var pilotId by remember { mutableStateOf<Long?>(null) }
    val openPilot: (Long) -> Unit = { pilotId = it }
    var history by remember { mutableStateOf<Load<PersonalRace>>(Load.Loading) }
    var protocol by remember { mutableStateOf<Load<Driver>>(Load.Loading) }
    var race by remember { mutableStateOf<PersonalRace?>(null) }
    var driver by remember { mutableStateOf<Driver?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    val historyScroll = rememberLazyListState()
    val rosterScroll = rememberLazyListState()
    LaunchedEffect(refresh) {
        history = Load.Loading
        history = read { account.history(club) }
    }
    LaunchedEffect(race, retry) {
        val selected = race ?: return@LaunchedEffect
        val loaded = read { account.results(club, selected) }
        protocol = loaded
        if (loaded is Load.Ready) {
            val linked = PilotLinks.forHeat(track, selected, loaded.items)
            val index = loaded.items.indexOfFirst { it === driver }
            if (index >= 0) driver = linked[index]
            protocol = Load.Ready(linked)
        }
    }
    val back = {
        when {
            driver != null -> driver = null
            race != null -> race = null
            else -> exit()
        }
    }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(painterResource(R.drawable.back), stringResource(R.string.back)) }
                Column(Modifier.weight(1f)) {
                    Caption("Activity Box · " + stringResource(club.title))
                    Text(driver?.name ?: race?.name ?: stringResource(R.string.mine), style = MaterialTheme.typography.titleLarge)
                    race?.let { Caption(it.date) }
                }
            }
            val person = driver
            when {
                person != null -> LapTable(person, openPilot)
                race != null -> Results(protocol, rosterScroll, { retry++ }) { items ->
                    val personal = items.singleOrNull { it.personal }
                    driverRows(items, personal, openPilot) { driver = it }
                }
                else -> Results(history, historyScroll, { refresh++ }) { list ->
                    item { ProgressCard(track, remember(list) { list.map(::ProgressRun) }) }
                    items(list, key = { it.id }) { row ->
                        Entry(row.name ?: stringResource(R.string.race), row.best, {}, {
                            Caption(listOfNotNull(row.date, row.position?.let { "P$it" }).joinToString(" · "))
                        }) {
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
fun RankingPanel(club: Club, refresh: Int, openPilot: (Long) -> Unit) {
    val book = LocalPilots.current
    var directory by rememberSaveable { mutableStateOf(false) }
    var karts by rememberSaveable { mutableStateOf(false) }
    var days by rememberSaveable { mutableIntStateOf(14) }
    var retry by remember { mutableIntStateOf(0) }
    var records by remember(karts, days) { mutableStateOf<Load<Record>>(Load.Loading) }
    LaunchedEffect(club, karts, days, refresh, retry) {
        records = Load.Loading
        records = read { PublicTiming.ranking(club, karts, days) }
    }
    LaunchedEffect(book, refresh, records) {
        if (!karts && records !is Load.Loading) {
            val seed = if (!karts && days == 14) (records as? Load.Ready)?.items else null
            book.load(refresh = refresh > 0, ranking = seed)
        }
    }
    if (directory) {
        PilotDirectory(openPilot) { directory = false }
        return
    }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!karts, { karts = false }, { Text(stringResource(R.string.pilots)) })
        FilterChip(karts, { karts = true }, { Text(stringResource(R.string.karts)) })
        Spacer(Modifier.weight(1f))
        var show by remember { mutableStateOf(false) }
        Box {
            TextButton(onClick = { show = true }) { Text(period(days) + " ▾") }
            DropdownMenu(show, { show = false }) {
                for (value in listOf(1, 7, 14)) {
                    DropdownMenuItem(text = { Text(period(value)) }, onClick = { days = value; show = false })
                }
            }
        }
    }
    if (karts) {
        KartRankings(club, days, refresh, records) { retry++ }
        return
    }
    TextButton(onClick = { directory = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.directory) + "  ›")
    }
    key(karts, days) {
        Results(records, rememberLazyListState(), { retry++ }) { list ->
            itemsIndexed(list) { index, record ->
                Entry(record.name, record.time, { Text("${index + 1}", Modifier.width(42.dp),
                    color = MaterialTheme.colorScheme.primary)
                    PublicAvatar(record.id, record.name)
                }, {}) { openPilot(record.id) }
            }
        }
    }
}

@Composable
private fun period(days: Int) = stringResource(when (days) {
    1 -> R.string.day
    7 -> R.string.week
    else -> R.string.fortnight
})

@Composable
fun LivePanel(account: BoxAccount, club: Club, refresh: Int, openPilot: (Long) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var board by remember(club) { mutableStateOf<Board?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var waiting by remember { mutableStateOf(false) }
    LaunchedEffect(club, refresh, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (isActive) {
                    now = System.currentTimeMillis()
                    delay(1000)
                }
            }
            while (isActive) {
                try {
                    waiting = false
                    val timeout = launch { delay(12000); waiting = true }
                    try {
                        liveBoards(account, club).collect {
                            timeout.cancel()
                            waiting = false
                            board = it
                        }
                    } finally { timeout.cancel() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    board = (board ?: Board("", emptyList(), null)).copy(disconnected = true)
                }
                delay(5000)
            }
        }
    }
    var selected by remember { mutableStateOf<Pair<Board, LiveRow>?>(null) }
    selected?.let { (snapshot, row) ->
        LiveDriverInfo(club, snapshot, row, { selected = null }) { id ->
            selected = null
            openPilot(id)
        }
    }
    val data = board
    if (data == null && !waiting) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            val phase = when (data?.phase) {
                BoxPhase.RUNNING -> R.string.running
                BoxPhase.PAUSED -> R.string.paused
                BoxPhase.STOPPED -> R.string.stopped
                BoxPhase.FINISHED -> R.string.finished
                else -> null
            }
            val source = if (data?.phase != null) "Activity Box" else stringResource(R.string.public_archive)
            Caption(listOfNotNull(source, phase?.let { stringResource(it) }).joinToString(" · "))
            if (data?.disconnected == true) Text(stringResource(R.string.reconnect), color = MaterialTheme.colorScheme.error)
            else if (waiting || data == null || data.rows.isEmpty()) Text(stringResource(R.string.waiting))
            data?.title?.let { if (it.isNotBlank()) Text(it, style = MaterialTheme.typography.titleLarge) }
            data?.lastPassing?.let { at ->
                val timestamp = Instant.ofEpochMilli(at).atZone(ZoneId.of("Europe/Moscow"))
                val time = timestamp.format(DateTimeFormatter.ofPattern("dd.MM HH:mm:ss"))
                Caption(stringResource(R.string.passing, time))
            }
            if (data?.expiresAt?.let { now >= it } == true) {
                Text(stringResource(R.string.stale), color = MaterialTheme.colorScheme.primary)
            }
        }
        if (data?.rows?.any { it.last != null } == true) {
            item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { Caption(stringResource(R.string.last_lap)) } }
        }
        items(data?.rows.orEmpty(), key = { it.id }) { row ->
            Entry(row.name, row.last?.let(::lapTime), {
                Text(row.position?.toString() ?: "–", Modifier.width(32.dp), color = MaterialTheme.colorScheme.primary)
                PublicAvatar(row.publicId, row.name, row.person)
            }, {
                val kart = row.kart?.let { stringResource(R.string.kart, it) }
                val laps = stringResource(R.string.laps, row.laps)
                Caption(listOfNotNull(kart, laps, row.gap).joinToString(" · "))
                row.best?.let { Caption(stringResource(R.string.best) + " · " + lapTime(it)) }
            }) {
                if (row.publicId != null) openPilot(row.publicId) else if (data != null) selected = data to row
            }
        }
    }
}

@Composable
private fun LiveDriverInfo(club: Club, primary: Board, row: LiveRow, close: () -> Unit, open: (Long) -> Unit) {
    var loading by remember(row) { mutableStateOf(true) }
    var id by remember(row) { mutableStateOf<Long?>(null) }
    LaunchedEffect(club, row) {
        try {
            if (row.best != null && row.kart != null) {
                val snapshot = withTimeoutOrNull(4500) { PublicTiming.boards(club).first() }
                id = PilotLinks.liveId(club, row, primary, snapshot)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            id = null
        } finally { loading = false }
    }
    AlertDialog(onDismissRequest = close, title = { Text(row.name) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val kart = row.kart?.let { stringResource(R.string.kart, it) }
            Text(listOfNotNull(row.position?.let { "P$it" }, kart, stringResource(R.string.laps, row.laps)).joinToString(" · "))
            row.best?.let { Text(stringResource(R.string.best) + " · " + lapTime(it)) }
            row.last?.let { Text(stringResource(R.string.last_lap) + " · " + lapTime(it)) }
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                id == null -> Caption(stringResource(R.string.no_profile))
                else -> Caption(stringResource(R.string.public_archive))
            }
        }
    }, confirmButton = {
        id?.let { value -> TextButton({ open(value) }) { Text(stringResource(R.string.pilot_profile)) } }
    }, dismissButton = { TextButton(close) { Text(stringResource(android.R.string.cancel)) } })
}
