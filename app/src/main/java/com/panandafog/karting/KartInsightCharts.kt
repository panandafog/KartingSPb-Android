package com.panandafog.karting

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

private val cool = Color(0xff18aaa5)

@Composable
internal fun KartDailyChart(group: KartInsight) {
    val points = group.dailyBests
    if (points.size < 2) return
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale).withZone(ProgressRun.moscow) }
    fun label(point: KartDay) = date.format(Instant.ofEpochSecond(point.day))
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val focus = points.firstOrNull { it.day == selected } ?: points.last()
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val text = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val slow = points.maxOf { it.timeMS }.toDouble()
    val fast = group.fastestMS.toDouble()
    val padding = maxOf(60.0, (slow - fast) * 0.15)
    val lower = maxOf(0.0, fast - padding)
    val upper = slow + padding
    val labels = listOf(upper, (upper + lower) / 2, lower).map {
        measurer.measure(String.format(locale, if (upper - lower >= 1000) "%.1f" else "%.2f", it / 1000), text)
    }
    val margin = with(LocalDensity.current) { 7.dp.toPx() }
    val leading = labels.maxOf { it.size.width } + margin
    val span = (points.last().day - points.first().day).coerceAtLeast(1L)
    fun fraction(point: KartDay) = (point.day - points.first().day).toFloat() / span
    fun select(x: Float, width: Int) {
        val target = (x - leading) / (width - leading - margin).coerceAtLeast(1f)
        selected = points.minByOrNull { abs(fraction(it) - target) }?.day
    }

    Text(stringResource(R.string.kart_insights_daily), style = MaterialTheme.typography.titleSmall)
    ComparisonRow(label(focus), lapTime(focus.timeMS))
    val description = points.joinToString(". ") { label(it) + " · " + lapTime(it.timeMS) }
    Canvas(Modifier.fillMaxWidth().height(144.dp).semantics { contentDescription = description }
        .pointerInput(points, leading) { detectTapGestures { select(it.x, size.width) } }
        .pointerInput(points, leading) {
            detectHorizontalDragGestures { change, _ -> select(change.position.x, size.width) }
        }) {
        val bottom = size.height - margin
        fun y(value: Double) = margin + ((upper - value) / (upper - lower)).toFloat() * (bottom - margin)
        val width = (size.width - leading - margin).coerceAtLeast(1f)
        val data = points.map { Offset(leading + fraction(it) * width, y(it.timeMS.toDouble())) }
        labels.forEachIndexed { index, layout ->
            val y = margin + index * (bottom - margin) / 2
            drawText(layout, topLeft = Offset(0f, y - layout.size.height / 2))
            drawLine(colors.outlineVariant.copy(alpha = 0.6f), Offset(leading, y), Offset(leading + width, y))
        }
        val shade = Brush.verticalGradient(listOf(colors.primary.copy(alpha = .26f), Color.Transparent))
        for (i in 1 until data.size) {
            if (points[i].day - points[i - 1].day > 86400) continue
            val a = data[i - 1]
            val b = data[i]
            val area = Path().apply {
                moveTo(a.x, bottom)
                lineTo(a.x, a.y)
                lineTo(b.x, b.y)
                lineTo(b.x, bottom)
                close()
            }
            drawPath(area, shade)
            drawLine(colors.primary, a, b, 2.dp.toPx(), cap = StrokeCap.Round)
        }
        group.medianDailyBestMS?.let {
            drawLine(colors.onSurfaceVariant, Offset(leading, y(it)), Offset(leading + width, y(it)), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        }
        data.forEachIndexed { i, point ->
            val active = points[i] == focus
            if (active) drawCircle(colors.surfaceContainer, 7.dp.toPx(), point)
            drawCircle(colors.primary, if (active) 5.dp.toPx() else 3.dp.toPx(), point)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Caption(label(points.first()))
        Caption(label(points.last()))
    }
    group.medianDailyBestMS?.let {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.size(20.dp, 2.dp)) {
                drawLine(colors.onSurfaceVariant, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
            }
            ComparisonRow(stringResource(R.string.kart_insights_median), lapTime(it.roundToInt()))
        }
    }
    Caption(stringResource(R.string.kart_insights_chart_help))
}

