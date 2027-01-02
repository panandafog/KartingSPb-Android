package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
internal fun PrimoProgress(account: PrimoAccount) {
    var retry by remember { mutableIntStateOf(0) }
    var trends by remember(account.directory) { mutableStateOf(account.directory?.progressSeries?.get(Unit)) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        error = false
        try {
            trends = account.progress()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { error = true }
    }
    val series = trends
    if (series == null) {
        if (error) PrimoRetry { retry++ } else LoadingRows(chart = true)
        return
    }
    if (error) CachedNotice { retry++ }
    if (series.isNotEmpty()) {
        diagnostics()?.Source(Provider.PRIMO_MOBILE)
        var selection by rememberSaveable(account.directory) { mutableStateOf<String?>(null) }
        val selected = series.firstOrNull { it.seriesID == selection } ?: series.first()
        if (series.size > 1) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton({ expanded = true }) { DisclosureLabel(selected.title, expanded) }
                DropdownMenu(expanded, { expanded = false }) {
                    series.forEach { item ->
                        DropdownMenuItem(text = { Text(item.title) }, onClick = { selection = item.seriesID; expanded = false })
                    }
                }
            }
        } else Caption(selected.title)
        val period = rememberProfilePeriod(account.directory)
        ProgressCard(rememberProfileProgress(Club.PRIMO, selected.runs, period) { it })
    }
}

private val PrimoTrend.title get() = listOf(track, kart).joinToString(" · ")
internal val PrimoTrend.seriesID get() = row.getString("trackID") + "/" + row.getString("kartID")

@Composable
internal fun PrimoRetry(retry: () -> Unit) {
    Text(stringResource(R.string.primo_error))
    TextButton(retry) { Text(stringResource(R.string.retry)) }
}

@Composable
internal fun PrimoMyRaces(account: PrimoAccount, close: () -> Unit) {
    var selected by remember { mutableStateOf<PrimoHeat?>(null) }
    var profile by remember { mutableStateOf<JSONObject?>(null) }
    var races by remember(account.directory) {
        mutableStateOf(account.directory?.historyPage?.get(Unit)?.races.orEmpty())
    }
    var next by remember { mutableStateOf<Int?>(1) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(attempt) {
        val start = next ?: return@LaunchedEffect
        failed = false
        loading = true
        try {
            val data = profile ?: account.profile(null).also { profile = it }
            if (data.positive("historyPageSize") == null) {
                failed = true
                profile = null
                return@LaunchedEffect
            }
            val page = account.history(data, start)
            val previous = if (start == 1) emptyList() else races
            val known = previous.mapTo(mutableSetOf()) { it.id }
            val added = page.races.filterNot { it.id in known }
            races = previous + added
            next = page.next.takeIf { added.isNotEmpty() }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    val colors = remember(races) { PaceColors(races.mapNotNull { displayedLap(it.best) }) }
    DetailPage(stringResource(R.string.mine), close) {
        val sources = diagnostics()?.takeIf { it.sources }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (sources != null) item { sources.Source(Provider.APEX) }
            items(races, key = { it.id }) { race ->
                PrimoRaceRow(race, colors) { selected = race }
            }
            item {
                when {
                    loading && races.isEmpty() -> LoadingRows()
                    loading && next == 1 -> Unit
                    loading -> LoadingRows(1)
                    failed && next == 1 && races.isNotEmpty() -> CachedNotice { attempt++ }
                    failed -> PrimoRetry { attempt++ }
                    races.isEmpty() -> Text(stringResource(R.string.empty))
                    next != null -> TextButton({ attempt++ }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.older)) }
                }
            }
        }
    }
    selected?.let { heat -> PrimoRaceScreen(account, heat) { selected = null } }
}
