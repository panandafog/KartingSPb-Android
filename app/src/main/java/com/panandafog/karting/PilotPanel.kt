package com.panandafog.karting

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

@Composable
internal fun PilotPanel(club: Club, id: Long, exit: () -> Unit) {
    val book = LocalPilots.current
    var protocol by remember { mutableStateOf<Load<Driver>>(Load.Loading) }
    var race by remember { mutableStateOf<PilotHeat?>(null) }
    var driver by remember { mutableStateOf<Driver?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    val historyScroll = rememberLazyListState()
    val rosterScroll = rememberLazyListState()
    val profile = cachedList(PublicSnapshots.profiles, club to id, refresh) {
        listOf(PublicTiming.profile(club, id))
    }
    LaunchedEffect(profile, book) {
        val value = (profile as? Load.Ready)?.items?.firstOrNull() ?: return@LaunchedEffect
        book.observe(id, value)
        if (book.signedIn) book.load()
    }
    LaunchedEffect(race, retry) {
        val selected = race ?: return@LaunchedEffect
        // Profile heat IDs always refer to the public archive, even for Drive.
        val loaded = read { Archive.results(club, selected.id, publicCatalog = true) }
        protocol = loaded
        if (loaded is Load.Ready && book.signedIn) book.observe(selected.id, selected.timestamp, loaded.items)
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
                    Caption(stringResource(R.string.public_archive) + " · " + stringResource(club.title))
                    Text(driver?.name ?: race?.name ?: stringResource(R.string.pilot_profile),
                        style = MaterialTheme.typography.titleLarge)
                    race?.let { Caption(it.date) }
                }
            }
            HeaderDivider()
            val person = driver
            when {
                person != null -> LapTable(person)
                race != null -> Results(protocol, rosterScroll, { retry++ }) { items ->
                    driverRows(items) { driver = it }
                }
                else -> Results(profile, historyScroll, { refresh++ }) { data ->
                    val pilot = data.single()
                    item {
                        PilotSummary(book.rows.firstOrNull { it.id == id } ?: PilotRow(id, null, pilot.name))
                        val races = pilot.races?.let { stringResource(R.string.race_count, it) }
                        val laps = pilot.laps?.let { stringResource(R.string.laps, it) }
                        Caption(listOfNotNull(races, laps).joinToString("  ·  "))
                        Spacer(Modifier.height(16.dp))
                        ProgressCard(club, remember(pilot) { pilot.heats.map(::ProgressRun) }, pilot.races)
                        Spacer(Modifier.height(16.dp))
                        Text(stringResource(R.string.races), style = MaterialTheme.typography.titleMedium)
                        if (pilot.heats.isEmpty()) Caption(stringResource(R.string.empty))
                    }
                    val colors = PaceColors(pilot.heats.mapNotNull { displayedLap(it.best) })
                    items(pilot.heats, key = { it.id }) { row ->
                        Entry(row.name.ifBlank { stringResource(R.string.race) }, row.best, {}, {
                            Caption(listOfNotNull(row.date, row.kart?.let { stringResource(R.string.kart, it) }).joinToString(" · "))
                        }, colors[row.best]) {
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