@Composable
internal fun KartDeltaBar(label: String, gap: Double, limit: Double, emphasized: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal,
        fontFeatureSettings = "tnum")
    val measure = rememberTextMeasurer()
    val bold = style.copy(fontWeight = FontWeight.Bold)
    val density = LocalDensity.current
    val left = maxOf(44.dp, with(density) { measure.measure(label, bold).size.width.toDp() } + 4.dp)
    val digits = listOf(kartGap(-limit), kartGap(limit), kartGap(gap))
    val right = with(density) { digits.maxOf { measure.measure(it, bold).size.width }.toDp() } + 4.dp
    BoxWithConstraints(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
        .background(if (emphasized) colors.primary.copy(alpha = .12f) else Color.Transparent, RoundedCornerShape(8.dp))
        .padding(horizontal = 4.dp, vertical = if (emphasized) 6.dp else 0.dp)) {
        if (maxWidth < left + right + 64.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ComparisonRow(label, digits.last())
                DeltaTrack(gap, limit, Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.width(left), style = style, softWrap = false)
                DeltaTrack(gap, limit, Modifier.weight(1f))
                Text(digits.last(), Modifier.width(right), style = style, textAlign = TextAlign.End, softWrap = false)
            }
        }
    }
}

@Composable
private fun DeltaTrack(gap: Double, limit: Double, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.height(18.dp)) {
        val width = 8.dp.toPx().coerceAtMost(size.width)
        val midpoint = size.width / 2
        val span = (abs(gap) / maxOf(1.0, limit)).toFloat() * midpoint
        drawRoundRect(colors.onSurface.copy(alpha = .09f), Offset(0f, center.y - width / 2),
            Size(size.width, width), CornerRadius(width / 2))
        if (gap != 0.0) drawRoundRect(if (gap < 0) cool else colors.primary,
            Offset(if (gap < 0) midpoint - span else midpoint, center.y - width / 2),
            Size(span, width), CornerRadius(width / 2))
        drawLine(colors.onSurfaceVariant, Offset(midpoint, 0f), Offset(midpoint, size.height), 1.dp.toPx())
    }
}

@Composable
internal fun KartVoteBar(number: String, match: KartMatch) {
    val colors = MaterialTheme.colorScheme
    val title = stringResource(R.string.kart_votes_title)
    val summary = listOfNotNull(title, stringResource(R.string.direct_faster, number) + " " + match.wins,
        stringResource(R.string.direct_faster, match.opponent) + " " + match.losses,
        if (match.ties > 0) stringResource(R.string.direct_ties) + " " + match.ties else null).joinToString(". ")
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = summary },
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("№$number · ${match.wins}", style = MaterialTheme.typography.labelMedium)
            if (match.ties > 0) Text("= ${match.ties}", style = MaterialTheme.typography.labelMedium)
            Text("${match.losses} · №${match.opponent}", style = MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50))) {
            listOf(match.wins to colors.primary, match.ties to colors.outlineVariant, match.losses to cool)
                .forEach { (count, color) ->
                    if (count > 0) Spacer(Modifier.weight(count.toFloat()).fillMaxHeight().background(color))
                }
        }
    }
}

@Composable
internal fun KartGroupPlot(current: Double, values: List<Double>) {
    if (values.size < 3) return
    val first = values.min()
    val last = values.max()
    if (first >= last) return
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val margin = 9.dp.toPx()
            val width = (size.width - 2 * margin).coerceAtLeast(0f)
            fun x(value: Double) = margin + width * ((value - first) / (last - first)).toFloat()
            drawLine(colors.outlineVariant, Offset(margin, center.y), Offset(margin + width, center.y), 2.dp.toPx())
            drawLine(colors.onSurfaceVariant, Offset(x(0.0), 0f), Offset(x(0.0), size.height), 1.dp.toPx())
            values.forEach { value ->
                if (value != current) drawCircle(colors.onSurfaceVariant.copy(alpha = .7f), 3.dp.toPx(), Offset(x(value), center.y))
            }
            val focus = Offset(x(current), center.y)
            drawCircle(colors.primary.copy(alpha = .25f), margin, focus)
            drawCircle(colors.primary, 6.dp.toPx(), focus)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.kart_group_faster, kartPercent(first)), Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall)
            Text(stringResource(R.string.kart_group_slower, kartPercent(last)), Modifier.weight(1f),
                textAlign = TextAlign.End, style = MaterialTheme.typography.labelSmall)
        }
        Caption(stringResource(R.string.kart_group_help))
    }
}
