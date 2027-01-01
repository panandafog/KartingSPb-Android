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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val colors @Composable get() = MaterialTheme.colorScheme

class MainActivity : ComponentActivity() {
    private val accounts by viewModels<ClubAccountHolder>()
    private val account get() = accounts.sessions.box
    private val primo get() = accounts.sessions.primo
    private val model by viewModels<RacesModel>()
    private val updates by viewModels<AppUpdates>()
    private var requestedClub by mutableStateOf<Club?>(null)
    private var requestedWidget by mutableStateOf<WidgetRequest?>(null)

    private fun handle(intent: Intent) {
        if (intent.action == RaceService.OPEN) {
            requestedWidget = null
            requestedClub = Club.entries.firstOrNull { it.key == intent.getStringExtra(RaceService.OPEN) }
        } else if (intent.action == WidgetRequest.OPEN) {
            requestedClub = null
            requestedWidget = WidgetRequest.read(this, intent)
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
                SyncClubStats(books, model.club, accounts.sessions)
                val feeds = books.mapValues { (_, owner) -> remember(owner) { ClubFeed() } }
                val monitor = remember(feeds) { RaceMonitor(feeds) }
                var pilotId by rememberSaveable(model.club) { mutableStateOf<Long?>(null) }
                var widget by remember { mutableStateOf<WidgetRequest?>(null) }
                var navigation by remember { mutableIntStateOf(0) }
                fun openLive(club: Club) {
                    widget = null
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
                LaunchedEffect(requestedWidget) {
                    val request = requestedWidget ?: return@LaunchedEffect
                    requestedWidget = null
                    openLive(request.instance.club)
                    tab = when (request.target) {
                        WidgetTarget.LIVE, WidgetTarget.DISPLAY, WidgetTarget.ENGINEER -> MainTab.LIVE
                        WidgetTarget.RANK, WidgetTarget.KARTS -> MainTab.RANKINGS
                        else -> MainTab.PROFILE
                    }
                    // A widget can be tapped while a previous drill-down is still open.
                    navigation++
                    widget = request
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
                CompositionLocalProvider(LocalPilots provides book, LocalMonitor provides monitor,
                    LocalPrimoKartRace provides { target, dismiss -> PrimoKartRace(model, primo, target, dismiss) },
                    LocalKartSettings provides raceSettings, LocalPreferBox provides raceSettings.preferBox) {
                    val live = model.club.takeIf { tab == MainTab.LIVE && pilotId == null }
                    PilotIndexing(books, raceSettings.preferBox && raceSettings.refreshPilots)
                    MonitorClubs(books, account, primo.pilot, live)
                    ObserveRace(monitor, books, primo)
                    RacePermission()
                    var dockHeight by remember { mutableIntStateOf(0) }
                    Box {
                        key(model.club, navigation) {
                            val target = account.signedIn(model.club)
                            fun personalRaces() {
                                when {
                                    target != null || (model.club == Club.PRIMO && primo.ranking != null) -> history = true
                                    book.myArchiveId != null -> pilotId = book.myArchiveId
                                    else -> tab = MainTab.PROFILE
                                }
                            }
                            val route = widget?.takeIf { it.instance.club == model.club }
                            val details = route?.target == WidgetTarget.PROGRESS || route?.target == WidgetTarget.RACE
                            ArchiveScreen(model, account, primo, tab, { tab = it; widget = null }, pilotId != null || history || details,
                                { pilotId = it }, ::personalRaces, { settings = true }, { dockHeight = it }, route) {
                                if (race != null) accountOverRace = true else tab = MainTab.PROFILE
                            }
                            if (route != null && details) {
                                WidgetDetails(route, primo, { widget = null }) { widget = null; personalRaces() }
                            } else if (route != null && tab == MainTab.LIVE) {
                                WidgetLiveAction(route, primo) { widget = null }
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
                                PilotWindow(id) { pilotId = null }
                            }
                        }
                        val racing = monitor.display != null || RaceAssistant.active != null ||
                            monitor.feeds.values.any { it.mine != null && it.board?.state != BoxPhase.FINISHED }
                        if (settings) RaceSettingsPage(this@MainActivity, raceSettings, updates, racing) { settings = false }
                        val tools = diagnostics()
                        val preview = tools?.banner
                        UpdateHost(updates, racing,
                            preview == null && !settings && !account.busy && !history && pilotId == null && race == null && dockHeight > 0 &&
                                (!raceSettings.banner || monitor.feeds.none { (club, feed) ->
                                    club != live && feed.mine != null && feed.dismissed != feed.mine
                                }),
                            Modifier.align(Alignment.BottomCenter).padding(bottom = with(LocalDensity.current) { dockHeight.toDp() }))
                        if (monitor.display == null && !settings && (raceSettings.banner || preview != null) && !account.busy) {
                            val inset = if (race == null && pilotId == null && !history) {
                                with(LocalDensity.current) { dockHeight.toDp() }
                            } else 0.dp
                            val modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = inset)
                            if (preview == null) RaceBanner(monitor, live, modifier, ::openLive)
                            else RaceBannerContent(preview, modifier, {
                                tools.dismiss()
                                openLive(it)
                            }, tools::dismiss)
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
                          mine: () -> Unit, settings: () -> Unit, onDockHeight: (Int) -> Unit,
                          widget: WidgetRequest?, profile: () -> Unit) {
    var archive by rememberSaveable { mutableStateOf(false) }
    val sources = diagnostics()?.takeIf { it.sources }
    val race = model.race
    val driver = model.driver
    val raceBook = if (model.club != Club.PRIMO) LocalPilots.current else null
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
                        openActions, Modifier.weight(1f))
                    if (tab == MainTab.LIVE && !covered) LiveActions(model.club, primo.pilot)
                    if (tab == MainTab.PROFILE && !covered && model.club.usesBox &&
                        account.club?.key == model.club.key && account.profile != null) {
                        account.transfer?.let { SignInQRMenu(model.club, it) }
                    }
                    IconButton(onClick = settings) {
                        Icon(painterResource(R.drawable.settings), stringResource(R.string.radio_menu),
                            Modifier.size(26.dp), tint = colors.onSurfaceVariant)
                    }
                } else {
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Caption("${stringResource(model.club.title)}  ·  ${race.date}  ·  ${race.time}")
                        Text(driver?.resultLabel() ?: race.name, style = MaterialTheme.typography.titleLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (race != null && driver == null) {
                    IconButton(onClick = model::reload) {
                        Icon(painterResource(R.drawable.refresh), stringResource(R.string.refresh), tint = colors.onSurfaceVariant)
                    }
                }
            }
            if (race != null || tab != MainTab.RANKINGS) HeaderDivider()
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
                                    if (model.club == Club.PRIMO && drivers.all { it.laps.isEmpty() } &&
                                        drivers.firstOrNull()?.details?.report?.unavailable != true) {
                                        item { Caption(stringResource(R.string.no_replay)) }
                                    }
                                    driverRows(drivers, profile = openPilot, primo = links, book = raceBook,
                                        source = model.club.raceSource, open = model::laps)
                                }
                                tab == MainTab.LIVE -> if (!covered) LivePanel(model.club, primo, profile)
                                tab == MainTab.PROFILE -> ClubProfile(model.club, account, primo, openPilot)
                                tab == MainTab.RANKINGS -> rankingState.SaveableStateProvider("rankings") {
                                    if (model.club == Club.PRIMO) PrimoRankings(refresh, primo, profile, covered, model.history, openRace, widget)
                                    else RankingPanel(model.club, refresh, LocalPreferBox.current, openPilot,
                                        widget?.target == WidgetTarget.KARTS, widget?.instance?.query?.period?.days ?: 14)
                                }
                                !archive -> ClubHome(model, account, refresh, homeScroll, links, mine, { archive = true }, openRace)
                                else -> Results(model.history, historyScroll, model::reload) { races ->
                                    if (sources != null) item { sources.Source(model.club.raceSource) }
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
    header: (@Composable () -> Unit)? = null,
    content: LazyListScope.(List<T>) -> Unit
) {
    // History and the archive link remain useful even if the detailed protocol is unavailable.
    if (header != null || data is Load.Ready && (data.items.isNotEmpty() || data.stale)) {
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = pagePadding(),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (data is Load.Ready && data.stale) item { CachedNotice(retry) }
            if (header != null) item { header() }
            when (data) {
                Load.Loading -> item { LoadingRows(7) }
                Load.Error -> item { RetryRow(R.string.failed, retry) }
                is Load.Ready -> if (data.items.isEmpty()) item { Caption(stringResource(R.string.empty)) }
                    else content(data.items)
            }
        }
        return
    }
    // Empty and failed results also need a scroll source for pull-to-refresh.
    val gesture = Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical)
    Box(Modifier.fillMaxSize().padding(bottom = LocalDockInset.current).then(gesture), contentAlignment = Alignment.Center) {
        when (data) {
            Load.Loading -> LoadingRows(7, inset = true)
            Load.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.failed), Modifier.padding(16.dp))
                Button(onClick = retry) { Text(stringResource(R.string.retry)) }
            }
            is Load.Ready -> Text(stringResource(R.string.empty))
        }
    }
}

