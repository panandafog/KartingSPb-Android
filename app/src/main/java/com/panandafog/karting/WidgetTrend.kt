package com.panandafog.karting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import java.util.Locale
import kotlin.math.abs

internal fun RemoteViews.displaySeries(context: Context, stats: WidgetStats) {
    val count = stats.samples.size
    setTextViewText(R.id.widget_series, if (stats.club == Club.PRIMO) context.getString(R.string.widget_laps, count.toString())
        else context.getString(R.string.widget_series, count))
}

internal fun RemoteViews.displayTrend(context: Context, stats: WidgetStats, overview: Boolean, consistency: Boolean = false) {
    val laps = stats.club == Club.PRIMO
    val samples = stats.samples
    val label = when {
        !overview && laps -> R.string.widget_last_lap
        !overview || laps -> R.string.widget_latest
        else -> R.string.best
    }
    setTextViewText(R.id.widget_best_label, context.getString(label))
    setTextViewText(R.id.widget_best, if (overview) stats.best ?: "—" else lapTime(samples.last().ms))
    displaySeries(context, stats)
    val showGraph = samples.size > 1
    setViewVisibility(R.id.widget_graph, if (showGraph) View.VISIBLE else View.GONE)
    setViewVisibility(R.id.widget_average, if (showGraph) View.VISIBLE else View.GONE)
    setViewVisibility(R.id.widget_hint, if (showGraph) View.GONE else View.VISIBLE)
    setContentDescription(R.id.widget_graph, samples.joinToString { lapTime(it.ms) })
    if (consistency && showGraph) {
        displaySpread(context, stats)
        return
    }
    setTextViewText(R.id.widget_average, stats.average?.let { context.getString(R.string.widget_average, it) })
    setImageViewBitmap(R.id.widget_graph, if (showGraph) sparkline(context, samples, overview) else null)
    if (!overview) {
        displayChange(context, samples, samples.lastIndex, true)
        return
    }
    fun metric(id: Int, labelId: Int, value: String?) {
        setViewVisibility(id, if (value == null) View.GONE else View.VISIBLE)
        setTextViewText(id, value?.let { context.getString(labelId, it) })
    }
    metric(R.id.widget_races, R.string.widget_races, stats.races)
    metric(R.id.widget_extra, if (stats.wins != null) R.string.widget_wins else R.string.widget_laps, stats.wins ?: stats.laps)
    metric(R.id.widget_places, if (laps) R.string.widget_position else R.string.widget_podiums, stats.lastRank ?: stats.podiums)
    removeAllViews(R.id.widget_recent)
    for (index in samples.indices.reversed().take(3)) {
        val sample = samples[index]
        val row = RemoteViews(context.packageName, R.layout.widget_result)
        row.setTextViewText(R.id.widget_stamp, sample.label)
        row.setTextViewText(R.id.widget_place, sample.position?.let { "P$it" } ?: sample.kart?.let { "№$it" })
        row.setTextViewText(R.id.widget_time, lapTime(sample.ms))
        row.displayChange(context, samples, index, false)
        addView(R.id.widget_recent, row)
    }
}

private fun RemoteViews.displayChange(context: Context, samples: List<WidgetSample>, index: Int, caption: Boolean) {
    if (index == 0) {
        setTextViewText(R.id.widget_delta, "")
        return
    }
    val difference = samples[index].ms - samples[index - 1].ms
    val sign = if (difference < 0) "−" else if (difference > 0) "+" else ""
    val change = sign + String.format(Locale.ROOT, "%.3f", abs(difference) / 1000.0)
    setTextViewText(R.id.widget_delta, if (caption) context.getString(R.string.widget_change, change) else change)
    setTextColor(R.id.widget_delta, when {
        difference < 0 -> 0xFF66E5C1.toInt()
        difference > 0 -> 0xFFFF7889.toInt()
        else -> 0xFFC2C3CC.toInt()
    })
}

// Only the curve is rasterized. Keep bitmap cost bounded even on very large launchers.
private fun sparkline(context: Context, samples: List<WidgetSample>, overview: Boolean): Bitmap {
    val bitmap = createBitmap(if (overview) 640 else 320, 144)
    val canvas = Canvas(bitmap)
    val slowest = samples.maxOf { it.ms }
    val range = slowest - samples.minOf { it.ms }
    val line = Path()
    val right = bitmap.width - 10f
    var y = 0f
    samples.forEachIndexed { index, sample ->
        val x = 10f + (right - 10f) * index / samples.lastIndex
        val ratio = if (range == 0) 0.5f else (slowest - sample.ms).toFloat() / range
        y = 10f + (1f - ratio) * (bitmap.height - 24)
        if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
    }
    val accent = context.getColor(R.color.karting_accent)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val bottom = bitmap.height.toFloat()
    paint.shader = LinearGradient(0f, 0f, 0f, bottom, intArrayOf(accent, accent and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
    paint.alpha = 100
    canvas.drawPath(Path(line).apply { lineTo(right, bottom); lineTo(10f, bottom); close() }, paint)
    paint.shader = null
    paint.color = accent
    paint.style = Paint.Style.STROKE
    paint.strokeJoin = Paint.Join.ROUND
    paint.strokeCap = Paint.Cap.ROUND
    paint.strokeWidth = 5f
    canvas.drawPath(line, paint)
    paint.style = Paint.Style.FILL
    canvas.drawCircle(right, y, 8f, paint)
    return bitmap
}
