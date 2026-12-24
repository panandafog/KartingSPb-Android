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
    val store = book.historyStore
    val recent by store.races.collectAsState()
    val storageError by store.storageError.collectAsState()
    val count by key(store, person) {
        produceState<Int?>(null, recent) { value = store.count(person) }
    }
    if (person != null && (count ?: 0) == 0) return
    var show by remember(store, person) { mutableStateOf(false) }
    TextButton({ show = true }) { Text(stringResource(R.string.saved_finishes, count ?: 0)) }
    if (storageError) Caption(stringResource(R.string.live_storage_error))
    if (show) DetailPage(stringResource(R.string.live_history), { show = false }) {
        var query by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf<Long?>(null) }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Caption(stringResource(R.string.live_history_hint))
            OutlinedTextField(query, { query = it }, singleLine = true,
                label = { Text(stringResource(R.string.search_finishes)) }, modifier = Modifier.fillMaxWidth())
            key(store, person, query.trim(), recent) { FinishList(store, person, query.trim()) { selected = it } }
        }
        selected?.let { id ->
            val heat by produceState<LiveFinish?>(null, id) {
                value = store.details(id)
                if (value == null) selected = null
            }
            heat?.let { FinishDetails(it) { selected = null } }
        }
    }
}

@Composable
private fun FinishList(store: FinishStore, person: String?, query: String, open: (Long) -> Unit) {
    var rows by remember { mutableStateOf(emptyList<FinishItem>()) }
    var before by remember { mutableStateOf<Long?>(null) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(before) {
        loading = true
        if (query.isNotEmpty() && before == null) kotlinx.coroutines.delay(200)
        val page = store.browse(person, query, before)
        error = page == null
        rows = rows + page.orEmpty().take(FinishStore.PAGE)
        more = page.orEmpty().size > FinishStore.PAGE
        loading = false
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(rows, key = { it.id }) { heat ->
            Entry(heat.title.ifBlank { stringResource(R.string.race) }, heat.best?.let(::lapTime), {}, {
                Caption(heat.date + " · " + stringResource(R.string.drivers, heat.count))
            }) { open(heat.id) }
        }
        item {
            when {
                loading -> LoadingRows(2)
                error -> Caption(stringResource(R.string.failed))
                rows.isEmpty() -> Caption(stringResource(R.string.empty))
                more -> TextButton({ before = rows.last().id }) { Text(stringResource(R.string.older)) }
            }
        }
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
