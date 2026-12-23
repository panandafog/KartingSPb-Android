package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

@Composable
internal fun PrimoRaceScreen(account: PrimoAccount, heat: PrimoHeat, close: () -> Unit) {
    val owner = account.ranking?.value("memberID")
    var retry by remember { mutableIntStateOf(0) }
    var standings by remember { mutableStateOf<List<PrimoStanding>?>(null) }
    var roster by remember { mutableStateOf<List<PrimoParticipant>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<PrimoParticipant?>(null) }
    var linked by remember { mutableStateOf<PrimoStanding?>(null) }
    var analysis by remember { mutableStateOf<RaceAnalysis?>(null) }
    val results = remember { mutableStateMapOf<Int, Driver?>() }
    val errors = remember { mutableStateMapOf<Int, Boolean>() }
    val available = roster.orEmpty().filter { it.available }
    val mine = available.singleOrNull { it.member != null && it.member == owner }
    LaunchedEffect(heat.id, retry) {
        failed = false
        if (standings == null) {
            try {
                standings = account.standings(heat.id)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        }
        if (roster == null) {
            try {
                roster = account.roster(heat.id)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        }
    }

    // Only fetch the current driver until another row or the comparison is requested.
    LaunchedEffect(roster, selected, analysis, retry) {
        val pending = listOfNotNull(selected, mine) + if (analysis != null) available else emptyList()
        for (pilot in pending.distinctBy { it.id }) {
            if (pilot.id in results || pilot.id in errors) continue
            try {
                results[pilot.id] = account.laps(heat.id, pilot)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { errors[pilot.id] = true }
        }
    }
    fun reload() {
        errors.clear()
        retry++
    }

    DetailPage(heat.name, close) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Caption(listOfNotNull(heat.date, heat.track, heat.kart).joinToString(" · "))
                if (failed) PrimoRetry(::reload)
                else if (roster == null && standings.isNullOrEmpty()) LoadingRows()
            }
            val rows = standings.orEmpty()
            val mobile = roster.orEmpty()
            val colors = PaceColors((mobile.map { it.best } + rows.map { it.best }).mapNotNull(::displayedLap))
            val podium = podiumOrder(mobile) { it.rank }
            val webPodium = podiumOrder(rows) { it.rank }
            if (podium.isNotEmpty()) item {
                RacePodium(podium, colors, PrimoParticipant::name, PrimoParticipant::best, { pilot ->
                    if (pilot.available) ({ selected = pilot }) else null
                }) { pilot, modifier -> PrimoAvatar(account.directory, pilot.member, pilot.name, modifier) }
            } else if (webPodium.isNotEmpty()) item {
                RacePodium(webPodium, colors, PrimoStanding::name, PrimoStanding::best, { row ->
                    if (row.link != null) ({ linked = row }) else null
                }) { row, modifier -> PrimoAvatar(account.directory, row.link, row.name, modifier) }
            }
            if (available.size > 1) {
                item { AnalysisLink(RaceAnalysis.CHARTS) { analysis = RaceAnalysis.CHARTS } }
                item { AnalysisLink(RaceAnalysis.PACE) { analysis = RaceAnalysis.PACE } }
            }
            if (mobile.isEmpty() && rows.isEmpty() && roster != null) item { Caption(stringResource(R.string.empty)) }
            items(mobile, key = { it.id }) { pilot ->
                val web = rows.singleOrNull { pilot.member != null && it.link == pilot.member }
                val loaded = results[pilot.id]
                val title = if (pilot.member != null && pilot.member == owner)
                    pilot.name + " · " + stringResource(R.string.you) else pilot.name
                Entry(title, pilot.best ?: web?.best, {
                    Text(pilot.rank ?: "–", Modifier.widthIn(min = 32.dp), color = MaterialTheme.colorScheme.primary)
                    PrimoAvatar(account.directory, pilot.member, pilot.name)
                }, {
                    val kart = web?.kart?.let { stringResource(R.string.kart, it) }
                    val laps = loaded?.let { stringResource(R.string.laps, it.laps.size) }
                    Caption(listOfNotNull(kart, laps).joinToString(" · "))
                    if (!pilot.available || (pilot.id in results && loaded == null)) Caption(stringResource(R.string.primo_unavailable))
                    if (web != null) TextButton({ linked = web }) { Text(stringResource(R.string.pilot_profile)) }
                }, colors[pilot.best ?: web?.best], if (pilot.available) ({ selected = pilot }) else null)
            }
            // Keep the full web classification when the mobile roster cannot be linked reliably.
            if (rows.any { row -> row.link == null || mobile.none { it.member == row.link } }) {
                item { Text("Apex Timing", style = MaterialTheme.typography.titleMedium) }
                items(rows) { row ->
                    val label = if (row.mine) row.name + " · " + stringResource(R.string.you) else row.name
                    Entry(label, row.best, {
                        Text(row.rank.orEmpty(), Modifier.widthIn(min = 32.dp))
                        PrimoAvatar(account.directory, row.link, row.name)
                    },
                        { row.kart?.let { Caption(stringResource(R.string.kart, it)) } },
                        colors[row.best], if (row.link != null) ({ linked = row }) else null)
                }
            }
        }
    }
    analysis?.let { page ->
        DetailPage(stringResource(page.title), { analysis = null }) {
            val drivers = available.mapNotNull { results[it.id] }
            val loading = available.any { it.id !in results && it.id !in errors }
            fun participant(driver: Driver) = available.singleOrNull { results[it.id] === driver }
            val avatar: @Composable (Driver, Modifier) -> Unit = { driver, modifier ->
                PrimoAvatar(account.directory, participant(driver)?.member, driver.name, modifier)
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Caption(stringResource(R.string.primo_laps_loaded, drivers.size, available.size))
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (errors.isNotEmpty()) PrimoRetry(::reload)
            }
            when (page) {
                RaceAnalysis.CHARTS -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    if (drivers.isNotEmpty()) PrimoCharts(drivers, avatar)
                    else if (!loading) Caption(stringResource(R.string.primo_unavailable))
                }
                RaceAnalysis.PACE -> {
                    val byPace = drivers.filter { it.pace != null }.sortedBy { it.pace?.median }
                    if (byPace.size > 1) PaceList(byPace, { participant(it) === mine }, avatar) {
                        selected = participant(it)
                        analysis = null
                    } else if (!loading) Text(stringResource(R.string.comparison_hint), Modifier.padding(16.dp))
                }
            }
        }
    }
    selected?.let { pilot ->
        DetailPage(pilot.name, { selected = null }) {
            val result = results[pilot.id]
            when {
                result != null -> LapTable(result.copy(kart = standings?.singleOrNull {
                    pilot.member != null && it.link == pilot.member
                }?.kart))
                pilot.id in errors -> PrimoRetry(::reload)
                pilot.id in results -> Text(stringResource(R.string.primo_unavailable), Modifier.padding(16.dp))
                else -> LoadingRows()
            }
        }
    }
    linked?.let { row ->
        DetailPage(row.name, { linked = null }) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) { PrimoProfile(account, requireNotNull(row.link), row.name) }
        }
    }
}

@Composable
private fun PrimoCharts(drivers: List<Driver>, avatar: @Composable (Driver, Modifier) -> Unit) {
    var sector by remember { mutableIntStateOf(-1) }
    val sectors = (0..4).filter { index -> drivers.any { d -> d.laps.any { it.sectors.getOrNull(index) != null } } }
    if (sectors.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(sector == -1, { sector = -1 }, { Text(stringResource(R.string.lap)) })
        for (i in sectors) FilterChip(sector == i, { sector = i }, { Text("S" + (i + 1)) })
    }
    val lines = if (sector == -1) drivers else drivers.map { driver ->
        driver.copy(laps = driver.laps.mapNotNull { lap ->
            lap.sectors.getOrNull(sector)?.let { ms -> lap.copy(milliseconds = ms, time = lapTime(ms)) }
        })
    }
    key(sector, drivers.size) {
        if (lines.any { d -> d.laps.any { it.milliseconds > 0 } }) {
            LapChart(lines) { index, modifier -> avatar(drivers[index], modifier) }
        } else Caption(stringResource(R.string.primo_unavailable))
    }
}
