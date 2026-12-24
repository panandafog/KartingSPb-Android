package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SavedFinishesLink(person: String? = null) {
    val book = LocalPilots.current
    if (!book.club.usesBox) return
    val all by book.historyStore.races.collectAsState()
    val races = remember(all, person) {
        if (person == null) all else all.filter { heat -> heat.drivers.any { it.person == person } }
    }
    if (races.isEmpty() && person != null) return
    var show by remember(book, person) { mutableStateOf(false) }
    TextButton({ show = true }) { Text(stringResource(R.string.saved_finishes, races.size)) }
    if (show) DetailPage(stringResource(R.string.live_history), { show = false }) {
        var query by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf<LiveFinish?>(null) }
        val matches = remember(races, query) { races.filter { it.matches(query) } }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Caption(stringResource(R.string.live_history_hint, FinishStore.LIMIT))
            OutlinedTextField(query, { query = it }, singleLine = true,
                label = { Text(stringResource(R.string.search_finishes)) }, modifier = Modifier.fillMaxWidth())
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (matches.isEmpty()) item { Caption(stringResource(R.string.empty)) }
                items(matches) { heat ->
                    val best = heat.drivers.filter { person == null || it.person == person }
                        .mapNotNull { displayedLap(it.best) }.minOrNull()
                    Entry(heat.title.ifBlank { stringResource(R.string.race) }, best?.let(::lapTime), {}, {
                        Caption(heat.date + " · " + stringResource(R.string.drivers, heat.drivers.size))
                    }) { selected = heat }
                }
            }
        }
        selected?.let { heat -> FinishDetails(heat) { selected = null } }
    }
}

@Composable
internal fun FinishDetails(heat: LiveFinish, close: () -> Unit) {
    val book = LocalPilots.current
    var drivers by remember(book, heat) { mutableStateOf(heat.drivers) }
    var selected by remember(heat) { mutableStateOf<Int?>(null) }
    var pilot by remember(heat) { mutableStateOf<Long?>(null) }
    val open: (Long) -> Unit = { pilot = it }
    LaunchedEffect(book, heat) {
        val observed = withContext(Dispatchers.Default) { observedPace(book.club, heat.drivers) }
        drivers = observed
        drivers = book.identify(heat.summary(), observed)
    }
    DetailPage(heat.title.ifBlank { stringResource(R.string.race) }, close) {
        LazyColumn(contentPadding = PaddingValues(16.dp)) {
            item { Caption(heat.date + " · " + stringResource(R.string.observed_laps)) }
            items(heat.changes) { change ->
                Caption(change.driver + " · " + stringResource(R.string.lap) + " " + change.lap + " · " +
                    stringResource(R.string.kart, change.from) + " → " + change.to)
            }
            driverRows(drivers, profile = open, book = book, source = Provider.SAVED_LIVE) { row ->
                selected = drivers.indexOfFirst { it === row }.takeIf { it >= 0 }
            }
        }
        selected?.let { index ->
            val driver = drivers[index]
            DetailPage(driver.name, { selected = null }) { LapTable(driver, open) }
        }
        pilot?.let { id ->
            androidx.compose.ui.window.Dialog({ pilot = null }, properties = fullScreenDialogProperties) {
                PilotPanel(book.club, id) { pilot = null }
            }
        }
    }
}
