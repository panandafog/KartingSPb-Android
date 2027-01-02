package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun PilotLinkControls(row: PilotRow) {
    val book = LocalPilots.current
    if (!book.club.usesBox) return
    val scope = rememberCoroutineScope()
    var picker by remember(book, row.key) { mutableStateOf(false) }
    var removing by remember(book, row.key) { mutableStateOf(false) }
    if (row.id != null && row.person != null) {
        TextButton({ removing = true }) { Text(stringResource(R.string.pilot_unlink)) }
        if (removing) ConfirmationSheet(
            title = R.string.pilot_unlink,
            message = stringResource(R.string.pilot_unlink_note, row.person, row.id.toString()),
            action = R.string.pilot_unlink, dismiss = { removing = false }
        ) {
            removing = false
            scope.launch { book.unlink(row) }
        }
    } else if (row.person != null || (row.id != null && row.withArchiveName(null).name.isNotBlank())) {
        val label = if (row.id == null) R.string.pilot_link_public else R.string.pilot_link_box
        TextButton({ picker = true }) { Text(stringResource(label)) }
        if (picker) DetailPage(stringResource(label), { picker = false }) {
            LinkPicker(row) { picker = false }
        }
    }
}

@Composable
private fun LinkPicker(row: PilotRow, close: () -> Unit) {
    val book = LocalPilots.current
    val scope = rememberCoroutineScope()
    val wantArchive = row.id == null
    var query by remember { mutableStateOf("") }
    var matches by remember(book, query) { mutableStateOf<List<PilotRow>?>(null) }
    var preview by remember(book) { mutableStateOf<Long?>(null) }
    var pending by remember { mutableStateOf<PilotRow?>(null) }
    var conflict by remember { mutableStateOf(false) }
    LaunchedEffect(book) {
        book.load()
        if (wantArchive) book.rosters.restore(book::includeArchive) else book.loadDirectory()
    }
    LaunchedEffect(book.rows, query, book.rosters.names) {
        if (query.isNotBlank()) delay(120)
        matches = book.search(book.rows.filter {
            if (wantArchive) it.id != null && it.person == null else it.person != null && it.id == null
        }, query)
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(row.name, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(query, { query = it }, singleLine = true,
            label = { Text(stringResource(R.string.find_pilot)) }, modifier = Modifier.fillMaxWidth())
        if (conflict) Caption(stringResource(R.string.link_conflict))
        LazyColumn {
            if (wantArchive && matches != null) pilotSearchActions(book, query, matches.orEmpty(), { preview = it.id })
            directoryTools(book, scope, wantArchive && (query.isNotBlank() || book.rosters.loading), !wantArchive)
            items(matches.orEmpty(), key = { it.key }) { candidate ->
                Entry(candidate.name, null, { PilotAvatar(candidate) }, {
                    Caption(candidate.id?.let { "#$it" } ?: stringResource(R.string.pilot_club_number, candidate.person.orEmpty()))
                }) { pending = candidate }
            }
            if (book.loading) item { LoadingRows(2) }
            else {
                if (matches?.isEmpty() == true && !book.rosters.loading && !book.directoryRankings.loading &&
                    (!wantArchive || archivePilotId(query) == null)) {
                    item { Caption(stringResource(R.string.empty)) }
                }
                if (wantArchive && query.isBlank() && book.next != null) item {
                    TextButton({ scope.launch { book.load(older = true) } }) { Text(stringResource(R.string.older_pilots)) }
                }
                if (book.unavailable.isNotEmpty()) item {
                    TextButton({ scope.launch { book.load(refresh = true) } }) { Text(stringResource(R.string.retry)) }
                }
            }
        }
    }
    preview?.let { id -> PilotWindow(id) { preview = null } }
    pending?.let { candidate ->
        val archive = if (wantArchive) candidate else row
        val member = if (wantArchive) row else candidate
        ConfirmationSheet(
            title = R.string.pilot_link,
            message = stringResource(R.string.link_confirm, archive.name, archive.id.toString(),
                member.name, member.person.orEmpty()),
            action = R.string.pilot_link, dismiss = { pending = null }
        ) {
            pending = null
            scope.launch { if (book.link(archive, member)) close() else conflict = true }
        }
    }
}

@Composable
internal fun OlderPilotLookup(id: Long, profile: PilotProfile) {
    val book = LocalPilots.current
    if (!book.signedIn || profile.heats.none { it.timestamp != null } ||
        book.rows.any { it.id == id && it.person != null }) return
    var busy by remember(id) { mutableStateOf(false) }
    var attempted by remember(id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    else {
        TextButton({
            busy = true
            scope.launch {
                try { book.lookupOlder(profile, id) }
                finally { busy = false; attempted = true }
            }
        }) { Text(stringResource(R.string.pilot_lookup)) }
        if (attempted) Caption(stringResource(R.string.pilot_lookup_missing))
    }
}
