package com.panandafog.karting

import android.content.Context
import android.widget.RemoteViews
import java.util.Locale
import kotlin.math.abs

private fun RemoteViews.metric(context: Context, target: Int, label: Int, value: String, style: WidgetStyle) {
    val row = RemoteViews(context.packageName, R.layout.widget_metric)
    row.setTextViewText(R.id.widget_label, context.getString(label))
    row.setTextViewText(R.id.widget_value, value)
    style.ink(row, R.color.widget_primary, R.id.widget_value)
    style.ink(row, R.color.widget_secondary, R.id.widget_label)
    addView(target, row)
}

internal fun RemoteViews.displayMetrics(context: Context, stats: WidgetStats, wide: Boolean, style: WidgetStyle,
                                        overview: Boolean = false, capacity: Int = 5) {
    val metrics = listOfNotNull(
        stats.races?.let { R.string.widget_races to it },
        stats.wins?.let { R.string.wins to it },
        stats.laps?.let { R.string.widget_laps to it },
        stats.podiums?.takeIf { overview }?.let { R.string.podiums to it },
        stats.lastRank?.takeIf { overview }?.let { R.string.widget_position to it }
    )
    val target = if (wide) R.id.widget_metrics else R.id.widget_summary
    if (!overview) {
        val showColumn = wide && metrics.isNotEmpty()
        visible(R.id.widget_metrics, showColumn)
        visible(R.id.widget_rule, showColumn)
        visible(R.id.widget_summary, !wide && metrics.isNotEmpty())
        removeAllViews(R.id.widget_summary)
    }
    removeAllViews(R.id.widget_metrics)
    for ((label, value) in metrics.take(if (wide) capacity else 1)) metric(context, target, label, value, style)
}

internal fun RemoteViews.displayComparison(context: Context, stats: WidgetStats, rank: WidgetRank?,
                                          width: Int, height: Int, style: WidgetStyle, tall: Boolean) {
    removeAllViews(R.id.widget_metrics)
    val color: Int
    val change: String
    val small = !tall && width > 0 && width / context.resources.configuration.fontScale < 280
    if (rank != null) {
        setTextViewText(R.id.widget_best_label, context.getString(R.string.widget_rank))
        setTextViewText(R.id.widget_best, "#${rank.place}")
        val gain = rank.gain
        change = when {
            gain == null -> context.getString(R.string.widget_rank_first)
            gain == 0 -> context.getString(R.string.widget_rank_same)
            gain > 0 -> "↑ $gain"
            else -> "↓ ${abs(gain)}"
        }
        color = differenceInk(-(gain ?: 0))
        metric(context, R.id.widget_metrics, if (small) R.string.widget_best_short else R.string.best, lapTime(rank.best), style)
        rank.gap?.let { gap ->
            if (rank.place == 1) metric(context, R.id.widget_metrics, R.string.widget_leader, "★", style)
            else {
                if (tall && gap in 0 until rank.best) {
                    metric(context, R.id.widget_metrics, R.string.widget_leader_lap, lapTime(rank.best - gap), style)
                }
                metric(context, R.id.widget_metrics, if (small) R.string.widget_gap_short else R.string.widget_to_leader,
                    widgetDelta(gap), style)
            }
        }
        visible(R.id.widget_graph, false)
    } else {
        val form = requireNotNull(stats.form)
        val message = when {
            form.delta < 0 -> R.string.widget_faster
            form.delta > 0 -> R.string.widget_slower
            else -> R.string.widget_equal
        }
        setTextViewText(R.id.widget_best_label, context.getString(R.string.widget_form))
        setTextViewText(R.id.widget_best, context.getString(R.string.widget_elapsed, widgetDelta(form.delta)))
        color = differenceInk(form.delta)
        change = context.getString(message)
        metric(context, R.id.widget_metrics, if (small) R.string.widget_recent_short else R.string.widget_last_four,
            lapTime(form.current), style)
        metric(context, R.id.widget_metrics, if (small) R.string.widget_prior_short else R.string.widget_prev_four,
            lapTime(form.previous), style)
        val graph = height == 0 || height >= 130
        visible(R.id.widget_graph, graph)
        setContentDescription(R.id.widget_graph, stats.graphLabel(context))
        for (palette in style.palettes) {
            setImageViewBitmap(palette.graph, if (!graph) null else
                paceChart(palette.themed, stats.samples.takeLast(8), width, height - if (tall) 102 else 33, tall, rows = 0))
        }
    }
    for (palette in style.palettes) {
        setTextViewText(palette.change, palette.themed.highlightValue(change, change, color))
    }
}

internal fun RemoteViews.displayKarts(context: Context, karts: List<WidgetKart>, height: Int, style: WidgetStyle, tall: Boolean) {
    val adjusted = karts.first().pace != null
    val method = if (adjusted) R.string.widget_kart_adjusted else R.string.widget_kart_average
    setTextViewText(R.id.widget_best_label, context.getString(method))
    removeAllViews(R.id.widget_podium)
    for (pick in karts) {
        val item = RemoteViews(context.packageName, if (tall) R.layout.widget_kart_tall else R.layout.widget_kart)
        item.setTextViewText(R.id.widget_time, "№${pick.number}")
        val pace = pick.pace?.let { String.format(context.resources.configuration.locales[0], "%+.1f%%", it) }
            ?: pick.average?.let(::lapTime)
        item.setTextViewText(R.id.widget_place, pace)
        val unit = if (adjusted) R.string.widget_kart_drivers else R.string.widget_kart_races
        item.visible(R.id.widget_stamp, pick.count > 0 && height !in 1..129)
        item.setTextViewText(R.id.widget_stamp, context.getString(unit, pick.count))
        style.ink(item, R.color.widget_accent_ink, R.id.widget_time)
        style.ink(item, R.color.widget_secondary, R.id.widget_stamp)
        style.ink(item, R.color.widget_primary, R.id.widget_place)
        addView(R.id.widget_podium, item)
    }
}

internal fun widgetDelta(ms: Int) = (if (ms < 0) "−" else if (ms > 0) "+" else "") +
    String.format(Locale.ROOT, "%.3f", abs(ms) / 1000.0)

internal fun differenceInk(ms: Int) = when {
    ms < 0 -> R.color.widget_faster
    ms > 0 -> R.color.widget_slower
    else -> R.color.widget_secondary
}
