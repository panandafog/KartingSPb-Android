package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun LazyListScope.directoryTools(book: PilotBook, scope: CoroutineScope, searchArchive: Boolean,
                                         searchClub: Boolean) {
    val directory = book.directoryRankings
    if (searchClub && directory.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    if (searchClub && directory.partial && !directory.loading) item {
        TextButton({ scope.launch { book.loadDirectory(refresh = true) } }) {
            Text(stringResource(R.string.pilot_historical_retry))
        }
    }
    if (!searchArchive || book.club == Club.PRIMO) return
    item(key = "public-rosters") {
        val archive = book.rosters
        Column {
            if (archive.loading) {
                if (archive.total > 0) Caption(stringResource(R.string.pilot_deep_progress, archive.checked, archive.total))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(archive::stop) { Text(stringResource(R.string.pilot_stop)) }
            } else {
                if (archive.failed) {
                    Caption(stringResource(R.string.pilot_deep_failure))
                    TextButton({ scope.launch { archive.search(book::includeArchive, retry = true) } }) {
                        Text(stringResource(R.string.retry))
                    }
                }
                if (!archive.complete && (!archive.failed || archive.started)) {
                    TextButton({ scope.launch { archive.search(book::includeArchive) } }, enabled = !book.loading) {
                        Text(stringResource(if (archive.started) R.string.pilot_deep_more else R.string.pilot_deep_search))
                    }
                } else if (archive.complete && !archive.failed) Caption(stringResource(R.string.pilot_deep_complete))
            }
        }
    }
}

// Keep the club feed independent of SQLite and query changes. A refreshed history can
// replace a cached one, but an outage must still leave the saved finishes searchable.
@Composable
internal fun rememberProtocolIndex(book: PilotBook, retry: Int = 0, recentOnly: Boolean = false): ProtocolIndex {
    val target = book.target ?: return ProtocolIndex(loading = false)
    val recent = if (recentOnly) book.personalRaces.take(24) else null
    var state by remember(book, recentOnly) { mutableStateOf(ProtocolIndex()) }
    LaunchedEffect(book, recent, retry) {
        if (recentOnly) {
            state = state.copy(loading = true)
            delay(350)
        }
        book.checkSearchScope()
        val account = book.account
        val cache = book.protocolRosters
        var history = recent ?: account.historyPages[target] ?: book.personalRaces
        if (!recentOnly) {
            state = ProtocolIndex(history, history.mapNotNull { race ->
                cache[race.id]?.let { race.id to it }
            }.toMap())
            try {
                history = account.historyPages.refresh(target) { account.history(target) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state = state.copy(loading = false, historyError = true)
                return@LaunchedEffect
            }
        }
        book.checkSearchScope()
        searchProtocols(history, cache::get, { id ->
            book.checkSearchScope()
            cache.refresh(id) { account.searchRoster(target, id) }
        }) { index ->
            book.checkSearchScope()
            state = index
            book.rememberProtocols(index, recentOnly)
        }
    }
    return state
}

internal fun LazyListScope.pilotSearchActions(book: PilotBook, query: String, matches: List<PilotRow>,
                                             choose: (PilotRow) -> Unit, search: (() -> Unit)? = null) {
    val id = archivePilotId(query)
    if (id != null && matches.none { it.id == id }) item(key = "archive-lookup") {
        Entry(stringResource(R.string.search_profile_id, id.toString()), null, {
            Icon(painterResource(R.drawable.pilot_search), null, Modifier.padding(end = 12.dp))
        }, {}) { choose(PilotRow(id, null, "")) }
    }
    if (search != null && book.club.usesBox && query.isNotBlank()) item(key = "protocol-lookup") {
        TextButton(search) {
            Icon(painterResource(R.drawable.ic_race), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.protocol_search))
        }
    }
}
