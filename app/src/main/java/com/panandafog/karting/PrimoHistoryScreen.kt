package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@Composable
internal fun PrimoPage(title: String, close: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(painterResource(R.drawable.back), stringResource(R.string.back)) }
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
                }
                content()
            }
        }
    }
}

@Composable
internal fun PrimoProgress(account: PrimoAccount) {
    var retry by remember { mutableIntStateOf(0) }
    var trends by remember { mutableStateOf<List<PrimoTrend>?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        error = false
        try {
            trends = account.progress()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { error = true }
    }
    val series = trends
    if (error) {
        PrimoRetry { retry++ }
    } else if (series == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (series.isNotEmpty()) {
        var index by remember(series) { mutableIntStateOf(0) }
        val selected = series[index]
        if (series.size > 1) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton({ expanded = true }) { Text(selected.title + " ▾") }
                DropdownMenu(expanded, { expanded = false }) {
                    series.forEachIndexed { i, item ->
                        DropdownMenuItem(text = { Text(item.title) }, onClick = { index = i; expanded = false })
                    }
                }
            }
        } else Caption(selected.title)
        key(index) { ProgressCard(Club.PRIMO, selected.runs) }
    }
}

private val PrimoTrend.title get() = listOf(track, kart).joinToString(" · ")

@Composable
internal fun PrimoRetry(retry: () -> Unit) {
    Text(stringResource(R.string.primo_error))
    TextButton(retry) { Text(stringResource(R.string.retry)) }
}

@Composable
internal fun PrimoHistoryLinks(account: PrimoAccount, profile: JSONObject, setLatest: (PrimoHeat?) -> Unit,
                               open: (PrimoHeat) -> Unit) {
    var show by remember { mutableStateOf(false) }
    var races by remember { mutableStateOf(emptyList<PrimoHeat>()) }
    var next by remember { mutableStateOf<Int?>(1) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(attempt) {
        val start = next ?: return@LaunchedEffect
        failed = false
        loading = true
        try {
            val page = account.history(profile, start)
            if (start == 1) setLatest(page.latest)
            val added = page.races.filterNot { race -> races.any { it.id == race.id } }
            races = races + added
            next = page.next.takeIf { added.isNotEmpty() }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    OutlinedButton({ show = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.mine)) }
    if (show) PrimoPage(stringResource(R.string.mine), { show = false }) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(races, key = { it.id }) { race ->
                Entry(race.name, race.best, {
                    race.rank?.let { Text(it, Modifier.widthIn(min = 34.dp), color = MaterialTheme.colorScheme.primary) }
                }, {
                    val kart = race.kart?.let { stringResource(R.string.kart, it) }
                    Caption(listOfNotNull(race.date, race.track, kart).joinToString(" · "))
                }) { open(race) }
            }
            item {
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    failed -> PrimoRetry { attempt++ }
                    races.isEmpty() -> Text(stringResource(R.string.empty))
                    next != null -> TextButton({ attempt++ }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.older)) }
                }
            }
        }
    }
}
