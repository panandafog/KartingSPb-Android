package com.panandafog.karting

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews

// A launcher may inflate the same parcel in either theme. Bitmap pixels and
// ForegroundColorSpans cannot resolve resource qualifiers on their own.
internal class WidgetPalette(context: Context, night: Boolean) {
    val themed = context.createConfigurationContext(Configuration().apply {
        uiMode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    })
    val graph = if (night) R.id.widget_graph_night else R.id.widget_graph_day
    val change = if (night) R.id.widget_delta_night else R.id.widget_delta
    val caption = if (night) R.id.widget_average_night else R.id.widget_average
}

internal fun WidgetStats.seriesLabel(context: Context) =
    context.getString(if (lapSeries) R.string.laps else R.string.widget_series, samples.size)

internal fun WidgetStats.graphLabel(context: Context): String = if (samples.size < 2)
    context.getString(R.string.widget_open_graph) else context.getString(R.string.widget_graph_description,
        lapTime(samples.minOf { it.ms }), lapTime(samples.maxOf { it.ms }), average)

// Reserve the header, best time and plot first. Some hosts (including MIUI)
// report a grid slot up to 36 dp taller than the space the content receives.
// Each widget_result row needs another 22 dp.
internal fun recentWidgetRows(height: Int): Int = when {
    height == 0 -> 3
    height < 360 -> ((height - 208) / 22).coerceIn(0, 3)
    else -> (4 + (height - 360) / 42).coerceAtMost(8)
}

internal fun RemoteViews.displayTrend(context: Context, stats: WidgetStats, width: Int, height: Int,
                                      overview: Boolean, consistency: Boolean, latest: Boolean, style: WidgetStyle,
                                      links: WidgetLinks?) {
    val laps = stats.lapSeries
    val samples = stats.samples
    val showBest = overview && !latest
    val label = when {
        !showBest && laps -> R.string.widget_last_lap
        !showBest || laps -> R.string.widget_latest
        else -> R.string.best
    }
    setTextViewText(R.id.widget_best_label, context.getString(label))
    setTextViewText(R.id.widget_best, if (showBest) stats.best ?: "—" else lapTime(samples.last().ms))
    val compact = overview && width in 1..299
    if (overview) setTextViewText(R.id.widget_series, when {
        samples.isEmpty() -> null
        compact && !laps -> context.getString(R.string.widget_series_short, samples.size)
        else -> stats.seriesLabel(context)
    })
    setTextViewText(R.id.widget_hint, context.getString(if (samples.isEmpty()) stats.historyHint else R.string.widget_more))
    val showGraph = samples.size > 1
    setViewVisibility(R.id.widget_graph, if (showGraph) View.VISIBLE else View.GONE)
    setViewVisibility(if (overview) R.id.widget_average else R.id.widget_caption, if (showGraph) View.VISIBLE else View.GONE)
    setViewVisibility(R.id.widget_hint, if (showGraph) View.GONE else View.VISIBLE)
    setContentDescription(R.id.widget_graph, stats.graphLabel(context))
    visible(R.id.widget_change, showGraph && (!overview || width >= 246))
    val palettes = style.palettes
    if (consistency && showGraph) {
        displaySpread(context, stats, width, height, palettes)
        return
    }
    val average = stats.average?.let {
        if (compact) context.highlightValue(context.getString(R.string.widget_average_short, it), it)
        else context.widgetAverage(it)
    }
    for (palette in palettes) {
        setImageViewBitmap(palette.graph, if (showGraph) paceChart(palette.themed, samples, width, height, overview) else null)
        if (!overview) setTextViewText(palette.caption, average)
    }
    if (!overview) {
        displayChange(palettes, samples, samples.lastIndex, true)
        return
    }
    val delta = stats.change
    for (palette in palettes) {
        setTextViewText(palette.change, delta?.let {
            val value = widgetDelta(it)
            val label = when {
                width >= 374 -> context.getString(R.string.widget_change_period, value)
                compact && value.length > 6 -> value
                else -> "Δ $value"
            }
            palette.themed.highlightValue(label, value, differenceInk(it))
        })
    }
    setTextViewText(R.id.widget_average, average)
    displayMetrics(context, stats, wide = true, style = style, overview = true, capacity = if (height in 1..241) 2 else 4)
    removeAllViews(R.id.widget_recent)
    for (index in samples.indices.reversed().take(recentWidgetRows(height))) {
        val sample = samples[index]
        val row = RemoteViews(context.packageName, R.layout.widget_result)
        row.setTextViewText(R.id.widget_stamp, sample.label)
        row.setTextViewText(R.id.widget_place, listOfNotNull(
            sample.position?.let { "P$it" }, sample.kart?.let { "№$it" }
        ).joinToString("  "))
        row.setTextViewText(R.id.widget_time, lapTime(sample.ms))
        row.displayChange(palettes, samples, index, false)
        style.ink(row, R.color.widget_primary, R.id.widget_time, R.id.widget_place)
        style.ink(row, R.color.widget_secondary, R.id.widget_stamp)
        style.delta(row)
        links?.row(row, sample, index)
        addView(R.id.widget_recent, row)
    }
}

private fun RemoteViews.displayChange(palettes: List<WidgetPalette>, samples: List<WidgetSample>, index: Int, caption: Boolean) {
    if (index <= 0) {
        for (palette in palettes) setTextViewText(palette.change, "")
        return
    }
    val difference = samples[index].ms - samples[index - 1].ms
    val change = widgetDelta(difference)
    val ink = differenceInk(difference)
    for (palette in palettes) {
        val text = if (caption) palette.themed.getString(R.string.widget_change, change) else change
        setTextViewText(palette.change, palette.themed.highlightValue(text, change, ink))
    }
}

internal fun Context.widgetAverage(time: String) =
    highlightValue(getString(R.string.widget_average, time), time)

internal fun Context.highlightValue(text: String, value: String, color: Int? = null): SpannableString {
    val start = text.indexOf(value)
    return SpannableString(text).apply {
        if (color != null) setSpan(ForegroundColorSpan(getColor(color)), start, start + value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(StyleSpan(Typeface.BOLD), start, start + value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
