package com.panandafog.karting

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.panandafog.karting.DisplayField.*

@Composable
internal fun timingClock(period: Long = 1000): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(System.currentTimeMillis(), lifecycle, period) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                value = System.currentTimeMillis()
                delay(period)
            }
        }
    }.value
}

@Composable
internal fun RaceBanner(monitor: RaceMonitor, visible: Club?, modifier: Modifier, open: (Club) -> Unit) {
    val now = timingClock()
    val club = monitor.feeds.filter { (club, feed) -> club != visible && feed.offersBanner(now) }
        .maxByOrNull { (_, feed) -> if (feed.board?.state == BoxPhase.RUNNING) 1 else 0 }?.key ?: return
    val feed = monitor.feeds.getValue(club)
    RaceBannerContent(club, modifier, open) { feed.dismissed = feed.mine }
}

@Composable
internal fun RaceBannerContent(club: Club, modifier: Modifier, open: (Club) -> Unit, hide: () -> Unit) {
    val dismiss = stringResource(R.string.dismiss_banner)
    Surface(modifier.safeDrawingPadding().padding(12.dp), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primary, shadowElevation = 6.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ open(club) }, Modifier.weight(1f, fill = false)) {
                Text(stringResource(R.string.your_race, stringResource(club.title)) + "  →", color = Color.Black)
            }
            IconButton(hide) {
                Text("×", fontSize = 24.sp, color = Color.Black, modifier = Modifier.semantics {
                    contentDescription = dismiss
                })
            }
        }
    }
}

@Composable
internal fun LiveRow.gapLabel() = liveGapLabel(gap, gapLaps)

@Composable
internal fun liveGapLabel(milliseconds: Int?, laps: Int?) = milliseconds?.let { "+" + lapTime(it) }
    ?: laps?.let { pluralStringResource(R.plurals.gap_laps, it, it) }

@Composable
internal fun LapProgress(row: LiveRow, previewAt: Long? = null) {
    val end = row.lapEnd ?: return
    val clock = if (previewAt == null) rememberLapClock(end) else rememberUpdatedState(previewAt)
    LinearProgressIndicator(progress = { row.lapFraction(clock.value) ?: 0f }, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun DriverDisplay(activity: Activity, settings: RaceSettings, target: DisplaySelection, feed: ClubFeed,
                           close: () -> Unit) {
    var choosing by remember(target.club) { mutableStateOf(false) }
    if (target is WaitingKart) {
        val monitor = LocalMonitor.current
        LaunchedEffect(monitor, target) { monitor.awaitKart(target) }
    }
    val now = timingClock(200)
    val selected = target as? DisplayTarget
    val board = feed.board ?: selected?.initial
    val row = selected?.let {
        val (result, present) = rememberLiveDriver(LiveDriverResult(it, it.driver.person), board)
        result.target.driver.takeIf { present || (board?.disconnected == true && result.target.sameHeat(board)) }
    }
    DisplayWindow(activity, settings, board, row, now, close, target.club, (target as? WaitingKart)?.kart) {
        choosing = true
    }
    if (choosing) DisplayDriverPicker(target.club, feed) { choosing = false }
}

@Composable
internal fun DisplayWindow(activity: Activity, settings: RaceSettings, board: Board?, row: LiveRow?, now: Long,
                           close: () -> Unit, club: Club? = null, waitingKart: String? = null,
                           chooseDriver: (() -> Unit)? = null) {
    BackHandler(onBack = close)
    DisposableEffect(activity, settings.landscape) {
        val orientation = activity.requestedOrientation
        val window = activity.window
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val keepOn = window.attributes.flags and flag != 0
        window.addFlags(flag)
        if (settings.landscape) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (!keepOn) window.clearFlags(flag)
            if (activity.requestedOrientation != orientation) activity.requestedOrientation = orientation
        }
    }
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 10.dp)) {
            val readings = if (board != null && row != null) DisplayReadings(board, row, now) else null
            val layout = if (readings?.finished == true) DisplayLayout.FINISH else settings.layout
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val status = when {
                    board?.disconnected == true -> R.string.reconnect
                    waitingKart != null && board != null && !board.fresh(now) -> R.string.stale
                    else -> readings?.status
                }
                val info = listOfNotNull(row?.kart?.let { stringResource(R.string.kart, it) },
                    row?.takeIf { it.hasLapCount }?.let { stringResource(R.string.laps, it.laps) },
                    row?.name?.takeIf { club != null && it.isNotBlank() && it != "–" })
                BasicText(if (status != null) stringResource(status) else info.joinToString("    "),
                    Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = if (status != null) Color(0xFFFF9687) else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold), autoSize = TextAutoSize.StepBased(10.sp, 18.sp))
                if (chooseDriver != null) {
                    if (layout != DisplayLayout.FINISH) LayoutButton(layout, settings::select)
                    IconButton(chooseDriver) {
                        Icon(painterResource(R.drawable.profile), stringResource(R.string.display_change_driver))
                    }
                }
                if (club != null) diagnostics()?.Live(club, board, display = true)
                TextButton(close) { Text(stringResource(R.string.back)) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (waitingKart != null) {
                    Text(stringResource(R.string.display_waiting_kart, waitingKart),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineMedium)
                } else if (row == null || readings == null) {
                    Text(stringResource(R.string.driver_missing))
                } else {
                    val vertical = maxWidth < maxHeight
                    val cells = readings.visible(settings.fields(layout))
                    when {
                        layout == DisplayLayout.CLASSIC -> ClassicPanel(readings, vertical)
                        cells.isEmpty() -> Text(if (readings.finished) row.name else stringResource(R.string.waiting))
                        cells.size <= 2 -> Metrics(cells, vertical)
                        layout == DisplayLayout.GRID || layout == DisplayLayout.FINISH -> Grid(cells, vertical)
                        !vertical && (layout == DisplayLayout.CHASE || layout == DisplayLayout.QUALIFYING) ->
                            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Metric(cells.first(), Modifier.weight(1.25f).fillMaxHeight())
                                Box(Modifier.weight(1f)) { Metrics(cells.drop(1), true) }
                            }
                        else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Metric(cells.first(), Modifier.weight(if (vertical) 0.8f else 1.3f).fillMaxWidth())
                            Box(Modifier.weight(1f)) {
                                if (vertical && cells.size > 3) Grid(cells.drop(1), true)
                                else Metrics(cells.drop(1), vertical)
                            }
                        }
                    }
                }
            }
            if (readings?.finished == true) {
                Text(stringResource(R.string.finished).uppercase(), Modifier.align(Alignment.CenterHorizontally)
                    .padding(vertical = 8.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp)
            } else if (row != null && readings?.current == true) {
                Box(Modifier.padding(vertical = 8.dp)) {
                    LapProgress(row, previewAt = if (club == null) now else null)
                }
            }
        }
    }
}

