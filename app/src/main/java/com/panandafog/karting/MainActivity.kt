package com.panandafog.karting

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val colors = darkColorScheme(
    background = Color(0xFF101113), surface = Color(0xFF1E2024),
    primary = Color(0xFFFF922F), onPrimary = Color.Black,
    onSurfaceVariant = Color(0xFFA8ABB2), onSurface = Color.White
)

class MainActivity : ComponentActivity() {
    private val account by viewModels<BoxAccount>()
    private val primo by viewModels<PrimoAccount>()
    private val model by viewModels<RacesModel>()
    private var requestedClub by mutableStateOf<Club?>(null)

    private fun handle(intent: Intent) {
        if (intent.action == RaceService.OPEN) {
            requestedClub = Club.entries.firstOrNull { it.key == intent.getStringExtra(RaceService.OPEN) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LiveHub.init(applicationContext)
        RaceAssistant.init(application)
        if (savedInstanceState == null) handle(intent)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = colors) {
                var tab by rememberSaveable { mutableIntStateOf(0) }
                var inAccount by rememberSaveable { mutableStateOf(false) }
                val books = remember(account.sessionRevision) {
                    Club.entries.associateWith { PilotBook(applicationContext, it, account) }
                }
                val book = books.getValue(model.club)
                val monitor = remember(books) { RaceMonitor() }
                var pilotId by rememberSaveable(model.club) { mutableStateOf<Long?>(null) }
                LaunchedEffect(requestedClub) {
                    requestedClub?.let {
                        monitor.display = null
                        inAccount = false
                        pilotId = null
                        model.openLive(it)
                        tab = 1
                        requestedClub = null
                    }
                }
                LaunchedEffect(primo) { primo.restore() }
                val results = model.results
                val race = model.race
                LaunchedEffect(book, race, results) {
                    if (model.club != Club.PRIMO && race != null && results is Load.Ready) {
                        book.observe(race, results.items)
                        if (book.signedIn) book.load()
                    }
                }
                CompositionLocalProvider(LocalPilots provides book, LocalMonitor provides monitor) {
                    val live = model.club.takeIf { tab == 1 && !inAccount && pilotId == null }
                    MonitorClubs(books, account, primo.pilot, live)
                    ObserveRace(monitor, books, primo)
                    RacePermission()
                    Box {
                        key(model.club) {
                            ArchiveScreen(model, primo, tab, { tab = it }, inAccount || pilotId != null,
                                { pilotId = it }) { inAccount = true }
                            pilotId?.let { id ->
                                PilotPanel(model.club, id) { pilotId = null }
                            }
                        }
                        if (inAccount && model.club == Club.PRIMO) {
                            PrimoScreen(primo) { inAccount = false }
                        } else if (inAccount && model.club.usesBox) {
                            BoxScreen(account, model.club) { inAccount = false }
                        }
                        if (monitor.display == null && !account.busy) {
                            RaceBanner(monitor, live, Modifier.align(Alignment.BottomCenter)) { club ->
                                inAccount = false
                                pilotId = null
                                model.openLive(club)
                                tab = 1
                            }
                        }
                        monitor.display?.let {
                            DriverDisplay(this@MainActivity, it, monitor.feeds.getValue(it.club)) { monitor.display = null }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveScreen(model: RacesModel, primo: PrimoAccount, tab: Int, select: (Int) -> Unit, covered: Boolean, openPilot: (Long) -> Unit, account: () -> Unit) {
    var refresh by remember { mutableIntStateOf(0) }
    val race = model.race
    val driver = model.driver
    val rankingState = rememberSaveableStateHolder()
    val links = if (model.club == Club.PRIMO && (tab == 0 || race != null)) primoArchiveLinks(model, primo, account) else null
    val historyScroll = rememberLazyListState()
    val resultScroll = rememberLazyListState()
    BackHandler(enabled = race != null) { model.back() }
    Surface(color = colors.background, contentColor = Color.White) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (race != null) {
                    IconButton(onClick = model::back) {
                        Icon(painterResource(R.drawable.back), stringResource(R.string.back))
                    }
                } else {
                    Icon(painterResource(R.drawable.ic_karting), null, Modifier.size(48.dp), tint = Color.Unspecified)
                }
                if (race == null) {
                    ClubMenu(model.club, tab, model::select, Modifier.weight(1f))
                } else {
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Caption("${stringResource(model.club.title)}  ·  ${race.date}  ·  ${race.time}")
                        Text(driver?.name ?: race.name, style = MaterialTheme.typography.titleLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (race == null && (model.club.usesBox || model.club == Club.PRIMO)) {
                    IconButton(onClick = account) {
                        Icon(painterResource(R.drawable.profile), stringResource(R.string.profile), tint = colors.primary)
                    }
                }
                if (driver == null) {
                    IconButton(onClick = { when {
                        race != null || tab == 0 -> model.reload()
                        tab == 1 -> LiveHub.retry(model.club)
                        else -> {
                            if (model.club == Club.PRIMO) model.reload()
                            refresh++
                        }
                    } }) {
                        Icon(painterResource(R.drawable.refresh), stringResource(R.string.refresh), tint = colors.primary)
                    }
                }
            }
            if (race == null) {
                PrimaryTabRow(selectedTabIndex = tab, containerColor = colors.background) {
                    listOf(R.string.archive, R.string.live, R.string.rankings).forEachIndexed { index, label ->
                        Tab(selected = index == tab, onClick = { select(index) }, text = { Text(stringResource(label)) })
                    }
                }
            }
            when {
                tab == 1 -> if (!covered) LivePanel(model.club, primo, account, openPilot)
                tab == 2 && race == null && model.club == Club.PRIMO -> rankingState.SaveableStateProvider("primo") {
                    PrimoRankings(refresh, primo, account, covered, model.history) { heat ->
                        resultScroll.requestScrollToItem(0)
                        model.open(heat)
                    }
                }
                tab == 2 && race == null -> RankingPanel(model.club, refresh, openPilot)
                driver != null -> LapTable(driver, openPilot, links)
                race != null -> Results(model.results, resultScroll, model::reload) { drivers ->
                    if (model.club == Club.PRIMO && drivers.all { it.laps.isEmpty() }) {
                        item { Caption(stringResource(R.string.no_replay)) }
                    }
                    driverRows(drivers, profile = openPilot, primo = links, open = model::laps)
                }
                else -> Results(model.history, historyScroll, model::reload) { races ->
                    item { Text(stringResource(R.string.races), style = MaterialTheme.typography.headlineMedium) }
                    races.groupBy { it.date }.forEach { (day, rows) ->
                        item { Text(day, Modifier.padding(top = 12.dp, bottom = 4.dp), color = colors.primary) }
                        items(rows, key = { it.id }) { row ->
                            val title = if (links?.races?.containsKey(row.id) == true)
                                row.name + " · " + stringResource(R.string.you) else row.name
                            Entry(title, row.time, {}, {
                                row.configuration?.let { Caption(it) }
                                row.count?.let { Caption(stringResource(R.string.drivers, it)) }
                            }) {
                                resultScroll.requestScrollToItem(0)
                                model.open(row)
                            }
                        }
                    }
                    if (model.next != null) item {
                        TextButton(onClick = model::older, enabled = !model.loadingMore, modifier = Modifier.fillMaxWidth()) {
                            if (model.loadingMore) CircularProgressIndicator(Modifier.size(20.dp))
                            else Text(stringResource(if (model.moreFailed) R.string.retry else R.string.older))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun clubName(club: Club) = if (club == Club.PRIMO) stringResource(club.title)
    else stringResource(R.string.club, stringResource(club.title))

@Composable
private fun ClubMenu(club: Club, tab: Int, select: (Club) -> Unit, modifier: Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(Modifier.fillMaxWidth().clickable { expanded = true }.padding(8.dp)) {
            Caption(when {
                club == Club.PRIMO -> when (tab) {
                    0 -> "Kart-Center"
                    1 -> "Apex Timing"
                    else -> "Apex Timing · Kart-Center"
                }
                tab == 1 -> stringResource(R.string.live)
                club == Club.DRIVE && tab == 0 -> "Kart Chrono"
                else -> stringResource(R.string.public_archive)
            })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(clubName(club),
                    Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleLarge,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(" ▾", color = colors.primary)
            }
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            Club.entries.forEach { option ->
                DropdownMenuItem(text = { Text(clubName(option)) },
                    trailingIcon = { if (option == club) Text("✓", color = colors.primary) },
                    onClick = { expanded = false; select(option) })
            }
        }
    }
}

@Composable
internal fun <T> Results(
    data: Load<T>, scroll: LazyListState, retry: () -> Unit,
    content: LazyListScope.(List<T>) -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (data) {
            Load.Loading -> {
                var show by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { delay(180); show = true }
                if (show) CircularProgressIndicator()
            }
            Load.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.failed), Modifier.padding(16.dp))
                Button(onClick = retry) { Text(stringResource(R.string.retry)) }
            }
            is Load.Ready -> if (data.items.isEmpty()) {
                Text(stringResource(R.string.empty))
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    content(data.items)
                }
            }
        }
    }
}

@Composable
internal fun Entry(title: String, value: String?, leading: @Composable () -> Unit,
                  detail: @Composable () -> Unit, open: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(16.dp))
        .then(if (open == null) Modifier else Modifier.clickable(onClick = open))
        .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            detail()
        }
        if (value != null) Text(value, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
        if (open != null) Text("›", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleLarge, color = colors.primary)
    }
}

@Composable
internal fun Caption(value: String) {
    if (value.isNotBlank()) Text(value, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
internal fun LapTable(driver: Driver, profile: ((Long) -> Unit)? = null, primo: PrimoLinks? = null) {
    primo?.Resolve(driver)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                driver.kart?.let { Text(stringResource(R.string.kart, it)) }
                driver.best?.let { Column { Caption(stringResource(R.string.best)); Text(it, color = colors.primary) } }
                driver.average?.let { Column { Caption(stringResource(R.string.average)); Text(it) } }
            }
        }
        driver.pace?.let { pace ->
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Metric(R.string.median, lapTime(pace.median))
                    pace.bestThree?.let { Metric(R.string.best_three, lapTime(it)) }
                    Metric(R.string.near_best, "${pace.nearBest}/${pace.count}")
                }
                Caption(stringResource(R.string.stability_hint))
            }
        }
        primo?.open(driver)?.let { show ->
            item { Entry(stringResource(R.string.pilot_profile), null, { primo.Avatar(driver) }, { Caption(driver.name) }, show) }
        }
        if (driver.publicId != null && profile != null) item {
            Entry(stringResource(R.string.pilot_profile), null, {}, { Caption(driver.name) }) {
                profile(driver.publicId)
            }
        }
        if (driver.laps.size > 1) item { LapChart(listOf(driver)) }
        item {
            LapRow(stringResource(R.string.lap), stringResource(R.string.position),
                stringResource(R.string.time), stringResource(R.string.average), colors.onSurfaceVariant)
        }
        items(driver.laps) { lap ->
            val color = when {
                !lap.pace -> colors.onSurfaceVariant
                lap.time == driver.best -> Color(0xFF7EDCAA)
                else -> Color.White
            }
            LapRow(lap.number.toString(), lap.position ?: "–", lap.time + if (lap.pace) "" else "*",
                lap.average ?: "–", color)
            if (lap.sectors.any { it != null }) {
                Caption(lap.sectors.mapIndexedNotNull { i, ms ->
                    ms?.let { "S${i + 1} · ${lapTime(it)}" }
                }.joinToString("   "))
            }
        }
        if (driver.laps.any { !it.pace }) item { Caption(stringResource(R.string.omitted)) }
    }
}

@Composable
private fun LapRow(number: String, position: String, time: String, average: String, color: Color) {
    Row(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(number, Modifier.weight(1f), color)
        Text(position, Modifier.weight(1f), color)
        Text(time, Modifier.weight(2f), color, textAlign = TextAlign.End)
        Text(average, Modifier.weight(2f), color, textAlign = TextAlign.End)
    }
}

internal fun LazyListScope.driverRows(drivers: List<Driver>, personal: Driver? = null,
                                      profile: ((Long) -> Unit)? = null, primo: PrimoLinks? = null, open: (Driver) -> Unit) {
    val avatar: @Composable (Driver) -> Unit = { driver ->
        if (primo != null) primo.Avatar(driver) else PublicAvatar(driver.publicId, driver.name, driver.person)
    }
    if (drivers.any { it.laps.size > 1 }) item {
        var expanded by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.charts) + if (expanded) " ▴" else " ▾")
        }
        if (expanded) LapChart(drivers)
    }
    val comparison = drivers.filter { it.pace != null }.sortedBy { it.pace?.order }
    if (comparison.size > 1) item {
        var expanded by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.comparison) + if (expanded) " ▴" else " ▾")
        }
        if (expanded) {
            Caption(stringResource(R.string.comparison_hint))
            comparison.forEach { driver ->
                val pace = checkNotNull(driver.pace)
                val label = if (driver === personal || primo?.mine(driver) == true) driver.name + " · " + stringResource(R.string.you) else driver.name
                Spacer(Modifier.height(6.dp))
                Entry(label, lapTime(pace.median), { avatar(driver) }, {
                    val gap = if (pace.gap > 0) "+" + lapTime(pace.gap) else null
                    Caption(listOfNotNull(gap, stringResource(R.string.laps, pace.count)).joinToString(" · "))
                }) { open(driver) }
            }
        }
    }
    items(drivers) { driver ->
        val title = if (driver === personal || primo?.mine(driver) == true) driver.name + " · " + stringResource(R.string.you) else driver.name
        val openProfile = if (profile != null && driver.publicId != null) {
            { profile(driver.publicId) }
        } else primo?.open(driver)
        Entry(title, driver.best, {
            Text(driver.position, color = colors.primary, fontWeight = FontWeight.Bold,
                modifier = Modifier.widthIn(min = 32.dp))
            avatar(driver)
        }, {
            val kart = driver.kart?.let { stringResource(R.string.kart, it) }
            val count = driver.count?.let { stringResource(R.string.laps, it) }
            Caption(listOfNotNull(kart, count, driver.gap).joinToString("  ·  "))
            if (primo != null && openProfile != null && driver.laps.isNotEmpty()) {
                TextButton(openProfile) { Text(stringResource(R.string.pilot_profile)) }
            }
        }, if (driver.laps.isEmpty()) openProfile else ({ open(driver) }))
    }
}
