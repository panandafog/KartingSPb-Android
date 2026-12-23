package com.panandafog.karting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
internal fun LapChart(drivers: List<Driver>) {
    val times = remember(drivers) { chartLines(drivers, false) }
    val places = remember(drivers) { chartLines(drivers, true) }
    var positions by rememberSaveable { mutableStateOf(false) }
    val byPosition = positions && places.isNotEmpty()
    val lines = if (byPosition) places else times
    if (lines.isEmpty()) return
    var selected by rememberSaveable { mutableStateOf(intArrayOf()) }
    var cursor by rememberSaveable { mutableStateOf<Int?>(null) }
    val filtered = lines.filter { it.index in selected }.ifEmpty { lines }
    val first = lines.minOf { it.values.keys.first() }
    val last = lines.maxOf { it.values.keys.last() }
    val min = if (byPosition) 1 else filtered.minOf { it.values.values.min() }
    val max = filtered.maxOf { it.values.values.max() }
    val range = (last - first).coerceAtLeast(1)
    val delta = (max - min).coerceAtLeast(1)
    val axis = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val metric = stringResource(if (byPosition) R.string.positions else R.string.lap_times)
    fun format(value: Int) = if (byPosition) "P$value" else lapTime(value)
    val axisWidth = axis.measure(format(max), style).size.width
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (places.isNotEmpty()) {
                    FilterChip(!byPosition, { positions = false }, { Text(stringResource(R.string.lap_times)) })
                    FilterChip(byPosition, { positions = true }, { Text(stringResource(R.string.positions)) })
                } else Text(metric, style = MaterialTheme.typography.titleMedium)
            }
            Canvas(Modifier.fillMaxWidth().height(204.dp).semantics { contentDescription = metric }
                .pointerInput(first, last, axisWidth) {
                    detectTapGestures { point ->
                        val left = axisWidth + 10.dp.toPx()
                        val fraction = (point.x - left) / (size.width - left - 12.dp.toPx()).coerceAtLeast(1f)
                        val lap = first + ((last - first) * fraction.coerceIn(0f, 1f)).roundToInt()
                        cursor = lap.takeUnless { cursor == it }
                    }
                }) {
                val left = axisWidth + 10.dp.toPx()
                val right = size.width - 12.dp.toPx()
                val top = 14.dp.toPx()
                val bottom = size.height - 30.dp.toPx()
                fun x(lap: Int) = if (first == last) (left + right) / 2 else left + (right - left) * (lap - first) / range
                fun y(value: Int) = if (max == min) (top + bottom) / 2 else top + (bottom - top) * (value - min) / delta
                for (value in (0..4).map { min + ((max - min) * it / 4.0).roundToInt() }.distinct()) {
                    val label = axis.measure(format(value), style)
                    drawText(label, topLeft = Offset(0f, y(value) - label.size.height / 2f))
                    drawLine(Color.White.copy(alpha = .14f), Offset(left, y(value)), Offset(right, y(value)))
                }
                for (lap in (0..5).map { first + ((last - first) * it / 5.0).roundToInt() }.distinct()) {
                    val label = axis.measure(lap.toString(), style)
                    drawText(label, topLeft = Offset(x(lap) - label.size.width / 2f, bottom + 6.dp.toPx()))
                }
                cursor?.let { drawLine(Color.LightGray, Offset(x(it), top), Offset(x(it), bottom), 1.dp.toPx()) }
                for (line in filtered) {
                    val color = lineColor(line.index)
                    for ((lap, value) in line.values) {
                        val point = Offset(x(lap), y(value))
                        line.values[lap - 1]?.let {
                            drawLine(color, Offset(x(lap - 1), y(it)), point, 2.dp.toPx(), StrokeCap.Round)
                        }
                        if (range < 55 || cursor == lap || (lap - 1 !in line.values && lap + 1 !in line.values))
                            drawCircle(color, if (cursor == lap) 5.dp.toPx() else 2.6.dp.toPx(), point)
                    }
                }
            }
            val lap = cursor
            if (lap != null) {
                Text(stringResource(R.string.lap) + " " + lap, style = MaterialTheme.typography.titleMedium)
                filtered.sortedBy { it.values[lap] ?: Int.MAX_VALUE }.forEach { line ->
                    Row {
                        Text(line.label, Modifier.weight(1f), color = lineColor(line.index))
                        Text(line.values[lap]?.let(::format) ?: "–")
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
                        Box(Modifier.size(10.dp).background(lineColor(line.index), CircleShape))
                    })
                }
            }
        }
    }
}