@Composable
internal fun Entry(title: String, value: String?, leading: @Composable () -> Unit,
                  detail: @Composable () -> Unit, modifier: Modifier = Modifier,
                  tint: Color = Color.Unspecified, open: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.surface)
        .then(modifier)
        .then(if (open == null) Modifier else Modifier.clickable(onClick = open))
        .padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            detail()
        }
        if (value != null) Text(value, Modifier.padding(start = 8.dp), color = tint,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        if (open != null) Chevron(Modifier.padding(start = 4.dp), ChevronDirection.FORWARD)
    }
}

@Composable
internal fun Caption(value: String) {
    if (value.isNotBlank()) Text(value, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
internal fun LapTable(driver: Driver, profile: ((Long) -> Unit)? = null, primo: PrimoLinks? = null,
                      chartAvatar: (@Composable (Modifier) -> Unit)? = null) {
    if (!driver.anonymous) primo?.Resolve(driver)
    val book = LocalPilots.current
    val person = driver.profilePerson(book.ownerPerson)
    val archiveId = driver.publicId ?: person?.let { id -> book.rows.singleOrNull { it.person == id }?.id }
    var showMember by remember(book, person) { mutableStateOf(false) }
    if (showMember && profile != null && person != null) {
        PilotWindow(PilotRow(null, person, driver.name)) { showMember = false }
    }
    val paceColors = remember(driver.laps) {
        PaceColors(driver.laps.filter { it.pace && it.milliseconds > 0 }.map { it.milliseconds })
    }
    val sectorColors = remember(driver.laps) {
        val clean = driver.laps.filter { it.pace || it.details.sectorOnly }
        List(driver.laps.maxOfOrNull { it.sectors.size } ?: 0) { i ->
            PaceColors(clean.mapNotNull { it.sectors.getOrNull(i)?.takeIf { ms -> ms > 0 } })
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                driver.kart?.let { KartLink(it) }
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
        if (profile != null && (archiveId != null || person != null)) item {
            Entry(stringResource(R.string.pilot_profile), null, {
                DriverAvatar(driver, Modifier.padding(end = 12.dp).size(36.dp))
            }, { Caption(driver.name) }) { if (archiveId != null) profile(archiveId) else showMember = true }
        }
        driverFacts(driver)
        if (canChart(driver)) item {
            Text(stringResource(R.string.chart_single), style = MaterialTheme.typography.titleMedium)
            LapChart(listOf(driver)) { _, modifier ->
                when {
                    driver.anonymous -> Icon(painterResource(R.drawable.ic_karting), null, modifier, tint = colors.onSurfaceVariant)
                    chartAvatar != null -> chartAvatar(modifier)
                    primo != null -> primo.Avatar(driver, modifier)
                    else -> DriverAvatar(driver, modifier)
                }
            }
        }
        if (driver.laps.isNotEmpty()) item {
            LapRow(stringResource(R.string.lap), stringResource(R.string.position),
                stringResource(R.string.time), stringResource(R.string.average), colors.onSurfaceVariant)
        }
        items(driver.laps) { lap ->
            val color = if (lap.pace) paceColors[lap.milliseconds] else colors.onSurfaceVariant
            val label = when {
                lap.number > 0 -> lap.number.toString()
                lap.details.start -> stringResource(R.string.report_start)
                else -> stringResource(R.string.report_split)
            }
            LapRow(label, lap.position ?: "–", lap.time + if (!lap.pace && lap.milliseconds > 0) "*" else "",
                lap.average ?: "–", color)
            lapNotes(lap).takeIf { it.isNotBlank() }?.let { Caption(it) }
            if (lap.sectors.any { (it ?: 0) > 0 }) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    lap.sectors.forEachIndexed { index, ms ->
                        if (ms != null && ms > 0) {
                            Text("S" + (index + 1) + " · " + lapTime(ms), style = MaterialTheme.typography.bodySmall,
                                color = if (lap.pace || lap.details.sectorOnly) sectorColors[index][ms] else colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (driver.laps.any { !it.pace && it.milliseconds > 0 }) item { Caption(stringResource(R.string.omitted)) }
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
