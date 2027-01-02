package com.panandafog.karting

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.IsoFields
import org.json.JSONObject

internal enum class WidgetTheme(val title: Int) {
    SYSTEM(R.string.widget_system), LIGHT(R.string.widget_light), DARK(R.string.widget_dark)
}

internal enum class WidgetPeriod(val days: Int, val title: Int) {
    ALL(0, R.string.widget_all), DAY(1, R.string.widget_day), WEEK(7, R.string.widget_week),
    FORTNIGHT(14, R.string.widget_fortnight), MONTH(30, R.string.widget_month), YEAR(365, R.string.widget_year),
    QUARTER(90, R.string.widget_this_quarter);

    fun includes(at: Long?, now: Long) = this == ALL || (at != null && at in (now - days * 86_400L)..now)

    fun label(kind: WidgetKind, club: Club) = when {
        club != Club.PRIMO -> title
        kind == WidgetKind.RANK -> when (this) {
            WEEK -> R.string.widget_this_week
            MONTH -> R.string.widget_this_month
            QUARTER -> R.string.widget_this_quarter
            YEAR -> R.string.widget_this_year
            else -> R.string.widget_rank_period
        }
        kind.supportsCount && this == ALL -> R.string.widget_last_laps
        else -> title
    }

    fun calendarStart(date: LocalDate): LocalDate = when (this) {
        WEEK -> date.minusDays(date.dayOfWeek.value - 1L)
        MONTH -> date.withDayOfMonth(1)
        QUARTER -> date.with(IsoFields.DAY_OF_QUARTER, 1)
        YEAR -> date.withDayOfYear(1)
        else -> LocalDate.MIN
    }
}

internal enum class WidgetKind(val receiver: Class<out ClubStatsWidget>, val title: Int) {
    SUMMARY(ClubStatsWidget::class.java, R.string.widget_title),
    WIDE(WideClubStatsWidget::class.java, R.string.widget_wide),
    PACE(PaceClubStatsWidget::class.java, R.string.widget_pace),
    OVERVIEW(OverviewClubStatsWidget::class.java, R.string.widget_overview),
    LATEST(LatestClubStatsWidget::class.java, R.string.widget_result),
    SPREAD(ConsistencyClubStatsWidget::class.java, R.string.widget_consistency),
    TOP(TopClubStatsWidget::class.java, R.string.widget_top),
    FORM(FormClubStatsWidget::class.java, R.string.widget_form),
    RANK(RankClubStatsWidget::class.java, R.string.widget_rank),
    KARTS(KartsClubStatsWidget::class.java, R.string.widget_karts),
    ACTIONS(ActionsClubStatsWidget::class.java, R.string.widget_actions);

    fun periods(club: Club?) = when {
        this == ACTIONS -> emptyList()
        this == RANK && club == Club.PRIMO -> listOf(WidgetPeriod.ALL, WidgetPeriod.WEEK, WidgetPeriod.MONTH,
            WidgetPeriod.QUARTER, WidgetPeriod.YEAR)
        this == RANK || this == KARTS -> listOf(WidgetPeriod.FORTNIGHT, WidgetPeriod.WEEK, WidgetPeriod.DAY)
        else -> listOf(WidgetPeriod.ALL, WidgetPeriod.YEAR, WidgetPeriod.MONTH, WidgetPeriod.WEEK, WidgetPeriod.DAY)
    }
    val supportsCount get() = this in listOf(SUMMARY, WIDE, OVERVIEW, PACE, SPREAD, TOP, LATEST)
    val profile get() = this != RANK && this != KARTS && this != ACTIONS

    companion object {
        fun find(provider: String?) = entries.firstOrNull { it.receiver.name == provider }
        fun installed(context: Context, id: Int): WidgetKind? {
            val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider ?: return null
            return find(provider.className)?.takeIf { provider.packageName == context.packageName }
        }
        fun instances(context: Context): Map<Int, WidgetKind> {
            val manager = AppWidgetManager.getInstance(context)
            return buildMap {
                for (kind in WidgetKind.entries) {
                    for (id in manager.getAppWidgetIds(ComponentName(context, kind.receiver))) put(id, kind)
                }
            }
        }
    }
}

internal data class WidgetOptions(
    val club: Club? = null,
    val period: WidgetPeriod = WidgetPeriod.ALL,
    val limit: Int = 8,
    val theme: WidgetTheme = WidgetTheme.SYSTEM
) {
    fun forKind(kind: WidgetKind, selected: Club? = null): WidgetOptions {
        val periods = kind.periods(club ?: selected)
        return copy(period = period.takeIf { it in periods } ?: periods.firstOrNull() ?: WidgetPeriod.ALL,
            limit = limit.takeIf { kind.supportsCount && it in counts } ?: 8)
    }
    fun encode(): String = JSONObject().put("club", club?.key).put("period", period.name)
        .put("limit", limit).put("theme", theme.name).toString()

    companion object {
        val counts = listOf(4, 8, 12, 16)
        fun decode(raw: String?, kind: WidgetKind, selected: Club? = null): WidgetOptions {
            val obj = runCatching { JSONObject(raw.orEmpty()) }.getOrNull()
            return WidgetOptions(
                Club.entries.firstOrNull { it.key == obj?.value("club") },
                WidgetPeriod.entries.firstOrNull { it.name == obj?.value("period") } ?: WidgetPeriod.ALL,
                obj?.optInt("limit", 8) ?: 8,
                WidgetTheme.entries.firstOrNull { it.name == obj?.value("theme") } ?: WidgetTheme.SYSTEM
            ).forKind(kind, selected)
        }
    }
}

// Size and appearance are local to the host. Widgets that need the same data share one request.
internal enum class WidgetFeed { PROFILE, PRIMO_RACES, RANK, KARTS, ACTIONS }
internal data class WidgetQuery(val club: Club, val feed: WidgetFeed, val period: WidgetPeriod) {
    fun sameWindow(first: Long, second: Long): Boolean {
        if (club != Club.PRIMO || feed != WidgetFeed.RANK || period == WidgetPeriod.ALL) return true
        fun start(time: Long) = period.calendarStart(Instant.ofEpochSecond(time).atZone(ProgressRun.moscow).toLocalDate())
        return start(first) == start(second)
    }
    val key get() = "${club.key}/${feed.name}/${period.name}"
    val ttl get() = when (feed) {
        WidgetFeed.KARTS -> 6 * 3600L
        WidgetFeed.RANK -> 3600L
        else -> 600L
    }
}

internal data class WidgetInstance(val id: Int, val kind: WidgetKind, val options: WidgetOptions, val club: Club) {
    val query get() = WidgetQuery(club, when {
        kind == WidgetKind.RANK -> WidgetFeed.RANK
        kind == WidgetKind.KARTS -> WidgetFeed.KARTS
        kind == WidgetKind.ACTIONS -> WidgetFeed.ACTIONS
        club == Club.PRIMO && (kind == WidgetKind.FORM || options.period != WidgetPeriod.ALL) -> WidgetFeed.PRIMO_RACES
        else -> WidgetFeed.PROFILE
    }, options.forKind(kind, club).period)
}
