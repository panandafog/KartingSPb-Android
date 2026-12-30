package com.panandafog.karting

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews

internal enum class WidgetTarget { PROFILE, PROGRESS, RACE, RANK, KARTS, LIVE, DISPLAY, ENGINEER }

internal data class WidgetRequest(
    val instance: WidgetInstance,
    val target: WidgetTarget,
    val result: WidgetResult?,
    val sample: WidgetSample? = null
) {
    companion object {
        const val OPEN = "com.panandafog.karting.widget.OPEN"
        const val REFRESH = "com.panandafog.karting.widget.REFRESH"

        // MainActivity is exported. Only accept an action issued for an installed widget
        // in the current account and club. Never trust a pilot, race or URL from an intent.
        fun read(context: Context, intent: Intent): WidgetRequest? {
            if (intent.action != OPEN && intent.action != REFRESH) return null
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val kind = WidgetKind.installed(context, id) ?: return null
            val store = WidgetStore(context)
            val instance = store.instance(id, kind)
            if (intent.getStringExtra("query") != instance.query.key ||
                intent.getStringExtra("generation") != store.generation(instance.club)) return null
            val result = store.read(instance.query)?.shown(instance.options.limit)
            if (intent.action == REFRESH) return WidgetRequest(instance, WidgetTarget.PROFILE, result)
            val target = WidgetTarget.entries.firstOrNull { it.name == intent.getStringExtra("target") } ?: return null
            val allowed = when (target) {
                WidgetTarget.LIVE, WidgetTarget.DISPLAY, WidgetTarget.ENGINEER -> kind == WidgetKind.ACTIONS
                WidgetTarget.RANK -> kind == WidgetKind.RANK
                WidgetTarget.KARTS -> kind == WidgetKind.KARTS
                else -> kind.profile
            }
            if (!allowed) return null
            val sample = if (target == WidgetTarget.RACE) result?.stats?.samples?.singleOrNull {
                it.ms == intent.getIntExtra("ms", -1) &&
                    (it.at ?: -1L) == intent.getLongExtra("at", -1L) &&
                    it.label == intent.getStringExtra("label")
            } else null
            return WidgetRequest(instance, target, result, sample)
        }
    }
}

internal class WidgetLinks(private val context: Context, private val instance: WidgetInstance) {
    private val id = instance.id
    private val generation = WidgetStore(context).generation(instance.club)
    // Android ignores Intent extras when matching PendingIntents. A launcher may
    // still display yesterday's row when the same slot already holds a new race.
    // Don't retarget old buttons across refreshes, club switches or sign-ins.
    private val source = 31 * generation.hashCode() + instance.query.key.hashCode()
    private val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun intent(destination: Class<*>, action: String, path: String) =
        Intent(context, destination).setAction(action)
            .setData(Uri.Builder().scheme("karting-widget").authority(context.packageName)
                .appendPath(id.toString()).appendPath(path).build())
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)

    private fun Intent.bind() = putExtra("generation", generation).putExtra("query", instance.query.key)

    fun configure(): PendingIntent {
        val intent = intent(WidgetConfigureActivity::class.java, AppWidgetManager.ACTION_APPWIDGET_CONFIGURE, "configure")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, id, intent, flags)
    }

    fun refresh() = PendingIntent.getBroadcast(context, source,
        intent(instance.kind.receiver, WidgetRequest.REFRESH, "refresh").bind(), flags)

    fun open(target: WidgetTarget, sample: WidgetSample? = null, index: Int = 0): PendingIntent {
        val route = intent(MainActivity::class.java, WidgetRequest.OPEN, "$target/$index").bind()
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("target", target.name)
        if (sample != null) route.putExtra("at", sample.at ?: -1L).putExtra("ms", sample.ms).putExtra("label", sample.label)
        val key = 31 * source + (sample?.hashCode() ?: 0)
        return PendingIntent.getActivity(context, key, route, flags)
    }

    fun row(view: RemoteViews, sample: WidgetSample, index: Int) {
        view.setOnClickPendingIntent(R.id.widget_row, open(WidgetTarget.RACE, sample, index))
        view.setContentDescription(R.id.widget_row,
            context.getString(R.string.widget_open_race, sample.label + " · " + lapTime(sample.ms)))
    }
}
