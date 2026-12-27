package com.panandafog.karting

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

private fun Context.widgetPrefs() = getSharedPreferences("clubWidget", Context.MODE_PRIVATE)

private val detailedProviders = listOf(
    PaceClubStatsWidget::class.java, OverviewClubStatsWidget::class.java, LatestClubStatsWidget::class.java,
    ConsistencyClubStatsWidget::class.java, TopClubStatsWidget::class.java
)

private fun Context.widgetIds(manager: AppWidgetManager) =
    (listOf(ClubStatsWidget::class.java, WideClubStatsWidget::class.java) + detailedProviders).flatMap {
        manager.getAppWidgetIds(ComponentName(this, it)).asList()
    }

private fun Context.publishStats(stats: WidgetStats) {
    val prefs = widgetPrefs()
    if (WidgetStats.decode(prefs.getString("snapshot", null)) == stats) return
    prefs.edit { putString("snapshot", stats.encode()) }
    val manager = AppWidgetManager.getInstance(this)
    widgetIds(manager).forEach { renderStats(this, manager, it, stats) }
}

@Composable
internal fun SyncClubStats(book: PilotBook, primo: PrimoAccount) {
    val context = LocalContext.current.applicationContext
    val club = book.club
    val target = book.target
    val archive = if (target == null && club != Club.PRIMO) book.myArchiveId else null
    val directory = if (club == Club.PRIMO) primo.directory else null
    val restoring = club == Club.PRIMO && primo.saved && primo.ranking == null
    val box = if (target != null && book.account.club == target) book.account.profile else null
    val scope = book.account.sessionScope(club)
    fun history() = target?.let { book.account.historyPages[it] } ?: book.personalRaces
    fun cached(): WidgetStats? = when {
        target != null -> (book.account.cachedMember(target) ?: box)?.let { WidgetStats.box(club, it, history()) }
        directory != null -> directory.profilePages[PrimoProfileKey(null)]?.let(WidgetStats::primo)
        archive != null -> PublicSnapshots.profiles[club to archive]?.firstOrNull()?.let { WidgetStats.archive(club, it) }
        else -> null
    }
    var resume by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resume++ }
    // A profile may have been refreshed since resume. Pick it up before showing the launcher.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (!restoring && scope === book.account.sessionScope(club)) cached()?.let { context.publishStats(it) }
    }
    val linked = target != null || archive != null || directory != null || restoring
    var initialized by remember(book, directory, archive, restoring, scope, target) { mutableStateOf(false) }
    LaunchedEffect(book, target, scope, archive, directory, restoring, box, resume) {
        if (!initialized) {
            initialized = true
            val previous = WidgetStats.decode(context.widgetPrefs().getString("snapshot", null))
            if (!restoring || previous?.club != club) context.publishStats(cached() ?: WidgetStats(club, linked = linked))
        }
        if (!linked || restoring) return@LaunchedEffect
        val manager = AppWidgetManager.getInstance(context)
        val needHistory = target != null && book.account.historyPages[target] == null && book.personalRaces.isEmpty() &&
            detailedProviders.any { manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty() }
        cached()?.let {
            context.publishStats(it)
            if (!needHistory) return@LaunchedEffect
        }
        if (context.widgetIds(manager).isEmpty()) return@LaunchedEffect
        delay(600) // Let normal profile and Live requests populate their caches first.
        val stats = try {
            val loaded = cached()
            when {
                loaded != null && !needHistory -> loaded
                target != null -> {
                    val member = book.account.cachedMember(target) ?: box ?: book.account.member(target)
                    if (needHistory && history().isEmpty() && book.account.historyPages[target] == null) {
                        try {
                            book.account.historyPages.refresh(target) { book.account.history(target) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) { /* Keep the summary when history is unavailable. */ }
                    }
                    WidgetStats.box(club, member, history())
                }
                directory != null -> WidgetStats.primo(primo.profile(null))
                archive != null -> WidgetStats.archive(club, PublicTiming.profile(club, archive))
                else -> null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
        currentCoroutineContext().ensureActive()
        if (stats != null && scope === book.account.sessionScope(club)) context.publishStats(stats)
    }
}

open class ClubStatsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val stats = WidgetStats.decode(context.widgetPrefs().getString("snapshot", null))
        for (id in ids) renderStats(context, manager, id, stats)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        onUpdate(context, manager, intArrayOf(id))
    }
}

