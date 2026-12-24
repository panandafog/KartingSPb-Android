package com.panandafog.karting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private typealias ChartAvatar = @Composable (Int, Modifier) -> Unit

private fun Driver.chartLabel() = name + (kart?.let { " · #$it" } ?: "")

private const val TIME = -2
private const val POSITION = -1

@Composable
internal fun LapChart(drivers: List<Driver>, slots: List<Int> = drivers.indices.toList(), avatar: ChartAvatar? = null) {
    val metrics = remember(drivers) {
        buildList {
            if (drivers.any { d -> d.laps.any { it.counted && it.number > 0 && it.milliseconds > 0 } }) add(TIME)
            if (chartLines(drivers, true).isNotEmpty()) add(POSITION)
            addAll(sectorIndices(drivers))
        }
    }
    val published = remember(drivers) { publishedSectors(drivers) }
    var requested by rememberSaveable { mutableIntStateOf(TIME) }
    val mode = requested.takeIf { it in metrics } ?: metrics.firstOrNull()
    val positions = mode == POSITION
    val sector = mode?.takeIf { it >= 0 }
    val all = remember(drivers, mode) { chartLines(drivers, positions, sector, includeMarked = true) }
    val marked = remember(all, positions) {
        !positions && all.any { line -> line.readings.values.any { !it.pace && !it.details.sectorOnly } }
    }
    val clean = remember(all, marked) { if (marked) chartLines(drivers, false, sector) else all }
    var includeMarked by rememberSaveable { mutableStateOf(false) }
    // The full roster has stable slots even when individual lap requests complete out of order.
    var selected by rememberSaveable { mutableStateOf(intArrayOf()) }
    var cursor by rememberSaveable { mutableStateOf<Int?>(null) }
    val lines = if (includeMarked || clean.isEmpty()) all else clean
    val filtered = remember(lines, selected, slots) { lines.filter { selected.isEmpty() || slots[it.index] in selected } }
    val light = MaterialTheme.colorScheme.surface.luminance() > .5f
    fun color(index: Int) = Color.hsv((29f + 137.508f * slots[index]) % 360, if (light) .85f else .62f, if (light) .62f else 1f)
    val timeTitle = stringResource(R.string.lap_times)
    val positionTitle = stringResource(R.string.positions)
    fun title(id: Int) = when (id) {
        TIME -> timeTitle
        POSITION -> positionTitle
        else -> "S" + (id + 1)
    }
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (mode != null) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    metrics.forEach { id ->
                        FilterChip(id == mode, { requested = id }, { Text(title(id)) })
                    }
                }
                if (marked && clean.isNotEmpty()) {
                    FilterChip(includeMarked, { includeMarked = !includeMarked }, { Text(stringResource(R.string.chart_all_laps)) })
                }
                if (filtered.isNotEmpty()) {
                    ChartPlot(drivers, filtered, positions, title(mode), cursor, { cursor = it }, ::color)
                } else Caption(stringResource(R.string.chart_no_values))
            } else if (published.isEmpty()) Caption(stringResource(R.string.chart_no_values))
            if (drivers.size > 1) {
                Caption(stringResource(R.string.chart_driver))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected.isEmpty(), { selected = intArrayOf() }, { Text(stringResource(R.string.all)) })
                    drivers.forEachIndexed { index, driver ->
                        if (!canChart(driver) && published.none { (_, rows) -> rows.any { it.index == index } }) return@forEachIndexed
                        val slot = slots[index]
                        val active = slot in selected
                        FilterChip(active, {
                            selected = if (active) selected.filterNot { it == slot }.toIntArray() else selected + slot
                        }, { Text(driver.chartLabel()) }, leadingIcon = {
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.dp).background(color(index), CircleShape))
                                avatar?.invoke(index, Modifier.size(22.dp))
                            }
                        })
                    }
                }
            }
            if (!positions && filtered.size > 1) {
                Comparison(stringResource(R.string.chart_fastest), drivers, remember(filtered) { bestReadings(filtered) }, ::color)
            }
            if (published.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.chart_results_sectors), style = MaterialTheme.typography.titleMedium)
                Caption(stringResource(R.string.chart_no_lap))
                published.forEach { (number, rows) ->
                    val shown = rows.filter { selected.isEmpty() || slots[it.index] in selected }
                    if (shown.isNotEmpty()) Comparison(stringResource(R.string.report_sector, number), drivers, shown, ::color)
                }
            }
        }
    }
}

@Composable
private fun Comparison(title: String, drivers: List<Driver>, readings: List<ChartReading>, color: (Int) -> Color) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    for (row in readings) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(drivers[row.index].chartLabel(), color = color(row.index))
                row.lap?.let { Caption(stringResource(R.string.lap) + " " + it) }
            }
            if (row.value > readings.first().value) Caption("+" + lapTime(row.value - readings.first().value))
            Text(lapTime(row.value))
        }
    }
}

