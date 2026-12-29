package com.panandafog.karting

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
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
import kotlin.math.roundToInt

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
    // Charts and formatted strings are part of the RemoteViews payload, even when times haven't changed.
    val config = resources.configuration
    val appearance = "${config.uiMode and Configuration.UI_MODE_NIGHT_MASK}:${config.locales.toLanguageTags()}"
    if (prefs.getString("appearance", null) == appearance && WidgetStats.decode(prefs.getString("snapshot", null)) == stats) return
    prefs.edit {
        putString("snapshot", stats.encode())
        putString("appearance", appearance)
    }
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
    val provider = manager.getAppWidgetInfo(id)?.provider?.className
    manager.updateAppWidget(id, clubWidgetLayouts(context, stats, options, provider))
}

internal fun clubWidgetLayouts(context: Context, stats: WidgetStats?, options: Bundle, provider: String?): RemoteViews {
    // Launchers report the narrowest width and shortest height in different orientations.
    val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
    val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH).coerceAtLeast(width)
    val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).coerceAtLeast(height)
    val portrait = clubStatsViews(context, stats, width, provider, maxHeight)
    if (maxWidth == width && maxHeight == height) return portrait
    return RemoteViews(clubStatsViews(context, stats, maxWidth, provider, height), portrait)
}

internal fun widgetIsWide(width: Int, provider: String?) =
    when {
        width <= 0 -> provider == WideClubStatsWidget::class.java.name
        provider == WideClubStatsWidget::class.java.name || detailedProviders.any { it.name == provider } -> width >= 212
        else -> width >= 225
    }

internal fun clubStatsViews(context: Context, stats: WidgetStats?, width: Int, provider: String? = null,
                            height: Int = 0): RemoteViews {
    val detail = detailedProviders.any { it.name == provider }
    val overview = provider == OverviewClubStatsWidget::class.java.name && height !in 1..209
    val compact = provider == LatestClubStatsWidget::class.java.name
    val wide = widgetIsWide(width, provider) || (detail && !compact && width == 0)
    val showTrend = detail && (compact || wide) && height !in 1..99 && stats?.samples?.isNotEmpty() == true
    val narrow = width in 1..144
    val views = RemoteViews(context.packageName, when {
        !showTrend -> R.layout.club_statistics
        compact -> R.layout.club_latest
        provider == TopClubStatsWidget::class.java.name -> R.layout.club_top
        overview -> R.layout.club_overview
        else -> R.layout.club_pace
    })
    // Some dense grids report less space than the provider minimum after launcher insets.
    val dense = height in 1..109 || (overview && height in 210..229)
    // Always reset the insets when the launcher reuses a view after resizing.
    val density = context.resources.displayMetrics.density
    val x = ((if (dense) 10 else 14) * density).roundToInt()
    val y = ((if (dense) 4 else 9) * density).roundToInt()
    views.setViewPadding(R.id.widget_root, x, y, x, y)
    val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
    val title = stats?.club?.let { club ->
        val name = context.getString(club.title)
        if (narrow || club == Club.PRIMO) name else context.getString(R.string.club, name)
    }
    views.setTextViewCompoundDrawablesRelative(R.id.widget_club, if (narrow) 0 else R.drawable.widget_flag, 0, 0, 0)
    views.setTextViewText(R.id.widget_club, title ?: context.getString(R.string.app_name))
    if (showTrend) {
        val panelHeight = if (dense) height + 10 else height
        val panelWidth = if (dense && width > 0) width + 8 else width
        when (provider) {
            LatestClubStatsWidget::class.java.name -> views.displayLatest(context, stats)
            TopClubStatsWidget::class.java.name -> views.displayTop(context, stats, panelHeight)
            else -> views.displayTrend(context, stats, panelWidth, panelHeight, overview,
                consistency = provider == ConsistencyClubStatsWidget::class.java.name)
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
        // A launcher may reapply the new payload to the previous account's view.
        visible(R.id.widget_summary, false)
        views.removeAllViews(R.id.widget_summary)
        views.removeAllViews(R.id.widget_metrics)
        views.setTextViewText(R.id.widget_best, null)
    } else {
        val label = if (stats.club == Club.PRIMO) R.string.widget_latest else R.string.best
        views.setTextViewText(R.id.widget_best_label, context.getString(label))
        views.setTextViewText(R.id.widget_best, stats.best ?: "—")
        views.displayMetrics(context, stats, wide)
    }
    return views
}

internal fun RemoteViews.displayMetrics(context: Context, stats: WidgetStats, wide: Boolean, overview: Boolean = false) {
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
        setViewVisibility(R.id.widget_metrics, if (showColumn) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_rule, if (showColumn) View.VISIBLE else View.GONE)
        setViewVisibility(R.id.widget_summary, if (!wide && metrics.isNotEmpty()) View.VISIBLE else View.GONE)
        removeAllViews(R.id.widget_summary)
    }
    removeAllViews(R.id.widget_metrics)
    for ((label, value) in if (wide) metrics else metrics.take(1)) {
        val row = RemoteViews(context.packageName, R.layout.widget_metric)
        row.setTextViewText(R.id.widget_label, context.getString(label))
        row.setTextViewText(R.id.widget_value, value)
        addView(target, row)
    }
}
