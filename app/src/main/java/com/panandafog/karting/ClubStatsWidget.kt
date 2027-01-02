package com.panandafog.karting

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews

open class ClubStatsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val store = WidgetStore(context)
        val kind = WidgetKind.find(javaClass.name) ?: return
        for (id in ids) {
            WidgetUpdates.bind(context, store.instance(id, kind))
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        val instance = WidgetStore(context).instance(id, WidgetKind.find(javaClass.name) ?: return)
        WidgetUpdates.render(context, instance)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WidgetRequest.REFRESH) return super.onReceive(context, intent)
        val instance = WidgetRequest.read(context, intent)?.instance ?: return
        if (instance.kind.receiver == javaClass && instance.kind != WidgetKind.ACTIONS) {
            WidgetUpdates.schedule(context, instance.club, manual = instance)
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val store = WidgetStore(context)
        ids.forEach(store::delete)
    }

    override fun onRestored(context: Context, oldIds: IntArray, ids: IntArray) {
        WidgetStore(context).restore(oldIds, ids)
    }
}

class WideClubStatsWidget : ClubStatsWidget()
class PaceClubStatsWidget : ClubStatsWidget()
class OverviewClubStatsWidget : ClubStatsWidget()
class LatestClubStatsWidget : ClubStatsWidget()
class ConsistencyClubStatsWidget : ClubStatsWidget()
class TopClubStatsWidget : ClubStatsWidget()
class FormClubStatsWidget : ClubStatsWidget()
class RankClubStatsWidget : ClubStatsWidget()
class KartsClubStatsWidget : ClubStatsWidget()
class ActionsClubStatsWidget : ClubStatsWidget()

internal fun renderStats(context: Context, instance: WidgetInstance, data: WidgetResult) {
    val manager = AppWidgetManager.getInstance(context)
    val options = manager.getAppWidgetOptions(instance.id)
    val provider = instance.kind.receiver.name
    try {
        manager.updateAppWidget(instance.id, clubWidgetLayouts(context, data.stats, options, provider, instance, data))
    } catch (_: IllegalArgumentException) {
        // Some launchers enforce a tighter bitmap budget. Keep a usable card without charts.
        val light = data.copy(stats = data.stats.copy(samples = emptyList()))
        val views = clubWidgetLayouts(context, light.stats, options, provider, instance, light)
        try {
            manager.updateAppWidget(instance.id, views)
        } catch (_: IllegalArgumentException) {
            // The host may have removed the instance while it was being updated.
        }
    }
}

internal fun clubWidgetLayouts(
    context: Context, stats: WidgetStats?, options: Bundle, provider: String?,
    instance: WidgetInstance? = null, result: WidgetResult? = null
): RemoteViews {
    // Launchers report the narrowest width and shortest height in different orientations.
    val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
    val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH).coerceAtLeast(width)
    val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).coerceAtLeast(height)
    val portrait = clubStatsViews(context, stats, width, provider, maxHeight, instance, result)
    if (maxWidth == width && maxHeight == height) return portrait
    return RemoteViews(clubStatsViews(context, stats, maxWidth, provider, height, instance, result), portrait)
}

internal fun widgetIsWide(width: Int, provider: String?) = when {
    width <= 0 -> provider == WideClubStatsWidget::class.java.name
    provider != null && provider != ClubStatsWidget::class.java.name -> width >= 212
    else -> width >= 225
}

internal fun clubStatsViews(
    context: Context, stats: WidgetStats?, width: Int, provider: String? = null, height: Int = 0,
    instance: WidgetInstance? = null, result: WidgetResult? = null
): RemoteViews {
    val kind = instance?.kind ?: WidgetKind.find(provider) ?: WidgetKind.SUMMARY
    val opts = instance?.options ?: WidgetOptions().forKind(kind)
    val links = instance?.takeIf { it.id != AppWidgetManager.INVALID_APPWIDGET_ID }?.let { WidgetLinks(context, it) }
    val card = WidgetCard(context, kind, opts, links, width, height)
    return card.render(stats, result)
}
