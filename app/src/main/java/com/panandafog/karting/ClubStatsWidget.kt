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
import org.json.JSONObject

// Only display fields for the last selected club. No account IDs or credentials.
internal data class WidgetStats(
    val club: Club, val best: String? = null, val races: String? = null, val wins: String? = null,
    val laps: String? = null, val linked: Boolean = false
) {
    val hasStats get() = best != null || races != null || laps != null || wins != null
    fun encode(): String = JSONObject().put("club", club.key).put("best", best).put("races", races)
        .put("wins", wins).put("laps", laps).put("linked", linked).toString()

    companion object {
        fun decode(raw: String?): WidgetStats? = runCatching {
            val obj = JSONObject(raw ?: return null)
            val club = Club.entries.first { it.key == obj.getString("club") }
            WidgetStats(club, obj.value("best"), obj.value("races"), obj.value("wins"), obj.value("laps"), obj.optBoolean("linked"))
        }.getOrNull()

        fun box(club: Club, profile: BoxProfile) = WidgetStats(club, profile.best, profile.races?.toString(),
            wins = profile.first?.toString(), linked = true)

        fun archive(club: Club, profile: PilotProfile) = WidgetStats(club,
            profile.heats.mapNotNull { displayedLap(it.best) }.minOrNull()?.let(::lapTime),
            profile.races?.toString(), laps = profile.laps?.toString(), linked = true)

        fun primo(profile: JSONObject) = WidgetStats(Club.PRIMO, profile.positive("lastBestLap")?.let(::lapTime),
            profile.value("races") ?: profile.value("sessions"), laps = profile.value("lapCount"), linked = true)
    }
}

private fun Context.widgetPrefs() = getSharedPreferences("clubWidget", Context.MODE_PRIVATE)

private fun Context.widgetIds(manager: AppWidgetManager) =
    listOf(ClubStatsWidget::class.java, WideClubStatsWidget::class.java).flatMap {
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
    fun cached(): WidgetStats? = when {
        target != null -> (book.account.cachedMember(target) ?: box)?.let { WidgetStats.box(club, it) }
        directory != null -> directory.profilePages[PrimoProfileKey(null)]?.let(WidgetStats::primo)
        archive != null -> PublicSnapshots.profiles[club to archive]?.firstOrNull()?.let { WidgetStats.archive(club, it) }
        else -> null
    }
    var resume by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resume++ }
    // A profile may have been refreshed since resume. Pick it up before showing the launcher.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (!restoring) cached()?.let { context.publishStats(it) }
    }
    val linked = target != null || archive != null || directory != null || restoring
    var initialized by remember(book, directory, archive, restoring) { mutableStateOf(false) }
    LaunchedEffect(book, archive, directory, restoring, box, resume) {
        if (!initialized) {
            initialized = true
            val previous = WidgetStats.decode(context.widgetPrefs().getString("snapshot", null))
            if (!restoring || previous?.club != club) context.publishStats(cached() ?: WidgetStats(club, linked = linked))
        }
        if (!linked || restoring) return@LaunchedEffect
        cached()?.let { context.publishStats(it); return@LaunchedEffect }
        if (context.widgetIds(AppWidgetManager.getInstance(context)).isEmpty()) return@LaunchedEffect
        delay(600) // Let normal profile and Live requests populate their caches first.
        val stats = try {
            cached() ?: when {
                target != null -> WidgetStats.box(club, book.account.member(target))
                directory != null -> WidgetStats.primo(primo.profile(null))
                archive != null -> WidgetStats.archive(club, PublicTiming.profile(club, archive))
                else -> null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
        currentCoroutineContext().ensureActive()
        if (stats != null) context.publishStats(stats)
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

private fun renderStats(context: Context, manager: AppWidgetManager, id: Int, stats: WidgetStats?) {
    val width = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val wide = if (width > 0) width >= 225 else manager.getAppWidgetInfo(id)?.provider?.className == WideClubStatsWidget::class.java.name
    val views = RemoteViews(context.packageName, R.layout.club_statistics)
    val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
    val title = stats?.club?.let { club ->
        val name = context.getString(club.title)
        if (club == Club.PRIMO) name else context.getString(R.string.club, name)
    }
    views.setTextViewText(R.id.widget_club, title ?: context.getString(R.string.app_name))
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
    manager.updateAppWidget(id, views)
}
