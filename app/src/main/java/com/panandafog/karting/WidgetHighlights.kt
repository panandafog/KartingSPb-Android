package com.panandafog.karting

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import java.util.Locale
import kotlin.math.roundToInt

internal fun RemoteViews.displayLatest(context: Context, stats: WidgetStats) {
    val last = stats.samples.last()
    val badge = last.position?.let { "P$it" } ?: last.kart?.let { "№$it" }
    val label = if (stats.lapSeries) R.string.widget_last_lap else R.string.widget_latest
    setTextViewText(R.id.widget_best_label, context.getString(label))
    setTextViewText(R.id.widget_best, lapTime(last.ms))
    setTextViewText(R.id.widget_stamp, last.label)
    setViewVisibility(R.id.widget_place, if (badge == null) View.GONE else View.VISIBLE)
    setTextViewText(R.id.widget_place, badge)
}

internal fun RemoteViews.displayTop(context: Context, stats: WidgetStats, height: Int, style: WidgetStyle, links: WidgetLinks?) {
    removeAllViews(R.id.widget_podium)
    // Keep the most recent result first for identical times.
    val top = stats.samples.asReversed().sortedBy { it.ms }.take(3)
    val colors = listOf(R.drawable.widget_first, R.drawable.widget_second, R.drawable.widget_third)
    // Keep room for the timestamp and time at minimum height. Grow the podium on taller launchers.
    val rise = ((height - 110) / 5f).coerceIn(0f, 18f)
    for (index in listOf(1, 0, 2)) {
        val sample = top.getOrNull(index) ?: continue
        val step = RemoteViews(context.packageName, R.layout.widget_step)
        step.setTextViewText(R.id.widget_stamp, sample.label)
        step.setTextViewText(R.id.widget_time, lapTime(sample.ms))
        step.setTextViewText(R.id.widget_place, (index + 1).toString())
        step.setInt(R.id.widget_place, "setBackgroundResource", colors[index])
        val inset = 5 - index * 2 + rise * (1f - 0.4f * index)
        val padding = (inset * context.resources.displayMetrics.density).roundToInt()
        step.setViewPadding(R.id.widget_place, 0, padding, 0, padding)
        style.ink(step, R.color.widget_primary, R.id.widget_time)
        style.ink(step, R.color.widget_secondary, R.id.widget_stamp)
        links?.row(step, sample, stats.samples.lastIndexOf(sample))
        addView(R.id.widget_podium, step)
    }
}

internal fun RemoteViews.displaySpread(context: Context, stats: WidgetStats, width: Int, height: Int,
                                       palettes: List<WidgetPalette>) {
    val times = stats.samples.map { it.ms }
    val low = times.min()
    val high = times.max()
    val span = high - low
    setTextViewText(R.id.widget_best_label, context.getString(R.string.widget_spread))
    setTextViewText(R.id.widget_best, String.format(Locale.ROOT, "%.3f", span / 1000.0))
    val average = stats.average?.let { context.widgetAverage(it) }
    val best = lapTime(low)
    val worst = lapTime(high)
    for (palette in palettes) {
        val mint = palette.themed.getColor(R.color.widget_faster)
        val pink = palette.themed.getColor(R.color.widget_slower)
        val range = SpannableString(if (span == 0) best else "$best – $worst")
        range.setSpan(ForegroundColorSpan(mint), 0, best.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (span > 0) {
            range.setSpan(ForegroundColorSpan(pink), range.length - worst.length, range.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        setTextViewText(palette.change, average)
        setTextViewText(palette.caption, range)
        setImageViewBitmap(palette.graph, spreadChart(palette.themed, stats.samples, width, height))
    }
}