class WideClubStatsWidget : ClubStatsWidget()
class PaceClubStatsWidget : ClubStatsWidget()
class OverviewClubStatsWidget : ClubStatsWidget()
class LatestClubStatsWidget : ClubStatsWidget()
class ConsistencyClubStatsWidget : ClubStatsWidget()
class TopClubStatsWidget : ClubStatsWidget()

private fun renderStats(context: Context, manager: AppWidgetManager, id: Int, stats: WidgetStats?) {
    val options = manager.getAppWidgetOptions(id)
    val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
    val provider = manager.getAppWidgetInfo(id)?.provider?.className
    manager.updateAppWidget(id, clubStatsViews(context, stats, width, provider, height))
}

internal fun widgetIsWide(width: Int, provider: String?) =
    if (width > 0) width >= 225 else provider == WideClubStatsWidget::class.java.name

internal fun clubStatsViews(context: Context, stats: WidgetStats?, width: Int, provider: String? = null,
                            height: Int = 0): RemoteViews {
    val detail = detailedProviders.any { it.name == provider }
    val overview = provider == OverviewClubStatsWidget::class.java.name && height !in 1..229
    val compact = provider == LatestClubStatsWidget::class.java.name
    val wide = widgetIsWide(width, provider) || (detail && !compact && width == 0)
    val showTrend = detail && (compact || wide) && height !in 1..109 && stats?.samples?.isNotEmpty() == true
    val narrow = width in 1..144
    val views = RemoteViews(context.packageName, when {
        !showTrend -> R.layout.club_statistics
        compact -> R.layout.club_latest
        provider == TopClubStatsWidget::class.java.name -> R.layout.club_top
        overview -> R.layout.club_overview
        else -> R.layout.club_pace
    })
    val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
    val title = stats?.club?.let { club ->
        val name = context.getString(club.title)
        if (narrow || club == Club.PRIMO) name else context.getString(R.string.club, name)
    }
    views.setTextViewCompoundDrawablesRelative(R.id.widget_club, if (narrow) 0 else R.drawable.ic_race, 0, 0, 0)
    views.setTextViewText(R.id.widget_club, title ?: context.getString(R.string.app_name))
    if (showTrend) {
        when (provider) {
            LatestClubStatsWidget::class.java.name -> views.displayLatest(context, stats)
            TopClubStatsWidget::class.java.name -> views.displayTop(context, stats, height)
            ConsistencyClubStatsWidget::class.java.name -> views.displayTrend(context, stats, overview = false, consistency = true)
            else -> views.displayTrend(context, stats, overview)
        }
        return views
    }
    fun visible(view: Int, show: Boolean) = views.setViewVisibility(view, if (show) View.VISIBLE else View.GONE)
    visible(R.id.widget_empty, stats?.hasStats != true)
    visible(R.id.widget_data, stats?.hasStats == true)
    if (stats == null || !stats.hasStats) {
        val message = when {
            stats == null -> R.string.widget_open
            stats.linked -> R.string.empty
            else -> R.string.widget_profile
        }
        views.setTextViewText(R.id.widget_empty, context.getString(message))
    } else {
        val label = if (stats.club == Club.PRIMO) R.string.widget_latest else R.string.best
        views.setTextViewText(R.id.widget_best_label, context.getString(label))
        views.setTextViewText(R.id.widget_best, stats.best ?: "—")
        val races = stats.races?.let { context.getString(R.string.widget_races, it) }
        val extra = stats.wins?.let { context.getString(R.string.widget_wins, it) }
            ?: stats.laps?.let { context.getString(R.string.widget_laps, it) }
        visible(R.id.widget_metrics, wide && (races != null || extra != null))
        visible(R.id.widget_races, races != null)
        visible(R.id.widget_extra, extra != null)
        visible(R.id.widget_summary, !wide && (races != null || extra != null))
        views.setTextViewText(R.id.widget_races, races)
        views.setTextViewText(R.id.widget_extra, extra)
        views.setTextViewText(R.id.widget_summary, races ?: extra)
    }
    return views
}
