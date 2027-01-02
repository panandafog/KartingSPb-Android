package com.panandafog.karting

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun WidgetLiveAction(request: WidgetRequest, primo: PrimoAccount, dismiss: () -> Unit) {
    val context = LocalContext.current
    val monitor = LocalMonitor.current
    val book = LocalPilots.current
    val feed = monitor.feeds.getValue(book.club)
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var picker by remember { mutableStateOf(false) }
    if (picker) {
        DisplayDriverPicker(book.club, feed, dismiss)
        return
    }
    LaunchedEffect(request, state) {
        if (state != Lifecycle.State.RESUMED) return@LaunchedEffect
        if (request.target == WidgetTarget.DISPLAY) {
            // Give a cold start a chance to resolve the driver's own kart.
            val mine = withTimeoutOrNull(1_500) {
                while (feed.mine == null) delay(100)
                feed.mine
            }
            if (mine?.let(monitor::openDisplay) == true) dismiss() else picker = true
            return@LaunchedEffect
        }
        if (request.target == WidgetTarget.ENGINEER) {
            withTimeoutOrNull(8_000) {
                while (!RaceAssistant.visible || (book.club == Club.PRIMO && primo.busy)) delay(50)
            }
            val message = when {
                !RaceAssistant.options.voiceEnabled -> R.string.widget_engineer_off
                RaceAssistant.active?.voiceActive == true -> R.string.widget_engineer_busy
                book.club == Club.PRIMO && primo.pilot == null && primo.saved -> R.string.widget_unavailable
                if (book.club == Club.PRIMO) primo.pilot == null else !book.identified -> R.string.widget_no_profile
                feed.mine?.let { RaceAssistant.startVoice(it, feed.board) } == true -> null
                RaceAssistant.waitForMe(book, primo.pilot) -> null
                else -> R.string.widget_unavailable
            }
            if (message != null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
        dismiss()
    }
}

@Composable
internal fun WidgetDetails(request: WidgetRequest, primo: PrimoAccount, close: () -> Unit, history: () -> Unit) {
    val stats = request.result?.stats
    var selected by remember(request) { mutableStateOf(request.sample) }
    val chart = request.target == WidgetTarget.PROGRESS && !stats?.samples.isNullOrEmpty()
    val row = selected
    if (chart && row == null) {
        WidgetProgress(request.instance, requireNotNull(stats), close) { selected = it }
    } else {
        val back = { if (chart) selected = null else close() }
        WidgetRace(row, stats, primo, back, history)
    }
}

@Composable
private fun WidgetProgress(instance: WidgetInstance, stats: WidgetStats, close: () -> Unit, open: (WidgetSample) -> Unit) {
    val samples = stats.samples
    val points = remember(samples) {
        samples.mapIndexed { i, row ->
            TrendPoint(ProgressRun(i.toString(), row.at, lapTime(row.ms), row.label, row.position), row.ms)
        }
    }
    DetailPage(stringResource(if (stats.lapSeries) R.string.widget_last_laps else R.string.progress), close) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                val period = if (stats.lapSeries) null else stringResource(instance.options.period.title)
                Caption(listOfNotNull(stringResource(stats.club.title), stats.category, period).joinToString(" · "))
            }
            item {
                Surface(shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Metric(R.string.best, lapTime(samples.minOf { it.ms }))
                            stats.average?.let { Metric(R.string.average, it) }
                            stats.change?.let { Metric(R.string.widget_delta_label, widgetDelta(it)) }
                        }
                        ProgressPlot(points)
                    }
                }
            }
            itemsIndexed(samples.asReversed()) { index, sample ->
                Surface(shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().clickable { open(sample) }.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(sample.label, Modifier.weight(1f))
                        sample.position?.let { Caption("P$it") }
                        sample.kart?.let { Caption("№$it") }
                        Text(lapTime(sample.ms), style = MaterialTheme.typography.titleMedium)
                        val previous = samples.getOrNull(samples.lastIndex - index - 1)
                        if (previous != null) Caption(widgetDelta(sample.ms - previous.ms))
                    }
                }
            }
        }
    }
}

