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
import java.util.Locale
import kotlin.math.abs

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

internal fun RemoteViews.displaySeries(context: Context, stats: WidgetStats) {
    val count = stats.samples.size
    setTextViewText(R.id.widget_series, if (stats.club == Club.PRIMO) context.getString(R.string.laps, count)
        else context.getString(R.string.widget_series, count))
}

internal fun RemoteViews.displayTrend(context: Context, stats: WidgetStats, width: Int, height: Int,
                                      overview: Boolean, consistency: Boolean = false) {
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
    setViewVisibility(if (overview) R.id.widget_average else R.id.widget_caption, if (showGraph) View.VISIBLE else View.GONE)
    setViewVisibility(R.id.widget_hint, if (showGraph) View.GONE else View.VISIBLE)
    setContentDescription(R.id.widget_graph, samples.joinToString { lapTime(it.ms) })
    if (!overview) setViewVisibility(R.id.widget_change, if (showGraph) View.VISIBLE else View.GONE)
    val palettes = listOf(WidgetPalette(context, false), WidgetPalette(context, true))
    if (consistency && showGraph) {
        displaySpread(context, stats, width, height, palettes)
        return
    }
    val average = stats.average?.let { context.widgetAverage(it) }
    for (palette in palettes) {
        setImageViewBitmap(palette.graph, if (showGraph) paceChart(palette.themed, samples, width, height, overview) else null)
        if (!overview) setTextViewText(palette.caption, average)
    }
    if (!overview) {
        displayChange(palettes, samples, samples.lastIndex, true)
        return
    }
    setTextViewText(R.id.widget_average, average)
    displayMetrics(context, stats, wide = true, overview = true)
    removeAllViews(R.id.widget_recent)
    for (index in samples.indices.reversed().take(3)) {
        val sample = samples[index]
        val row = RemoteViews(context.packageName, R.layout.widget_result)
        row.setTextViewText(R.id.widget_stamp, sample.label)
        row.setTextViewText(R.id.widget_place, listOfNotNull(
            sample.position?.let { "P$it" }, sample.kart?.let { "№$it" }
        ).joinToString("  "))
        row.setTextViewText(R.id.widget_time, lapTime(sample.ms))
        row.displayChange(palettes, samples, index, false)
        addView(R.id.widget_recent, row)
    }
}

private fun RemoteViews.displayChange(palettes: List<WidgetPalette>, samples: List<WidgetSample>, index: Int, caption: Boolean) {
    if (index == 0) {
        for (palette in palettes) setTextViewText(palette.change, "")
        return
    }
    val difference = samples[index].ms - samples[index - 1].ms
    val sign = if (difference < 0) "−" else if (difference > 0) "+" else ""
    val change = sign + String.format(Locale.ROOT, "%.3f", abs(difference) / 1000.0)
    val ink = when {
        difference < 0 -> R.color.widget_faster
        difference > 0 -> R.color.widget_slower
        else -> R.color.widget_secondary
    }
    for (palette in palettes) {
        val text = if (caption) palette.themed.getString(R.string.widget_change, change) else change
        setTextViewText(palette.change, palette.themed.highlightValue(text, change, ink))
    }
}

internal fun Context.widgetAverage(time: String) =
    highlightValue(getString(R.string.widget_average, time), time)

private fun Context.highlightValue(text: String, value: String, color: Int? = null): SpannableString {
    val start = text.indexOf(value)
    return SpannableString(text).apply {
        if (color != null) setSpan(ForegroundColorSpan(getColor(color)), start, start + value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(StyleSpan(Typeface.BOLD), start, start + value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
