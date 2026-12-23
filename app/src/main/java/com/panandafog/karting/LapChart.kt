package com.panandafog.karting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal data class ChartLine(val index: Int, val label: String, val values: Map<Int, Int>)

internal fun chartLines(drivers: List<Driver>, positions: Boolean) = drivers.mapIndexedNotNull { index, driver ->
    val points = driver.laps.mapNotNull { lap ->
        val value = if (positions) lap.position?.removePrefix("P")?.toIntOrNull() else lap.milliseconds
        if (value != null && value > 0) lap.number to value else null
    }.toMap().toSortedMap()
    if (points.isEmpty()) null else ChartLine(index, driver.name, points)
}

private fun lineColor(index: Int) = Color.hsv((29f + 137.508f * index) % 360, .62f, 1f)

@Composable
internal fun LapChart(drivers: List<Driver>, avatar: (@Composable (Int, Modifier) -> Unit)? = null) {
    val times = remember(drivers) { chartLines(drivers, false) }
    val places = remember(drivers) { chartLines(drivers, true) }
    var positions by rememberSaveable { mutableStateOf(false) }
    val byPosition = positions && places.isNotEmpty()
    val lines = if (byPosition) places else times
    if (lines.isEmpty()) return
    var selected by rememberSaveable { mutableStateOf(intArrayOf()) }
    var cursor by rememberSaveable { mutableStateOf<Int?>(null) }
    val filtered = remember(lines, selected) { lines.filter { it.index in selected }.ifEmpty { lines } }
    val first = lines.minOf { it.values.keys.first() }
    val last = lines.maxOf { it.values.keys.last() }
    val min = remember(filtered, byPosition) { if (byPosition) 1 else filtered.minOf { it.values.values.min() } }
    val max = remember(filtered) { filtered.maxOf { it.values.values.max() } }
    val range = (last - first).coerceAtLeast(1)
    val delta = (max - min).coerceAtLeast(1)
    val axis = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val metric = stringResource(if (byPosition) R.string.positions else R.string.lap_times)
    fun format(value: Int) = if (byPosition) "P$value" else lapTime(value)
    val axisWidth = maxOf(axis.measure(format(max), style).size.width, axis.measure(format(min), style).size.width)
    val laps = remember(filtered) { filtered.flatMap { it.values.keys }.distinct().sorted() }
    val chosen = cursor?.takeIf { it in laps }
    val ticks = remember(min, max) { (0..4).map { min + ((max - min) * it / 4.0).roundToInt() }.distinct() }
    val marks = remember(first, last) { (0..5).map { first + ((last - first) * it / 5.0).roundToInt() }.distinct() }
    val yLabels = ticks.associateWith { axis.measure(format(it), style) }
    val xLabels = marks.associateWith { axis.measure(it.toString(), style) }
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (places.isNotEmpty()) {
                    ChoicePair(R.string.lap_times, R.string.positions, byPosition) { positions = it }
                } else Text(metric, style = MaterialTheme.typography.titleMedium)
            }
            Canvas(Modifier.fillMaxWidth().height(204.dp).semantics { contentDescription = metric }
                .chartCursor(laps, axisWidth, first, last) { lap, tap ->
                    cursor = if (tap && cursor == lap) null else lap
                }) {
                val left = axisWidth + 10.dp.toPx()
                val right = size.width - 12.dp.toPx()
                val top = 14.dp.toPx()
                val bottom = size.height - 30.dp.toPx()
                fun x(lap: Int) = if (first == last) (left + right) / 2 else left + (right - left) * (lap - first) / range
                fun y(value: Int) = if (max == min) (top + bottom) / 2 else top + (bottom - top) * (value - min) / delta
                for ((value, label) in yLabels) {
                    drawText(label, topLeft = Offset(0f, y(value) - label.size.height / 2f))
                    drawLine(Color.White.copy(alpha = .14f), Offset(left, y(value)), Offset(right, y(value)))
                }
                for ((lap, label) in xLabels) {
                    drawText(label, topLeft = Offset(x(lap) - label.size.width / 2f, bottom + 6.dp.toPx()))
                }
                chosen?.let { drawLine(Color.LightGray, Offset(x(it), top), Offset(x(it), bottom), 1.dp.toPx()) }
                for (line in filtered) {
                    val color = lineColor(line.index)
                    for ((lap, value) in line.values) {
                        val point = Offset(x(lap), y(value))
                        line.values[lap - 1]?.let {
                            drawLine(color, Offset(x(lap - 1), y(it)), point, 2.dp.toPx(), StrokeCap.Round)
                        }
                        if (range < 55 || chosen == lap || (lap - 1 !in line.values && lap + 1 !in line.values))
                            drawCircle(color, if (chosen == lap) 5.dp.toPx() else 2.6.dp.toPx(), point)
                    }
                }
            }
            val lap = chosen
            if (lap != null) {
                Text(stringResource(R.string.lap) + " " + lap, style = MaterialTheme.typography.titleMedium)
                val fastest = filtered.mapNotNull { it.values[lap] }.minOrNull()
                filtered.sortedBy { it.values[lap] ?: Int.MAX_VALUE }.forEach { line ->
                    Row {
                        Text(line.label, Modifier.weight(1f), color = lineColor(line.index))
                        val time = line.values[lap]
                        if (!byPosition && fastest != null && time != null && time > fastest) {
                            Caption("+" + lapTime(time - fastest))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(time?.let(::format) ?: "–")
                    }
                }
            } else Caption(stringResource(R.string.chart_hint))
            if (lines.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(filtered.size == lines.size, { selected = intArrayOf() }, { Text(stringResource(R.string.all)) })
                lines.forEach { line ->
                    val active = line.index in selected
                    FilterChip(active, {
                        selected = if (active) selected.filterNot { it == line.index }.toIntArray() else selected + line.index
                    }, { Text(line.label) }, leadingIcon = {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).background(lineColor(line.index), CircleShape))
                            avatar?.invoke(line.index, Modifier.size(22.dp))
                        }
                    })
                }
            }
        }
    }
}
internal fun nearestLap(laps: List<Int>, target: Int): Int {
    val index = laps.binarySearch(target)
    if (index >= 0) return laps[index]
    val next = -index - 1
    return when {
        next == 0 -> laps.first()
        next == laps.size -> laps.last()
        target - laps[next - 1] <= laps[next] - target -> laps[next - 1]
        else -> laps[next]
    }
}

private fun Modifier.chartCursor(laps: List<Int>, axis: Int, first: Int, last: Int,
                                 select: (Int, Boolean) -> Unit): Modifier {
    fun androidx.compose.ui.input.pointer.PointerInputScope.lapAt(x: Float): Int {
        val left = axis + 10.dp.toPx()
        val fraction = (x - left) / (size.width - left - 12.dp.toPx()).coerceAtLeast(1f)
        return nearestLap(laps, first + ((last - first) * fraction.coerceIn(0f, 1f)).roundToInt())
    }
    return pointerInput(laps, axis, first, last) {
        detectTapGestures { select(lapAt(it.x), true) }
    }.pointerInput(laps, axis, first, last) {
        detectHorizontalDragGestures { event, _ -> select(lapAt(event.position.x), false) }
    }
}
