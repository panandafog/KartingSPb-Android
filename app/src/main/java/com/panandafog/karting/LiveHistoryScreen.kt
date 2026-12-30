package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun SavedFinishesLink(person: String? = null) {
    val book = LocalPilots.current
    if (!book.club.usesBox) return
    val store = book.historyStore
    var show by remember(book, person) { mutableStateOf(false) }
    if (person == null) {
        TextButton({ show = true }) { Text(stringResource(R.string.protocol_search)) }
    } else {
        val recent by store.races.collectAsState()
        val count by key(store, person) {
            produceState<Int?>(null, recent) { value = store.count(person) }
        }
        if ((count ?: 0) > 0) TextButton({ show = true }) {
            Text(stringResource(R.string.saved_finishes, count ?: 0))
        }
    }
    val storageError by store.storageError.collectAsState()
    if (storageError) Caption(stringResource(R.string.live_storage_error))
    if (show) ProtocolSearchPage("", person) { show = false }
}

@Composable
internal fun ProtocolSearchPage(initial: String, person: String?, close: () -> Unit) {
    val book = LocalPilots.current
    val store = book.historyStore
    val recent by store.races.collectAsState()
    val combined = person == null
    val title = stringResource(if (combined) R.string.protocol_title else R.string.live_history)
    DetailPage(title, close) {
        var query by rememberSaveable(book, initial, person) { mutableStateOf(initial) }
        var selected by remember(book) { mutableStateOf<Long?>(null) }
        var unavailable by remember(book) { mutableStateOf(false) }
        var race by remember(book) { mutableStateOf<PersonalRace?>(null) }
        var retry by remember(book) { mutableIntStateOf(0) }
        val index = if (combined && book.signedIn) rememberProtocolIndex(book, retry) else null
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(query, { query = it }, singleLine = true,
                label = { Text(stringResource(R.string.search_finishes)) }, modifier = Modifier.fillMaxWidth())
            if (unavailable) Caption(stringResource(R.string.protocol_open_failed))
            key(store, person, query.trim(), recent) {
                FinishList(store, person, query.trim(), index, { retry++ }, {
                    unavailable = false
                    selected = it
                }, { race = it })
            }
        }
        selected?.let { id ->
            val heat by produceState<LiveFinish?>(null, id) {
                value = store.details(id)
                if (value == null) {
                    selected = null
                    unavailable = true
                }
            }
            heat?.let { FinishDetails(it) { selected = null } }
        }
        val target = book.target
        val current = race
        if (target != null && current != null) {
            val back = { race = null }
            Dialog(back, properties = fullScreenDialogProperties) { PersonalPanel(book.account, target, back, current) }
        }
    }
}

@Composable
internal fun FinishList(store: FinishStore, person: String?, query: String, protocols: ProtocolIndex?,
                       retry: () -> Unit, open: (Long) -> Unit, openPersonal: (PersonalRace) -> Unit) {
    var rows by remember { mutableStateOf(emptyList<FinishItem>()) }
    var before by remember { mutableStateOf<Long?>(null) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(before, attempt) {
        loading = true
        if (query.isNotEmpty() && before == null) delay(150)
        val page = store.browse(person, query, before)
        error = page == null
        rows = rows + page.orEmpty().take(FinishStore.PAGE)
        more = page.orEmpty().size > FinishStore.PAGE
        loading = false
    }
    // Keep previously indexed rows visible while a new batch arrives. The parent
    // keys this list by query so results from a different search never leak through.
    val filtered by produceState<List<ProtocolMatch>?>(null, protocols, query) {
        value = withContext(Dispatchers.Default) { protocols?.matches(query).orEmpty() }
    }
    val matches = filtered.orEmpty()
    val colors = remember(matches) { PaceColors(matches.mapNotNull { displayedLap(it.race.best) }) }
    val visible = if (protocols != null && !expanded) rows.take(4) else rows
    LazyColumn(state = rememberLazyListState(), contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            if (person == null) Text(stringResource(R.string.live_history), style = MaterialTheme.typography.titleMedium)
            Caption(stringResource(R.string.live_history_hint))
        }
        items(visible, key = { it.id }) { heat ->
            Entry(heat.title.ifBlank { stringResource(R.string.race) }, heat.best?.let(::lapTime), {}, {
                Caption(heat.date + " · " + stringResource(R.string.drivers, heat.count))
                MatchedNames(heat.matched)
            }) { open(heat.id) }
        }
        item {
            when {
                loading -> LoadingRows(2)
                error -> TextButton({ attempt++ }) { Text(stringResource(R.string.retry)) }
                rows.isEmpty() -> Caption(stringResource(R.string.empty))
                visible.size < rows.size -> TextButton({ expanded = true }) { Text(stringResource(R.string.protocol_more)) }
                more -> TextButton({ before = rows.last().id }) { Text(stringResource(R.string.older)) }
            }
        }
        if (person == null) {
            item {
                Text(stringResource(R.string.protocol_mine), Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.titleMedium)
                when {
                    protocols == null -> Caption(stringResource(R.string.protocol_login))
                    protocols.loading && protocols.races.isEmpty() -> LoadingRows(2)
                    protocols.loading || filtered == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    protocols.historyError || protocols.missingRosters > 0 -> {
                        Caption(if (protocols.historyError) stringResource(R.string.failed)
                            else stringResource(R.string.protocol_partial, protocols.missingRosters))
                        TextButton(retry) { Text(stringResource(R.string.retry)) }
                    }
                    matches.isEmpty() -> Caption(stringResource(R.string.empty))
                }
            }
            items(matches, key = { "race:" + it.race.id }) { match ->
                val row = match.race
                Entry(row.name ?: stringResource(R.string.race), row.best, {}, {
                    Caption(listOfNotNull(row.date, row.position?.let { "P$it" }).joinToString(" · "))
                    MatchedNames(match.names)
                }, tint = colors[row.best]) { openPersonal(row) }
            }
        }
    }
}

@Composable
private fun MatchedNames(names: List<String>) {
    if (names.isNotEmpty()) Caption(names.take(3).joinToString(" · ") +
        if (names.size > 3) " +${names.size - 3}" else "")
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
        val summary = heat.summary()
        drivers = book.identify(summary, observed)
        book.verifyProtocol(summary, drivers)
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
        pilot?.let { id -> PilotWindow(id) { pilot = null } }
    }
}
