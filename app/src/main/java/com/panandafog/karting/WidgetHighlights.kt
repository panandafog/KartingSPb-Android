package com.panandafog.karting

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import java.util.Locale
import kotlin.math.roundToInt

internal fun RemoteViews.displayLatest(context: Context, stats: WidgetStats) {
    val last = stats.samples.last()
    val badge = last.position?.let { "P$it" } ?: last.kart?.let { "№$it" }
    val label = if (stats.club == Club.PRIMO) R.string.widget_last_lap else R.string.widget_latest
    setTextViewText(R.id.widget_best_label, context.getString(label))
    setTextViewText(R.id.widget_best, lapTime(last.ms))
    setTextViewText(R.id.widget_stamp, last.label)
    setViewVisibility(R.id.widget_place, if (badge == null) View.GONE else View.VISIBLE)
    setTextViewText(R.id.widget_place, badge)
}

internal fun RemoteViews.displayTop(context: Context, stats: WidgetStats, height: Int) {
    displaySeries(context, stats)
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
        addView(R.id.widget_podium, step)
    }
}

internal fun RemoteViews.displaySpread(context: Context, stats: WidgetStats) {
    val times = stats.samples.map { it.ms }
    val low = times.min()
    val high = times.max()
    val span = high - low
    val mint = 0xFF66E5C1.toInt()
    val pink = 0xFFFF7889.toInt()
    val accent = context.getColor(R.color.karting_accent)
    setTextViewText(R.id.widget_best_label, context.getString(R.string.widget_spread))
    setTextViewText(R.id.widget_best, String.format(Locale.ROOT, "%.3f", span / 1000.0))
    setTextViewText(R.id.widget_delta, context.getString(R.string.widget_average, stats.average))
    val best = lapTime(low)
    val worst = lapTime(high)
    val range = SpannableString(if (span == 0) best else "$best – $worst")
    range.setSpan(ForegroundColorSpan(mint), 0, best.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    if (span > 0) {
        range.setSpan(ForegroundColorSpan(pink), range.length - worst.length, range.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    setTextViewText(R.id.widget_average, range)

    val bars = createBitmap(320, 144)
    val canvas = Canvas(bars)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val start = (bars.width - 40 * times.size) / 2f
    times.forEachIndexed { index, ms ->
        val ratio = if (span == 0) 1f else (high - ms).toFloat() / span
        val x = start + 40 * index + 4
        paint.color = when (ms) {
            low -> mint
            high -> pink
            else -> accent
        }
        canvas.drawRoundRect(x, (1 - ratio) * 116, x + 32, 144f, 16f, 16f, paint)
    }
    setImageViewBitmap(R.id.widget_graph, bars)
}
