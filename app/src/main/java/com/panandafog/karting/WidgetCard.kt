package com.panandafog.karting

import android.content.Context
import android.text.format.DateFormat
import android.widget.RemoteViews
import java.time.Instant
import java.util.Date
import kotlin.math.roundToInt

internal class WidgetCard(
    private val context: Context,
    private val kind: WidgetKind,
    private val options: WidgetOptions,
    private val links: WidgetLinks?,
    private val width: Int,
    private val height: Int
) {
    private val style = WidgetStyle(context, options.theme)
    private val wide = widgetIsWide(width, kind.receiver.name) || (width == 0 && kind !in listOf(WidgetKind.SUMMARY, WidgetKind.LATEST))
    private val summary = kind == WidgetKind.SUMMARY || kind == WidgetKind.WIDE
    private val dense = height in 1..109 || (wide && height in 155..229)
    private val tall = height >= 224
    private val panelHeight = if (dense) height + 10 else height
    private val panelWidth = if (dense && width > 0) width + 8 else width

    private fun layout(stats: WidgetStats?, result: WidgetResult?): Int {
        val history = stats?.samples?.isNotEmpty() == true
        return when {
            kind == WidgetKind.ACTIONS -> if (tall) R.layout.club_actions_tall else R.layout.club_actions
            kind == WidgetKind.KARTS && !result?.karts.isNullOrEmpty() ->
                if (tall) R.layout.club_karts_tall else R.layout.club_karts
            (kind == WidgetKind.RANK && result?.rank != null) || (kind == WidgetKind.FORM && stats?.form != null) ->
                if (tall) R.layout.club_comparison_tall else R.layout.club_comparison
            !kind.profile || kind == WidgetKind.FORM || height in 1..99 -> R.layout.club_statistics
            kind == WidgetKind.LATEST && history && !wide -> R.layout.club_latest
            !wide -> R.layout.club_statistics
            kind == WidgetKind.OVERVIEW && height !in 1..159 && stats?.hasStats == true -> R.layout.club_overview
            !history -> R.layout.club_statistics
            kind == WidgetKind.TOP -> R.layout.club_top
            kind == WidgetKind.SPREAD -> R.layout.club_pace
            height >= 175 -> R.layout.club_overview
            summary -> R.layout.club_statistics
            else -> R.layout.club_pace
        }
    }

    fun render(stats: WidgetStats?, result: WidgetResult?): RemoteViews {
        val layout = layout(stats, result)
        val view = RemoteViews(context.packageName, layout)
        val density = context.resources.displayMetrics.density
        val x = ((if (dense || width in 1..144) 10 else 14) * density).roundToInt()
        val y = ((if (dense) 4 else 9) * density).roundToInt()
        view.setViewPadding(R.id.widget_root, x, y, x, y)
        header(view, stats, result, layout)
        when (layout) {
            R.layout.club_statistics -> summary(view, stats, result)
            R.layout.club_actions, R.layout.club_actions_tall -> actions(view)
            R.layout.club_comparison, R.layout.club_comparison_tall ->
                view.displayComparison(context, requireNotNull(stats), result?.rank?.takeIf { kind == WidgetKind.RANK },
                    panelWidth, panelHeight, style, tall)
            R.layout.club_karts, R.layout.club_karts_tall ->
                view.displayKarts(context, requireNotNull(result).karts, panelHeight, style, tall)
            R.layout.club_latest -> view.displayLatest(context, requireNotNull(stats))
            R.layout.club_top -> view.displayTop(context, requireNotNull(stats), panelHeight, style, links)
            else -> view.displayTrend(context, requireNotNull(stats), panelWidth, panelHeight,
                overview = layout == R.layout.club_overview, consistency = kind == WidgetKind.SPREAD,
                latest = kind == WidgetKind.LATEST, style = style, links = links)
        }
        if (links != null) {
            val rootAction = when (kind) {
                WidgetKind.ACTIONS -> WidgetTarget.LIVE
                WidgetKind.KARTS -> WidgetTarget.KARTS
                WidgetKind.RANK -> WidgetTarget.RANK
                WidgetKind.LATEST -> if (stats?.samples?.isNotEmpty() == true) WidgetTarget.RACE else WidgetTarget.PROFILE
                WidgetKind.FORM -> if (stats?.form != null) WidgetTarget.PROGRESS else WidgetTarget.PROFILE
                else -> WidgetTarget.PROFILE
            }
            val row = stats?.samples?.lastOrNull()?.takeIf { rootAction == WidgetTarget.RACE }
            view.setOnClickPendingIntent(R.id.widget_root, links.open(rootAction, row, stats?.samples?.lastIndex ?: 0))
            if (layout in listOf(R.layout.club_statistics, R.layout.club_pace, R.layout.club_overview,
                    R.layout.club_comparison, R.layout.club_comparison_tall)
                && kind.profile && !stats?.samples.isNullOrEmpty()) {
                view.setOnClickPendingIntent(R.id.widget_graph, links.open(WidgetTarget.PROGRESS))
            }
        }
        return style.apply(view, layout)
    }

    private fun header(view: RemoteViews, stats: WidgetStats?, result: WidgetResult?, layout: Int) {
        val club = stats?.club
        val actions = kind == WidgetKind.ACTIONS
        val narrow = width in 1..144
        val now = Instant.now().epochSecond
        val stale = result != null && result.updated > 0 && (result.failed || now - result.updated > 86_400L)
        val stamp = result?.updated?.takeIf { it > 0 }?.let {
            val format = if (now - it > 86_400L) java.text.SimpleDateFormat("dd.MM", context.resources.configuration.locales[0])
                else DateFormat.getTimeFormat(context)
            format.format(Date(it * 1000))
        }
        val period = options.period.label(kind, club ?: Club.PREMIUM)
        val info = when {
            actions -> null
            result?.loading == true -> context.getString(R.string.widget_refreshing)
            stale -> listOfNotNull(context.getString(if (result?.failed == true) R.string.widget_saved else R.string.widget_outdated),
                stamp?.takeIf { width >= 320 }).joinToString(" ")
            options.period != WidgetPeriod.ALL || kind == WidgetKind.RANK -> context.getString(period)
            layout == R.layout.club_pace || layout == R.layout.club_top -> stats?.seriesLabel(context)
            else -> stats?.category
        }
        val showInfo = info != null && width >= 242
        val showSettings = actions || width >= 285 || (wide && !showInfo)
        val title = if (club != null) {
            val name = context.getString(club.title)
            if (club == Club.PRIMO || width in 1..235 || (showInfo && width < 318)) name
            else context.getString(R.string.club, name)
        } else context.getString(R.string.app_name)
        view.setTextViewCompoundDrawablesRelative(R.id.widget_club, if (narrow) 0 else R.drawable.widget_flag, 0, 0, 0)
        view.setTextViewText(R.id.widget_club, title)
        view.visible(R.id.widget_header_info, showInfo)
        view.setTextViewText(R.id.widget_header_info, info)
        view.visible(R.id.widget_refresh, !actions)
        view.visible(R.id.widget_configure, showSettings)
        if (!actions) {
            val label = when {
                result?.loading == true -> context.getString(R.string.widget_refreshing)
                stamp != null -> context.getString(if (stale) R.string.widget_stale_sync else R.string.widget_last_sync, stamp)
                else -> null
            }
            view.setContentDescription(R.id.widget_refresh,
                listOfNotNull(context.getString(R.string.refresh), label).joinToString(". "))
            view.setInt(R.id.widget_refresh, "setImageAlpha", if (result?.loading == true) 100 else 255)
            view.setImageViewResource(R.id.widget_refresh, if (stale || result?.failed == true) R.drawable.widget_retry else R.drawable.refresh)
        }
        if (links != null) {
            view.setContentDescription(R.id.widget_club, "$title · ${context.getString(R.string.widget_settings)}")
            view.setOnClickPendingIntent(R.id.widget_club, links.configure())
            view.setOnClickPendingIntent(R.id.widget_configure, links.configure())
            if (!actions) view.setOnClickPendingIntent(R.id.widget_refresh, links.refresh())
        }
    }

    private fun summary(view: RemoteViews, stats: WidgetStats?, result: WidgetResult?) {
        val showData = stats?.hasStats == true && (summary || (kind.profile && kind != WidgetKind.FORM && stats.samples.isNotEmpty()))
        view.visible(R.id.widget_empty, !showData)
        view.visible(R.id.widget_data, showData)
        val hasRoom = if (wide) height !in 1..99 else height >= 164
        val chart = stats != null && showData && hasRoom && stats.samples.size > 1
        view.visible(R.id.widget_graph, chart)
        for (palette in style.palettes) {
            val graph = when {
                !chart -> null
                !wide && kind == WidgetKind.SPREAD -> spreadChart(palette.themed, stats.samples, panelWidth, panelHeight, fullWidth = true)
                !wide -> paceChart(palette.themed, stats.samples, panelWidth, panelHeight, overview = true, rows = 0)
                else -> paceChart(palette.themed, stats.samples, panelWidth,
                    if (panelHeight > 0) panelHeight / 2 + 20 else 110, false)
            }
            view.setImageViewBitmap(palette.graph, graph)
        }
        if (stats == null || !showData) {
            val message = when {
                stats == null -> context.getString(R.string.widget_open)
                result?.loading == true -> context.getString(R.string.widget_refreshing)
                result?.failed == true -> context.getString(R.string.widget_refresh_failed)
                kind == WidgetKind.KARTS -> context.getString(R.string.widget_kart_none)
                !stats.linked -> context.getString(R.string.widget_profile)
                kind == WidgetKind.RANK -> context.getString(R.string.widget_rank_none)
                kind == WidgetKind.FORM -> context.getString(R.string.widget_need_races, stats.samples.size)
                !summary -> context.getString(stats.historyHint)
                else -> context.getString(R.string.empty)
            }
            view.setTextViewText(R.id.widget_empty, message)
            if (links != null) view.setOnClickPendingIntent(R.id.widget_empty, when {
                result?.failed == true -> links.refresh()
                kind == WidgetKind.KARTS -> links.open(WidgetTarget.KARTS)
                kind == WidgetKind.RANK && stats?.linked == true -> links.open(WidgetTarget.RANK)
                else -> links.open(WidgetTarget.PROFILE)
            })
            view.visible(R.id.widget_summary, false)
            view.removeAllViews(R.id.widget_summary)
            view.removeAllViews(R.id.widget_metrics)
            view.setTextViewText(R.id.widget_best, null)
        } else {
            view.setTextViewText(R.id.widget_best_label, context.getString(if (stats.lapSeries) R.string.widget_latest else R.string.best))
            view.setTextViewText(R.id.widget_best, stats.best ?: "—")
            view.displayMetrics(context, stats, wide, style)
            if (chart) view.setContentDescription(R.id.widget_graph, stats.graphLabel(context))
        }
    }

    private fun actions(view: RemoteViews) {
        if (links == null) return
        view.setOnClickPendingIntent(R.id.widget_live, links.open(WidgetTarget.LIVE))
        view.setOnClickPendingIntent(R.id.widget_display, links.open(WidgetTarget.DISPLAY))
        view.setOnClickPendingIntent(R.id.widget_engineer, links.open(WidgetTarget.ENGINEER))
    }
}