@Composable
private fun ChartPlot(
    drivers: List<Driver>, filtered: List<ChartLine>, byPosition: Boolean, metric: String,
    cursor: Int?, select: (Int) -> Unit, lineColor: (Int) -> Color
) {
    val first = filtered.minOf { it.values.keys.first() }
    val last = filtered.maxOf { it.values.keys.last() }
    val min = remember(filtered, byPosition) { if (byPosition) 1 else filtered.minOf { it.values.values.min() } }
    val max = remember(filtered) { filtered.maxOf { it.values.values.max() } }
    val range = (last - first).coerceAtLeast(1)
    val delta = (max - min).coerceAtLeast(1)
    val axis = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    fun format(value: Int) = if (byPosition) "P$value" else lapTime(value)
    val axisWidth = maxOf(axis.measure(format(max), style).size.width, axis.measure(format(min), style).size.width)
    val laps = remember(filtered) { filtered.flatMap { it.values.keys }.distinct().sorted() }
    val chosen = cursor?.let { nearestLap(laps, it) } ?: last
    val current = laps.binarySearch(chosen)
    val ticks = remember(min, max) { (0..4).map { min + ((max - min) * (it / 4.0)).roundToInt() }.distinct() }
    val marks = remember(first, last) { (0..5).map { first + ((last - first) * (it / 5.0)).roundToInt() }.distinct() }
    val yLabels = ticks.associateWith { axis.measure(format(it), style) }
    val start = stringResource(R.string.report_start)
    val xLabels = marks.associateWith { axis.measure(if (it == 0) start else it.toString(), style) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val marker = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().height(204.dp).semantics { contentDescription = metric }
        .chartCursor(laps, axisWidth, first, last, select)) {
        val left = axisWidth + 10.dp.toPx()
        val right = size.width - 12.dp.toPx()
        val top = 14.dp.toPx()
        val bottom = size.height - 30.dp.toPx()
        fun x(lap: Int) = if (first == last) (left + right) / 2 else left + (right - left) * (lap - first) / range
        fun y(value: Int) = if (max == min) (top + bottom) / 2 else top + (bottom - top) * (value - min) / delta
        for ((value, label) in yLabels) {
            drawText(label, topLeft = Offset(0f, y(value) - label.size.height / 2f))
            drawLine(grid, Offset(left, y(value)), Offset(right, y(value)))
        }
        for ((lap, label) in xLabels) {
            val labelX = (x(lap) - label.size.width / 2f).coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
            drawText(label, topLeft = Offset(labelX, bottom + 6.dp.toPx()))
        }
        drawLine(marker, Offset(x(chosen), top), Offset(x(chosen), bottom), 1.dp.toPx())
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

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton({ laps.getOrNull(current - 1)?.let(select) }, enabled = current > 0) {
            Chevron(direction = ChevronDirection.BACK, description = stringResource(R.string.previous_lap))
        }
        Text(if (chosen == 0) start else stringResource(R.string.lap) + " " + chosen, style = MaterialTheme.typography.titleMedium)
        IconButton({ laps.getOrNull(current + 1)?.let(select) }, enabled = current < laps.lastIndex) {
            Chevron(direction = ChevronDirection.FORWARD, description = stringResource(R.string.chart_next))
        }
    }
    val fastest = filtered.mapNotNull { it.values[chosen] }.min()
    for (line in filtered.sortedBy { it.values[chosen] ?: Int.MAX_VALUE }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(drivers[line.index].chartLabel(), Modifier.weight(1f), color = lineColor(line.index))
            val value = line.values[chosen]
            if (!byPosition && value != null && value > fastest) Caption("+" + lapTime(value - fastest))
            Text(value?.let(::format) ?: "–")
        }
        line.readings[chosen]?.let { lap -> lapNotes(lap).takeIf { it.isNotBlank() }?.let { Caption(it) } }
    }
    if (laps.size > 1) Caption(stringResource(R.string.chart_hint))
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
                                 select: (Int) -> Unit): Modifier {
    fun androidx.compose.ui.input.pointer.PointerInputScope.lapAt(x: Float): Int {
        val left = axis + 10.dp.toPx()
        val fraction = (x - left) / (size.width - left - 12.dp.toPx()).coerceAtLeast(1f)
        return nearestLap(laps, first + ((last - first) * fraction.coerceIn(0f, 1f)).roundToInt())
    }
    return pointerInput(laps, axis, first, last) {
        detectTapGestures { select(lapAt(it.x)) }
    }.pointerInput(laps, axis, first, last) {
        detectHorizontalDragGestures { event, _ -> select(lapAt(event.position.x)) }
    }
}
