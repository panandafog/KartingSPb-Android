package com.panandafog.karting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private typealias ChartAvatar = @Composable (Int, Modifier) -> Unit

@Composable
private fun Driver.chartLabel(lap: Lap? = null): String {
    if (anonymous) return resultLabel()
    // A missing number on a recorded crossing can mean a kart change.
    val number = if (lap?.live != null) lap.live.kart else kart
    return listOfNotNull(name.takeIf { it.isNotBlank() }, number?.let(::kartKey)?.let { "#$it" })
        .joinToString(" · ")
}

private const val TIME = -2
private const val POSITION = -1

internal fun IntArray.toggling(slot: Int) =
    if (slot in this) filterNot { it == slot }.toIntArray() else this + slot

@Composable
internal fun LapChart(drivers: List<Driver>, slots: List<Int> = drivers.indices.toList(), avatar: ChartAvatar? = null) {
    val metrics = remember(drivers) {
        buildList {
            if (drivers.any { d -> d.laps.any { it.chartTime != null } }) add(TIME)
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
    // Null follows new arrivals. An explicitly empty selection stays empty.
    var selected by rememberSaveable { mutableStateOf<IntArray?>(null) }
    val visible = remember(selected, slots) { selected?.toSet() ?: slots.toSet() }
    var cursor by rememberSaveable { mutableStateOf<Int?>(null) }
    val lines = if (includeMarked || clean.isEmpty()) all else clean
    val filtered = remember(lines, visible, slots) { lines.filter { slots[it.index] in visible } }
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
                    ChartPlot(drivers, filtered, mode, title(mode), cursor, { cursor = it }, ::color, avatar)
                } else if (visible.isNotEmpty()) Caption(stringResource(R.string.chart_no_values))
            } else if (published.isEmpty()) Caption(stringResource(R.string.chart_no_values))
            if (drivers.size > 1 || selected != null) {
                Caption(stringResource(R.string.chart_driver))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(slots.all { it in visible }, { selected = null }, { Text(stringResource(R.string.all)) })
                    FilterChip(visible.isEmpty(), { selected = intArrayOf() }, { Text(stringResource(R.string.chart_hide_all)) })
                    drivers.forEachIndexed { index, driver ->
                        if (!canChart(driver) && published.none { (_, rows) -> rows.any { it.index == index } }) return@forEachIndexed
                        val slot = slots[index]
                        val active = slot in visible
                        FilterChip(active, {
                            selected = (selected ?: slots.toIntArray()).toggling(slot)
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
                Text(stringResource(R.string.chart_fastest), style = MaterialTheme.typography.titleSmall)
                ChartRows(drivers, remember(filtered) { bestReadings(filtered) }, ::color, avatar)
            }
            val sectors = published.mapNotNull { (number, rows) ->
                val shown = rows.filter { slots[it.index] in visible }
                if (shown.isEmpty()) null else number to shown
            }
            if (sectors.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.chart_results_sectors), style = MaterialTheme.typography.titleMedium)
                Caption(stringResource(R.string.chart_no_lap))
                sectors.forEach { (number, rows) ->
                    Text(stringResource(R.string.report_sector, number), style = MaterialTheme.typography.titleSmall)
                    ChartRows(drivers, rows, ::color, avatar)
                }
            }
        }
    }
}