internal sealed interface WidgetRaceResult {
    data class Member(val club: BoxClub, val race: PersonalRace) : WidgetRaceResult
    data class Archive(val heat: PilotHeat) : WidgetRaceResult
    data class Primo(val heat: PrimoHeat) : WidgetRaceResult
    data object Missing : WidgetRaceResult
    data object Failed : WidgetRaceResult
}

internal suspend fun resolveWidgetRace(row: WidgetSample, stats: WidgetStats, book: PilotBook, primo: PrimoAccount): WidgetRaceResult {
    val account = book.account
    val club = book.club
    val target = book.target
    if (target != null) {
        val list = account.historyPages[target] ?: account.historyPages.refresh(target) { account.history(target) }
        val race = list.singleOrNull { row.matches(ProgressRun(it)) } ?: return WidgetRaceResult.Missing
        return WidgetRaceResult.Member(target, race)
    }
    if (club == Club.PRIMO) {
        if (primo.directory == null && primo.saved) primo.restoreForWidget()
        val directory = primo.directory ?: return WidgetRaceResult.Missing
        val profile = directory.profilePages[PrimoProfileKey(null)] ?: primo.profile(null)
        val first = directory.historyPage[Unit] ?: primo.history(profile, 1)
        if (stats.lapSeries) {
            // Never replace a tapped result with a more recent, unrelated session.
            val latest = WidgetStats.primo(profile, stats.samples.size)
            val heat = first.latest?.takeIf { latest.samples == stats.samples } ?: return WidgetRaceResult.Missing
            return WidgetRaceResult.Primo(heat)
        }
        val series = directory.progressSeries[Unit] ?: primo.progress()
        val run = series.filter { stats.category == null || it.kart == stats.category }
            .flatMap { it.runs }.singleOrNull(row::matches) ?: return WidgetRaceResult.Missing
        var page = first
        repeat(4) { index ->
            val heat = page.races.singleOrNull { it.id == run.id && displayedLap(it.best) == row.ms }
            if (heat != null) return WidgetRaceResult.Primo(heat)
            val next = page.next ?: return WidgetRaceResult.Missing
            if (index < 3) page = primo.history(profile, next)
        }
        return WidgetRaceResult.Missing
    }
    val id = book.myArchiveId ?: return WidgetRaceResult.Missing
    val cache = PublicSnapshots.profiles
    val profile = (cache[club to id] ?: cache.refresh(club to id) { listOf(PublicTiming.profile(club, id)) }).first()
    val race = profile.heats.singleOrNull { row.matches(ProgressRun(it)) && it.kart == row.kart }
        ?: return WidgetRaceResult.Missing
    return WidgetRaceResult.Archive(race)
}

internal fun WidgetSample.matches(run: ProgressRun) = at != null && run.date == at &&
    displayedLap(run.time) == ms && (position == null || position == run.position)

@Composable
private fun WidgetRace(row: WidgetSample?, stats: WidgetStats?, primo: PrimoAccount,
                       close: () -> Unit, history: () -> Unit) {
    val book = LocalPilots.current
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<WidgetRaceResult?>(null, book, row, attempt) {
        value = null
        value = try {
            if (row == null || stats == null || book.club != stats.club) WidgetRaceResult.Missing
            else resolveWidgetRace(row, stats, book, primo)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            WidgetRaceResult.Failed
        }
    }
    when (val item = result) {
        is WidgetRaceResult.Member -> PersonalPanel(book.account, item.club, close, initialRace = item.race)
        is WidgetRaceResult.Archive -> PilotRace(book.club, item.heat, close)
        is WidgetRaceResult.Primo -> PrimoRaceScreen(primo, item.heat, close)
        else -> {
            BackHandler(onBack = close)
            DetailPage(stringResource(R.string.race), close) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (item == null) LoadingRows() else {
                        Text(stringResource(R.string.widget_race_missing))
                        Row {
                            TextButton({ attempt++ }) { Text(stringResource(R.string.retry)) }
                            TextButton(history) { Text(stringResource(R.string.mine)) }
                        }
                    }
                }
            }
        }
    }
}
