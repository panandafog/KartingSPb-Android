package com.panandafog.karting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val periods = listOf("all" to R.string.all, "day" to R.string.by_day, "week" to R.string.by_week,
    "month" to R.string.by_month, "year" to R.string.by_year)

@Composable
internal fun ProgressCard(club: Club, runs: List<ProgressRun>, total: Int? = null) {
    if (runs.isEmpty()) return
    var period by rememberSaveable { mutableStateOf("all") }
    var start by rememberSaveable { mutableStateOf<Long?>(null) }
    var data by remember(club, runs) { mutableStateOf<Progress?>(null) }
    var failed by remember(club, runs) { mutableStateOf(false) }
    LaunchedEffect(club, runs, period, start) {
        try {
            data = withContext(Dispatchers.Default) { club.progress(runs, period, start) }
            failed = false
        } catch (_: IOException) { failed = true }
    }
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.progress), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (runs.any { it.date != null }) Box {
                    var expanded by remember { mutableStateOf(false) }
                    TextButton({ expanded = true }) {
                        DisclosureLabel(stringResource(periods.first { it.first == period }.second), expanded)
                    }
                    DropdownMenu(expanded, { expanded = false }) {
                        for ((value, title) in periods) {
                            DropdownMenuItem(text = { Text(stringResource(title)) }, onClick = {
                                start = null
                                period = value
                                expanded = false
                            })
                        }
                    }
                }
            }
            if (total != null && total > runs.size) Caption(stringResource(R.string.sample_size, runs.size, total))
            val result = data
            when {
                failed -> Caption(stringResource(R.string.failed))
                result == null -> LoadingRows(chart = true)
                else -> {
                    if (result.start != null && result.end != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            IconButton({ start = result.previous }, enabled = result.previous != null) {
                                Chevron(direction = ChevronDirection.BACK, description = stringResource(R.string.previous_period),
                                    tint = LocalContentColor.current)
                            }
                            val format = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(ProgressRun.moscow)
                            val days = listOf(result.start, result.end - 1).map { format.format(Instant.ofEpochSecond(it)) }
                            Text(days.distinct().joinToString(" – "), Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.bodyMedium)
                            IconButton({ start = result.next }, enabled = result.next != null) {
                                Chevron(direction = ChevronDirection.FORWARD, description = stringResource(R.string.next_period),
                                    tint = LocalContentColor.current)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Metric(R.string.archive, result.races.toString())
                        result.best?.let { Metric(R.string.best, lapTime(it)) }
                        result.mean?.let { Metric(R.string.average, lapTime(it)) }
                    }
                    if (result.points.size >= 2) ProgressPlot(result.points)
                    result.position?.let { value ->
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Metric(R.string.avg_position, String.format(LocalConfiguration.current.locales[0], "%.1f", value))
                            Metric(R.string.podiums, result.podiums.toString())
                            Metric(R.string.wins, result.wins.toString())
                        }
                    }
                    if (result.days > 0) Caption(stringResource(R.string.track_days, result.days))
                }
            }
        }
    }
}

@Composable
internal fun Metric(label: Int, value: String) {
    Column {
        Caption(stringResource(label))
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun ProgressPlot(points: List<TrendPoint>, runningMean: Boolean = false) {
    val averages = remember(points, runningMean) {
        var total = 0L
        if (runningMean) points.mapIndexed { index, point ->
            total += point.ms
            (total.toDouble() / (index + 1)).roundToInt()
        } else emptyList()
    }
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val fastest = remember(points) { points.minOf { it.ms } }
    val range = remember(points) { points.maxOf { it.ms } - fastest }
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    val primary = MaterialTheme.colorScheme.primary
    val current = points[selected]
    val text = current.run.label + " · " + lapTime(current.ms)
    val delta = current.ms - fastest
    val change = if (delta == 0) stringResource(R.string.best) else "+" + lapTime(delta)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(lapTime(current.ms), color = primary, style = MaterialTheme.typography.titleMedium)
        Caption(change)
    }
    Canvas(Modifier.fillMaxWidth().height(150.dp).padding(6.dp).semantics { contentDescription = text }
        .pointerInput(points) {
            detectHorizontalDragGestures { event, _ ->
                selected = (event.position.x / size.width.coerceAtLeast(1) * points.lastIndex)
                    .roundToInt().coerceIn(0, points.lastIndex)
            }
        }
        .pointerInput(points) {
            detectTapGestures { selected = (it.x / size.width.coerceAtLeast(1) * points.lastIndex)
                .roundToInt().coerceIn(0, points.lastIndex) }
        }) {
        fun point(i: Int, time: Int = points[i].ms) = Offset(size.width * i / points.lastIndex,
            if (range == 0) size.height / 2 else size.height * (time - fastest) / range)
        val path = Path()
        points.indices.forEach { index ->
            val p = point(index)
            if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            if (points.size < 60) drawCircle(primary, 2.5.dp.toPx(), p)
        }
        drawPath(path, primary, style = Stroke(width = 2.dp.toPx()))
        path.lineTo(size.width, size.height)
        path.lineTo(0f, size.height)
        path.close()
        drawPath(path, primary.copy(alpha = .12f))
        if (averages.isNotEmpty()) {
            val mean = Path()
            averages.forEachIndexed { index, ms ->
                val p = point(index, ms)
                if (index == 0) mean.moveTo(p.x, p.y) else mean.lineTo(p.x, p.y)
            }
            val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
            drawPath(mean, secondary, style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash))
        }
        val cursor = point(selected)
        drawLine(primary.copy(alpha = .45f), cursor.copy(y = 0f), cursor.copy(y = size.height), 1.dp.toPx())
        drawCircle(primary, 5.dp.toPx(), cursor)
    }
    if (averages.isNotEmpty()) Caption(stringResource(R.string.kart_running_average, lapTime(averages[selected])))
    Text(current.run.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        minLines = 2, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}