@Composable
private fun ChartRows(
    drivers: List<Driver>, readings: List<ChartReading>, color: (Int) -> Color,
    avatar: ChartAvatar?, mode: Int? = null
) {
    val position = mode == POSITION
    val scale = remember(readings) { PaceColors(readings.map { it.value }) }
    val light = MaterialTheme.colorScheme.surface.luminance() > .5f
    val digits = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum")
    for (row in readings) key(row.index) {
        val lap = row.result
        val driver = drivers[row.index]
        val line = color(row.index)
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (avatar != null) {
                avatar(row.index, Modifier.size(36.dp).border(2.dp, line, CircleShape).padding(4.dp))
            } else Box(Modifier.size(10.dp).background(line, CircleShape))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(driver.chartLabel(lap), style = MaterialTheme.typography.titleSmall)
                if (lap != null) {
                    if (mode == null) Caption(stringResource(R.string.lap) + " " + lap.number)
                    else ChartLapNotes(lap, mode)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                val tint = if (position) Color.Unspecified else scale[row.value]
                Text(if (position) "P${row.value}" else lapTime(row.value), style = digits,
                    color = if (light && tint != Color.Unspecified) lerp(tint, Color.Black, .5f) else tint)
                if (!position && row.value > readings.first().value) {
                    val delta = lapTime(row.value - readings.first().value)
                    val label = stringResource(R.string.chart_gap_to_best, delta)
                    Text("+$delta", Modifier.clearAndSetSemantics { contentDescription = label },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ChartLapNotes(lap: Lap, mode: Int) {
    val details = listOfNotNull(
        lap.chartPosition?.takeIf { mode != POSITION }?.let { "P$it" },
        lap.chartTime?.takeIf { mode != TIME }?.let { stringResource(R.string.chart_lap_time, lapTime(it)) },
        lapNotes(lap, includeKart = false, includeGaps = mode == POSITION || lap.chartPosition == null)
            .takeIf { it.isNotBlank() }
    )
    if (details.isNotEmpty()) Caption(details.joinToString(" · "))
    if (mode != POSITION && lap.sectors.any { (it ?: 0) > 0 }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            lap.sectors.forEachIndexed { index, ms ->
                if (ms != null && ms > 0) {
                    val label = stringResource(R.string.chart_sector_time, index + 1, lapTime(ms))
                    Text("S${index + 1} ${lapTime(ms)}", Modifier.clearAndSetSemantics { contentDescription = label },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (mode == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ChartPlot(
    drivers: List<Driver>, filtered: List<ChartLine>, mode: Int, metric: String,
    cursor: Int?, select: (Int) -> Unit, lineColor: (Int) -> Color, avatar: ChartAvatar?
) {
    val byPosition = mode == POSITION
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
    // Keep an explicit selection when a sector or driver has a gap at that lap.
    // The arrows still step between actual readings on either side of the gap.
    val chosen = cursor?.coerceIn(first, last) ?: last
    val current = laps.binarySearch(chosen)
    val previous = laps.getOrNull(if (current >= 0) current - 1 else -current - 2)
    val next = laps.getOrNull(if (current >= 0) current + 1 else -current - 1)
    val ticks = remember(min, max) { (0..4).map { min + ((max - min) * (it / 4.0)).roundToInt() }.distinct() }
    val marks = remember(first, last) { (0..5).map { first + ((last - first) * (it / 5.0)).roundToInt() }.distinct() }
    val yLabels = ticks.associateWith { axis.measure(format(it), style) }
    val start = stringResource(R.string.report_start)
    val xLabels = marks.associateWith { axis.measure(if (it == 0) start else it.toString(), style) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val marker = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().height(204.dp).semantics { contentDescription = metric }
        .chartCursor(axisWidth, first, last, select)) {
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
        IconButton({ previous?.let(select) }, enabled = previous != null) {
            Chevron(direction = ChevronDirection.BACK, description = stringResource(R.string.previous_lap))
        }
        Text(if (chosen == 0) start else stringResource(R.string.lap) + " " + chosen, style = MaterialTheme.typography.titleMedium)
        IconButton({ next?.let(select) }, enabled = next != null) {
            Chevron(direction = ChevronDirection.FORWARD, description = stringResource(R.string.chart_next))
        }
    }
    val readings = remember(filtered, chosen) { lapReadings(filtered, chosen) }
    if (readings.isEmpty()) Caption(stringResource(R.string.chart_empty_lap))
    else ChartRows(drivers, readings, lineColor, avatar, mode)
    if (byPosition) Caption(stringResource(R.string.chart_position_hint))
    if (laps.size > 1) Caption(stringResource(R.string.chart_hint))
}
internal fun chartLapAt(first: Int, last: Int, fraction: Float): Int =
    first + ((last - first) * fraction.coerceIn(0f, 1f)).roundToInt()

private fun Modifier.chartCursor(axis: Int, first: Int, last: Int,
                                 select: (Int) -> Unit): Modifier {
    fun androidx.compose.ui.input.pointer.PointerInputScope.lapAt(x: Float): Int {
        val left = axis + 10.dp.toPx()
        val fraction = (x - left) / (size.width - left - 12.dp.toPx()).coerceAtLeast(1f)
        return chartLapAt(first, last, fraction)
    }
    return pointerInput(axis, first, last) {
        detectTapGestures { select(lapAt(it.x)) }
    }.pointerInput(axis, first, last) {
        detectHorizontalDragGestures { event, _ -> select(lapAt(event.position.x)) }
    }
}
