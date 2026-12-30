package com.panandafog.karting

import android.content.Context
import android.view.View
import android.widget.RemoteViews

internal fun RemoteViews.visible(id: Int, visible: Boolean) =
    setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)

// System mode leaves XML color resources and night qualifiers to the launcher. In
// fixed mode only send one chart, and force the matching text and background too.
internal class WidgetStyle(private val context: Context, private val theme: WidgetTheme) {
    val palettes = when (theme) {
        WidgetTheme.SYSTEM -> listOf(WidgetPalette(context, false), WidgetPalette(context, true))
        else -> listOf(WidgetPalette(context, theme == WidgetTheme.DARK))
    }
    private val fixed = palettes.singleOrNull()?.themed
    private val dark = theme == WidgetTheme.DARK

    fun ink(view: RemoteViews, color: Int, vararg fields: Int) {
        val value = fixed?.getColor(color) ?: return
        for (field in fields) view.setTextColor(field, value)
    }

    fun pair(view: RemoteViews, day: Int, night: Int) {
        if (fixed != null) {
            view.visible(day, !dark)
            view.visible(night, dark)
        }
    }

    fun delta(view: RemoteViews) {
        ink(view, R.color.widget_secondary, R.id.widget_delta, R.id.widget_delta_night)
        pair(view, R.id.widget_delta, R.id.widget_delta_night)
    }

    fun apply(view: RemoteViews, layout: Int): RemoteViews {
        val colors = fixed ?: return view
        view.setInt(R.id.widget_root, "setBackgroundResource",
            if (dark) R.drawable.widget_background_dark else R.drawable.widget_background_light)
        ink(view, R.color.widget_primary, R.id.widget_club)
        ink(view, R.color.widget_secondary, R.id.widget_header_info)
        for (id in listOf(R.id.widget_configure, R.id.widget_refresh)) {
            view.setInt(id, "setColorFilter", colors.getColor(R.color.widget_secondary))
        }
        if (layout == R.layout.club_actions) {
            ink(view, R.color.widget_primary, R.id.widget_live_title, R.id.widget_display_title, R.id.widget_engineer_title)
        } else if (layout == R.layout.club_actions_tall) {
            ink(view, R.color.widget_primary, R.id.widget_live, R.id.widget_display, R.id.widget_engineer)
        } else if (layout != R.layout.club_top) {
            ink(view, R.color.widget_secondary, R.id.widget_best_label)
            if (layout != R.layout.club_karts && layout != R.layout.club_karts_tall) {
                ink(view, R.color.widget_accent_ink, R.id.widget_best)
            }
        }
        if (layout == R.layout.club_latest) {
            ink(view, R.color.widget_primary, R.id.widget_place)
            ink(view, R.color.widget_secondary, R.id.widget_stamp)
        }
        if (layout in listOf(R.layout.club_statistics, R.layout.club_overview, R.layout.club_comparison_tall)) {
            view.setInt(R.id.widget_rule, "setBackgroundColor", colors.getColor(R.color.widget_rule))
            if (layout == R.layout.club_statistics) ink(view, R.color.widget_secondary, R.id.widget_empty)
        }
        if (layout == R.layout.club_pace || layout == R.layout.club_overview) {
            ink(view, R.color.widget_secondary, R.id.widget_hint, R.id.widget_average)
            if (layout == R.layout.club_overview) ink(view, R.color.widget_secondary, R.id.widget_series)
            else {
                ink(view, R.color.widget_secondary, R.id.widget_average_night)
                pair(view, R.id.widget_average, R.id.widget_average_night)
            }
        }
        val trend = layout in listOf(R.layout.club_pace, R.layout.club_overview,
            R.layout.club_comparison, R.layout.club_comparison_tall)
        if (trend) delta(view)
        if (trend || layout == R.layout.club_statistics) {
            pair(view, R.id.widget_graph_day, R.id.widget_graph_night)
        }
        // A different layout ID prevents the launcher from reapplying a system-mode payload
        // over explicit colors after switching back from forced light or dark.
        return RemoteViews(context.packageName, R.layout.widget_fixed).apply {
            removeAllViews(R.id.widget_fixed)
            addView(R.id.widget_fixed, view)
        }
    }
}
