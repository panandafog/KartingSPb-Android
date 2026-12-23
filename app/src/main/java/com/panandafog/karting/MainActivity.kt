package com.panandafog.karting

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.rememberScrollableState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val leaderLap = Regex("Lap +([0-9]+)", RegexOption.IGNORE_CASE)
private val lapsBehind = Regex("[+]?([0-9]+) +Laps?", RegexOption.IGNORE_CASE)

@Composable
private fun resultGapLabel(raw: String, hasLapCount: Boolean): String? {
    val gap = raw.trim()
    val lap = leaderLap.matchEntire(gap)?.groupValues?.get(1)
    // Primo puts the leader's current lap in the gap column, one ahead of completed laps.
    if (lap != null) return if (hasLapCount) null else stringResource(R.string.lap) + "\u00a0" + lap
    val behind = lapsBehind.matchEntire(gap)?.groupValues?.get(1)?.toIntOrNull() ?: return raw
    return pluralStringResource(R.plurals.gap_laps, behind, behind).replace(' ', '\u00a0')
}

private val colors @Composable get() = MaterialTheme.colorScheme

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
        val raceSettings = RaceSettings(getSharedPreferences("raceSettings", MODE_PRIVATE), LiveHub::chooseSource)
        LiveHub.init(applicationContext, raceSettings.preferBox)
        RaceAssistant.init(application)
        if (savedInstanceState == null) handle(intent)
        // The graphite app theme is dark even when Android uses light mode.
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            KartingTheme {
                var tab by rememberSaveable { mutableStateOf(MainTab.CLUB) }
                var history by rememberSaveable(model.club) { mutableStateOf(false) }
                var settings by rememberSaveable { mutableStateOf(false) }
                var accountOverRace by remember(model.club) { mutableStateOf(false) }
                // Signing in at another club must not restart an ongoing race or its voice cues.
                val books = Club.entries.associateWith { club ->
                    remember(club, account.sessionScope(club)) { PilotBook(applicationContext, club, account) }
                }
                val book = books.getValue(model.club)
                val feeds = books.mapValues { (_, owner) -> remember(owner) { ClubFeed() } }
                val monitor = remember(feeds) { RaceMonitor(feeds) }
                var pilotId by rememberSaveable(model.club) { mutableStateOf<Long?>(null) }
                fun openLive(club: Club) {
                    settings = false
                    monitor.display = null
                    accountOverRace = false
                    history = false
                    pilotId = null
                    model.openLive(club)
                    tab = MainTab.LIVE
                }
                LaunchedEffect(requestedClub) {
                    requestedClub?.let(::openLive)
                    requestedClub = null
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
                    val live = model.club.takeIf { tab == MainTab.LIVE && pilotId == null }
                    MonitorClubs(books, account, primo.pilot, live)
                    ObserveRace(monitor, books, primo)
                    RacePermission()
                    var dockHeight by remember { mutableIntStateOf(0) }
                    Box {
                        key(model.club) {
                            val target = account.signedIn(model.club)
                            fun personalRaces() {
                                when {
                                    target != null || (model.club == Club.PRIMO && primo.ranking != null) -> history = true
                                    book.myArchiveId != null -> pilotId = book.myArchiveId
                                    else -> tab = MainTab.PROFILE
                                }
                            }
                            ArchiveScreen(model, account, primo, tab, { tab = it }, pilotId != null || history,
                                { pilotId = it }, ::personalRaces, { settings = true }, { dockHeight = it }) {
                                if (race != null) accountOverRace = true else tab = MainTab.PROFILE
                            }
                            if (accountOverRace && race != null) {
                                DetailPage(stringResource(R.string.profile), { accountOverRace = false }) { PrimoScreen(primo) }
                            }
                            if (history) {
                                val close = { history = false }
                                when {
                                    target != null -> PersonalPanel(account, target, close)
                                    model.club == Club.PRIMO && primo.ranking != null -> PrimoMyRaces(primo, close)
                                    else -> LaunchedEffect(Unit) { close(); tab = MainTab.PROFILE }
                                }
                            }
                            pilotId?.let { id ->
                                PilotPanel(model.club, id) { pilotId = null }
                            }
                        }
                        if (settings) RaceSettingsPage(this@MainActivity, raceSettings) { settings = false }
                        if (monitor.display == null && !settings && raceSettings.banner && !account.busy) {
                            val inset = if (race == null && pilotId == null && !history) {
                                with(LocalDensity.current) { dockHeight.toDp() }
                            } else 0.dp
                            RaceBanner(monitor, live, Modifier.align(Alignment.BottomCenter).padding(bottom = inset), ::openLive)
                        }
                        monitor.display?.let {
                            DriverDisplay(this@MainActivity, raceSettings, it, monitor.feeds.getValue(it.club)) {
                                monitor.display = null
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveScreen(model: RacesModel, account: BoxAccount, primo: PrimoAccount, tab: MainTab,
                          select: (MainTab) -> Unit, covered: Boolean, openPilot: (Long) -> Unit,
                          mine: () -> Unit, settings: () -> Unit, onDockHeight: (Int) -> Unit, profile: () -> Unit) {
    var archive by rememberSaveable { mutableStateOf(false) }
    val race = model.race
    val driver = model.driver
    val rankingState = rememberSaveableStateHolder()
    val links = if (model.club == Club.PRIMO && (tab == MainTab.CLUB || race != null))
        primoArchiveLinks(model, primo, profile) else null
    val homeScroll = rememberLazyListState()
    val historyScroll = rememberLazyListState()
    val resultScroll = rememberLazyListState()
    val openRace: (Race) -> Unit = {
        resultScroll.requestScrollToItem(0)
        model.open(it)
    }
    val inArchive = tab == MainTab.CLUB && archive
    if (tab == MainTab.CLUB) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refreshIfNeeded() }
    }
    val back: () -> Unit = {
        when {
            race != null -> model.back()
            inArchive -> archive = false
            else -> select(MainTab.CLUB)
        }
    }
    BackHandler(enabled = race != null || inArchive || tab != MainTab.CLUB, onBack = back)
    Surface(color = colors.background, contentColor = colors.onBackground) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            var actions by remember(tab, race) { mutableStateOf(false) }
            val openActions = { actions = true }
            if (actions && race == null) {
                ClubPicker(model.club, !account.busy, { actions = false }) {
                    account.close()
                    model.select(it)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (race != null || inArchive) {
                    FilledTonalIconButton(onClick = back) {
                        Icon(painterResource(R.drawable.back), stringResource(R.string.back))
                    }
                }
                if (race == null) {
                    ClubHeading(model.club, if (inArchive) R.string.full_archive else tab.label,
                        openActions, Modifier.weight(1f), showFlag = tab != MainTab.PROFILE)
                    if (tab == MainTab.PROFILE) {
                        IconButton(onClick = settings) {
                            Icon(painterResource(R.drawable.settings), stringResource(R.string.radio_menu), tint = colors.primary)
                        }
                    }
                } else {
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Caption("${stringResource(model.club.title)}  ·  ${race.date}  ·  ${race.time}")
                        Text(driver?.name ?: race.name, style = MaterialTheme.typography.titleLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (race != null && driver == null) {
                    IconButton(onClick = model::reload) {
                        Icon(painterResource(R.drawable.refresh), stringResource(R.string.refresh), tint = colors.primary)
                    }
                }
            }
            HeaderDivider()
            if (race == null && (tab == MainTab.LIVE || tab == MainTab.RANKINGS)) {
                Spacer(Modifier.height(10.dp))
            }
            Scaffold(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentWindowInsets = WindowInsets(0),
                bottomBar = {
                    if (race == null) {
                        ClubDock(tab, {
                            if (it == MainTab.CLUB) archive = false
                            select(it)
                        }, Modifier.onSizeChanged { onDockHeight(it.height) })
                    }
                }
            ) { padding ->
                CompositionLocalProvider(LocalDockInset provides padding.calculateBottomPadding()) {
                    key(tab, inArchive, race?.id) {
                        RefreshablePage(
                            enabled = race == null && tab != MainTab.PROFILE && !covered,
                            reload = {
                                when (tab) {
                                    MainTab.CLUB -> model.refreshHistory()
                                    MainTab.LIVE -> LiveHub.reconnect(model.club)
                                    MainTab.RANKINGS -> if (model.club == Club.PRIMO) model.refreshHistory()
                                    MainTab.PROFILE -> Unit
                                }
                            }
                        ) { refresh ->
                            when {
                                driver != null -> LapTable(driver, openPilot, links)
                                race != null -> Results(model.results, resultScroll, model::reload) { drivers ->
                                    if (model.club == Club.PRIMO && drivers.all { it.laps.isEmpty() }) {
                                        item { Caption(stringResource(R.string.no_replay)) }
                                    }
                                    driverRows(drivers, profile = openPilot, primo = links, open = model::laps)
                                }
                                tab == MainTab.LIVE -> if (!covered) LivePanel(model.club, primo, profile, openPilot)
                                tab == MainTab.PROFILE -> ClubProfile(model.club, account, primo, openPilot)
                                tab == MainTab.RANKINGS -> rankingState.SaveableStateProvider("rankings") {
                                    if (model.club == Club.PRIMO) PrimoRankings(refresh, primo, profile, covered, model.history, openRace)
                                    else RankingPanel(model.club, refresh, openPilot)
                                }
                                !archive -> ClubHome(model, account, refresh, homeScroll, links, mine, { archive = true }, openRace)
                                else -> Results(model.history, historyScroll, model::reload) { races ->
                                    races.groupBy { it.date }.forEach { (day, rows) ->
                                        item { Text(day, Modifier.padding(top = 12.dp, bottom = 4.dp), color = colors.primary) }
                                        items(rows, key = { it.id }) { row -> RaceEntry(row, links, false, openRace) }
                                    }
                                    if (model.next != null) item {
                                        TextButton(onClick = model::older, enabled = !model.loadingMore, modifier = Modifier.fillMaxWidth()) {
                                            if (model.loadingMore) KartingLoader(Modifier.size(24.dp))
                                            else Text(stringResource(if (model.moreFailed) R.string.retry else R.string.older))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun <T> Results(
    data: Load<T>, scroll: LazyListState, retry: () -> Unit,
    content: LazyListScope.(List<T>) -> Unit
) {
    val hasList = data is Load.Ready && (data.items.isNotEmpty() || data.stale)
    val inset = if (hasList) 0.dp else LocalDockInset.current
    // Empty and failed results also need a scroll source for pull-to-refresh.
    val gesture = if (hasList) Modifier else Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical)
    Box(Modifier.fillMaxSize().padding(bottom = inset).then(gesture), contentAlignment = Alignment.Center) {
        when (data) {
            Load.Loading -> LoadingRows(7, inset = true)
            Load.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.failed), Modifier.padding(16.dp))
                Button(onClick = retry) { Text(stringResource(R.string.retry)) }
            }
            is Load.Ready -> if (data.items.isEmpty() && !data.stale) {
                Text(stringResource(R.string.empty))
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = pagePadding(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (data.stale) item { CachedNotice(retry) }
                    if (data.items.isEmpty()) item { Caption(stringResource(R.string.empty)) }
                    else content(data.items)
                }
            }
        }
    }
}

@Composable
internal fun Entry(title: String, value: String?, leading: @Composable () -> Unit,
                  detail: @Composable () -> Unit, tint: Color = Color.Unspecified, open: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.surface)
        .then(if (open == null) Modifier else Modifier.clickable(onClick = open))
        .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            detail()
        }
        if (value != null) Text(value, Modifier.padding(start = 8.dp), color = tint,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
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
    val paceColors = remember(driver.laps) {
        PaceColors(driver.laps.filter { it.pace && it.milliseconds > 0 }.map { it.milliseconds })
    }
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
            item { Entry(stringResource(R.string.pilot_profile), null, { primo.Avatar(driver) }, { Caption(driver.name) }, open = show) }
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
                else -> paceColors[lap.milliseconds]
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
    val bestColors = PaceColors(drivers.mapNotNull { displayedLap(it.best) })
    val comparison = drivers.filter { it.pace != null }.sortedBy { it.pace?.order }
    val medianColors = PaceColors(comparison.mapNotNull { it.pace?.median })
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
                }, medianColors[pace.median]) { open(driver) }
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
            Caption(listOfNotNull(kart, count, driver.gap?.let { resultGapLabel(it, count != null) }).joinToString("  ·  "))
            if (primo != null && openProfile != null && driver.laps.isNotEmpty()) {
                TextButton(openProfile) { Text(stringResource(R.string.pilot_profile)) }
            }
        }, bestColors[driver.best], if (driver.laps.isEmpty()) openProfile else ({ open(driver) }))
    }
}