@Composable
private fun LayoutButton(layout: DisplayLayout, choose: (DisplayLayout) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(layout.label)
    IconButton({ open = true }, Modifier.semantics { stateDescription = label }) {
        Icon(painterResource(R.drawable.display_layout), stringResource(R.string.display_layout))
    }
    if (open) MenuSheet(R.string.display_layout, { open = false }) {
        Column(Modifier.selectableGroup().clip(MaterialTheme.shapes.large),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            DisplayLayout.driving.forEach { option ->
                SheetOption(stringResource(option.label), option == layout) {
                    choose(option)
                    open = false
                }
            }
        }
    }
}

@Composable
private fun ClassicPanel(readings: DisplayReadings, vertical: Boolean) {
    val main = readings.visible(listOf(POSITION, LAST, PROGRESS))
    val other = listOfNotNull(readings.read(BEST), readings.read(DELTA), readings.read(AHEAD) ?: readings.read(LEADER))
    if (main.isEmpty() && other.isEmpty()) {
        Text(stringResource(R.string.waiting))
    } else if (vertical) {
        Grid(main + other, true)
    } else {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (main.isNotEmpty()) Box(Modifier.weight(1.7f)) { Metrics(main, false, classic = true) }
            if (other.isNotEmpty()) Box(Modifier.weight(1f)) { Metrics(other, false) }
        }
    }
}

@Composable
private fun Grid(cells: List<Reading>, vertical: Boolean) {
    val columns = if (vertical) 2 else (cells.size + 1) / 2
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cells.chunked(columns).forEach { group ->
            Box(Modifier.weight(1f)) { Metrics(group, false) }
        }
    }
}

@Composable
private fun Metrics(cells: List<Reading>, vertical: Boolean, classic: Boolean = false) {
    if (vertical) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (cell in cells) Metric(cell, Modifier.weight(1f).fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (cell in cells) {
                val weight = if (classic && cell.field == LAST) 1.9f else 1f
                Metric(cell, Modifier.weight(weight).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun Metric(cell: Reading, modifier: Modifier) {
    val color = when (cell.tint) {
        Tint.ACCENT -> MaterialTheme.colorScheme.primary
        Tint.FASTER -> Color(0xFF81ED93)
        Tint.SLOWER -> Color(0xFFFF867F)
        Tint.NORMAL -> Color.White
    }
    val text = cell.gapLaps?.let { pluralStringResource(R.plurals.gap_laps, it, it) } ?: cell.value
    Surface(modifier, color = Color(0xFF141516), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            BasicText(stringResource(cell.label), Modifier.weight(1f, fill = false), maxLines = 1,
                style = TextStyle(color = Color.LightGray, fontWeight = FontWeight.Medium),
                autoSize = TextAutoSize.StepBased(8.sp, 26.sp))
            BasicText(text, Modifier.weight(3f, fill = false), maxLines = 1,
                style = TextStyle(color = color, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    fontFeatureSettings = "tnum"), autoSize = TextAutoSize.StepBased(9.sp, 240.sp, 1.sp))
        }
    }
}
