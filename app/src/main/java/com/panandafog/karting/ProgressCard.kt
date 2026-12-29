package com.panandafog.karting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import kotlin.math.roundToInt

@Composable
internal fun ProgressCard(progress: ProfileProgress<*>, total: Int? = null) {
    if (progress.items.isEmpty() && !progress.hasDates) return
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProgressPeriodPicker(progress, R.string.progress)
            if (progress.all && total != null && total > progress.items.size) {
                Caption(stringResource(R.string.sample_size, progress.items.size, total))
            }
            val result = progress.data
            when {
                result == null && !progress.failed -> LoadingRows(chart = true)
                result != null -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Metric(R.string.archive, result.races.toString())
                        result.best?.let { Metric(R.string.best, lapTime(it)) }
                        result.mean?.let { Metric(R.string.average, lapTime(it)) }
                    }
                    if (result.points.isNotEmpty()) ProgressPlot(result.points)
                    if (result.best == null) Caption(stringResource(R.string.profile_period_empty))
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
        fun point(i: Int, time: Int = points[i].ms) = Offset(if (points.size == 1) size.width / 2 else size.width * i / points.lastIndex,
            if (range == 0) size.height / 2 else size.height * (time - fastest) / range)
        if (points.size == 1) {
            drawCircle(primary, 5.dp.toPx(), point(0))
            return@Canvas
        }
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
