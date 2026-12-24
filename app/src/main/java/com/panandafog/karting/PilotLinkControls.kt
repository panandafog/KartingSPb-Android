package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun MemberDialog(member: PilotRow, open: (Long) -> Unit, close: () -> Unit) {
    val book = LocalPilots.current
    val current = book.rows.firstOrNull { it.person == member.person } ?: member
    AlertDialog(onDismissRequest = close,
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { PilotSummary(current) } },
        confirmButton = {
            current.id?.let { id ->
                TextButton({ close(); open(id) }) { Text(stringResource(R.string.archive_profile)) }
            }
        },
        dismissButton = { TextButton(close) { Text(stringResource(android.R.string.ok)) } })
}

@Composable
internal fun PilotLinkControls(row: PilotRow) {
    val book = LocalPilots.current
    if (!book.club.usesBox) return
    val scope = rememberCoroutineScope()
    var picker by remember(book, row.key) { mutableStateOf(false) }
    var removing by remember(book, row.key) { mutableStateOf(false) }
    if (row.id != null && row.person != null) {
        TextButton({ removing = true }) { Text(stringResource(R.string.pilot_unlink)) }
        if (removing) AlertDialog(onDismissRequest = { removing = false },
            title = { Text(stringResource(R.string.pilot_unlink)) },
            text = { Text(stringResource(R.string.pilot_unlink_note, row.person, row.id.toString())) },
            confirmButton = {
                TextButton({ scope.launch { book.unlink(row); removing = false } }) {
                    Text(stringResource(R.string.pilot_unlink))
                }
            },
            dismissButton = { TextButton({ removing = false }) { Text(stringResource(android.R.string.cancel)) } })
    } else if (row.id != null || row.person != null) {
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
    var matches by remember { mutableStateOf<List<PilotRow>?>(null) }
    var pending by remember { mutableStateOf<PilotRow?>(null) }
    var conflict by remember { mutableStateOf(false) }
    LaunchedEffect(book) { book.load() }
    LaunchedEffect(book.rows, query) {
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
            items(matches.orEmpty(), key = { it.key }) { candidate ->
                Entry(candidate.name, null, { PilotAvatar(candidate) }, {
                    Caption(candidate.id?.let { "#$it" } ?: "Activity Box · ${candidate.person}")
                }) { pending = candidate }
            }
            if (book.loading) item { LoadingRows(2) }
            else {
                if (matches?.isEmpty() == true) item { Caption(stringResource(R.string.empty)) }
                if (wantArchive && book.next != null) item {
                    TextButton({ scope.launch { book.load(older = true) } }) { Text(stringResource(R.string.older_pilots)) }
                }
                if (book.unavailable.isNotEmpty()) item {
                    TextButton({ scope.launch { book.load(refresh = true) } }) { Text(stringResource(R.string.retry)) }
                }
            }
        }
    }
    pending?.let { candidate ->
        val archive = if (wantArchive) candidate else row
        val member = if (wantArchive) row else candidate
        AlertDialog(onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.pilot_link)) },
            text = { Text(stringResource(R.string.link_confirm, archive.name, archive.id.toString(),
                member.name, member.person.orEmpty())) },
            confirmButton = {
                TextButton({
                    pending = null
                    scope.launch { if (book.link(archive, member)) close() else conflict = true }
                }) { Text(stringResource(R.string.pilot_link)) }
            },
            dismissButton = { TextButton({ pending = null }) { Text(stringResource(android.R.string.cancel)) } })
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
