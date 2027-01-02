package com.panandafog.karting

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// A refresh from the launcher may begin before MainActivity exists. Use the same
// session locks for both, and keep the original activity lifetime when no job is running.
internal class ClubAccountHolder(app: Application) : AndroidViewModel(app) {
    val sessions = ClubSessions.acquire(app)
    override fun onCleared() = sessions.release()
}

internal class ClubSessions private constructor(val app: Application) {
    private val store = ViewModelStore()
    private val models = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory(app))
    val box by lazy { models[BoxAccount::class.java] }
    val primo by lazy { models[PrimoAccount::class.java] }
    private var users = 0

    fun release() {
        check(users > 0)
        if (--users == 0) {
            active = null
            store.clear()
            WidgetStore.endTemporarySessions(app)
        }
    }

    companion object {
        private var active: ClubSessions? = null
        fun acquire(app: Application): ClubSessions {
            val result = active ?: ClubSessions(app).also { active = it }
            result.users++
            return result
        }
    }
}

internal fun Context.widgetArchiveId(club: Club): Long? {
    val raw = getSharedPreferences("pilots-" + club.key, Context.MODE_PRIVATE).getString("me", null) ?: return null
    return runCatching { PilotRow.decode(JSONObject(raw)).id }.getOrNull()?.takeIf { it > 0 }
}

// One batch per club. Periods and all widget sizes share the same underlying reads.
internal class WidgetSources(
    private val sessions: ClubSessions, private val club: Club, private val force: Boolean,
    private val book: PilotBook? = null
) {
    private val app = sessions.app
    private val account get() = sessions.box
    private val primo get() = sessions.primo
    private val target = if (club == Club.PRIMO) null else account.signedIn(club)
    private val archive = if (target == null && club != Club.PRIMO) app.widgetArchiveId(club) else null
    private val now = Instant.now().epochSecond
    private var member: BoxProfile? = null
    private var races: List<PersonalRace>? = null
    private var public: PilotProfile? = null
    private var trends: List<PrimoTrend>? = null

    val persistent get() = when {
        club == Club.PRIMO -> primo.saved
        target != null -> account.remembered(target)
        else -> true
    }

    private suspend fun profile(target: BoxClub): BoxProfile {
        val cached = if (!force) account.cachedMember(target) else null
        return member ?: (cached ?: account.member(target)).also { member = it }
    }

    private suspend fun history(target: BoxClub, profile: BoxProfile): List<PersonalRace> {
        val cache = account.historyPages
        val cached = if (force) null else cache[target]
        return races ?: (cached ?: if (profile.races == 0) emptyList() else
            cache.refresh(target) { account.history(target) }).also { races = it }
    }

    private suspend fun personal(period: WidgetPeriod, previous: WidgetResult?): WidgetResult {
        if (target != null) {
            val info = profile(target)
            val rows = try {
                history(target, info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (previous != null || period != WidgetPeriod.ALL) throw e
                return WidgetResult(WidgetStats.box(club, info), now, failed = true)
            }
            return WidgetResult(withContext(Dispatchers.Default) {
                WidgetStats.box(club, info, rows, period, now, WidgetStats.MAX)
            }, now)
        }
        if (archive != null) {
            val key = club to archive
            val cache = PublicSnapshots.profiles
            val info = public ?: ((if (force) null else cache[key]) ?:
                cache.refresh(key) { listOf(PublicTiming.profile(club, archive)) }).first().also { public = it }
            return WidgetResult(withContext(Dispatchers.Default) {
                WidgetStats.archive(club, info, period, now, WidgetStats.MAX)
            }, now)
        }
        if (club == Club.PRIMO) {
            val pages = checkNotNull(primo.directory).profilePages
            val data = (if (!force) pages[PrimoProfileKey(null)] else null) ?: primo.profile(null)
            return WidgetResult(WidgetStats.primo(data, WidgetStats.MAX), now)
        }
        return WidgetResult(WidgetStats(club), now)
    }

    private suspend fun primoSeries(period: WidgetPeriod): WidgetResult {
        val cache = checkNotNull(primo.directory).progressSeries
        val runs = trends ?: ((if (!force) cache[Unit] else null) ?: primo.progress()).also { trends = it }
        return WidgetResult(WidgetStats.primoRaces(runs, period, now), now)
    }

    private suspend fun primoRank(period: WidgetPeriod): WidgetRank? {
        val config = checkNotNull(primo.ranking)
        val owner = config.getString("memberID")
        val selection = primoWidgetFilters(config, period) ?: return null
        val first = BestPage(primo.page(selection, 1))
        val name = config.value("nickname")
        val found = if (name != null && first.rows.none { it.member == owner } && first.next != null)
            BestPage(primo.page(selection.put("search", name), 1)).rows else emptyList()
        return WidgetRank.primo(first.rows, found, owner)
    }

    private suspend fun rank(query: WidgetQuery, previous: WidgetResult?): WidgetResult {
        val period = query.period
        val days = period.days
        val score = when {
            club == Club.PRIMO -> primoRank(period)
            target != null -> {
                val person = profile(target).personId
                val cached = if (force) null else book?.leaderboard?.get(days)
                val list = cached ?: if (book != null) book.leaderboard.refresh(days) { book.ranking(days) } else {
                    val raw = account.rankings(target, days)
                    withContext(Dispatchers.Default) { BoxRank.decode(club, raw) }
                }
                WidgetRank.box(list, person)
            }
            archive != null -> {
                val list = records(days, false)
                WidgetRank.archive(list, archive)
            }
            else -> null
        }
        return WidgetResult(WidgetStats(club, linked = target != null || archive != null || club == Club.PRIMO),
            now, rank = score?.copy(previous = previous?.takeIf { query.sameWindow(it.updated, now) }?.rank?.place))
    }

    private suspend fun records(days: Int, karts: Boolean): List<Record> {
        val cache = PublicSnapshots.rankings
        val key = RankingKey(club, karts, days)
        return (if (force) null else cache[key]) ?: cache.refresh(key) { PublicTiming.ranking(club, karts, days) }
    }

    private suspend fun recommendations(days: Int): WidgetResult {
        if (club == Club.PRIMO) {
            val cache = PublicSnapshots.primoKarts
            val list = (if (force) null else cache[days]) ?: cache.refresh(days) { Primo.karts(days) }
            return WidgetResult(WidgetStats(club), now, karts = WidgetKart.primo(list))
        }
        val preferences = RaceSettings(app.getSharedPreferences("raceSettings", Context.MODE_PRIVATE)) {}
        val method = preferences.kartMethod
        val minimum = if (preferences.provenKartsOnly) 3 else 1
        val list = records(days, true)
        val ids = list.filter { it.kart }.map { it.id }.toSet()
        val key = club to days
        val cache = PublicSnapshots.kartSamples
        val cached = if (!force) cache[key]?.filter { it.id in ids } else null
        val pages = if (cached != null && cached.size == ids.size) cached else
            cache.refresh(key) { KartAnalysis.pages(club, days, list) }
        val finishes = if (club.usesBox && preferences.preferBox) {
            val store = LiveHub.history(app, club)
            store.load()
            store.races.value
        } else emptyList()
        val picks = withContext(Dispatchers.Default) {
            val scores = KartAnalysis.scores(club, days, pages.map { it.raw }, finishes, now, method)
            WidgetKart.adjusted(KartAnalysis.combine(list, emptyList(), scores, pages.map { it.id }.toSet()), minimum)
        }
        return WidgetResult(WidgetStats(club), now, failed = pages.size < ids.size, karts = picks)
    }

    suspend fun load(query: WidgetQuery, previous: WidgetResult?): WidgetResult {
        check(query.club == club)
        if (club == Club.PRIMO && query.feed != WidgetFeed.KARTS) {
            if (primo.directory == null && primo.saved) primo.restoreForWidget()
            if (primo.directory == null) {
                if (primo.saved) throw IOException("Profile unavailable")
                return WidgetResult(WidgetStats(club), now)
            }
        }
        return when (query.feed) {
            WidgetFeed.PROFILE -> personal(query.period, previous)
            WidgetFeed.PRIMO_RACES -> primoSeries(query.period)
            WidgetFeed.RANK -> rank(query, previous)
            WidgetFeed.KARTS -> recommendations(query.period.days)
            WidgetFeed.ACTIONS -> WidgetResult(WidgetStats(club), now)
        }
    }
}

internal fun primoWidgetFilters(config: JSONObject, period: WidgetPeriod,
                                today: LocalDate = LocalDate.now(ProgressRun.moscow)): JSONObject? {
    val values = JSONObject()
    for (field in listOf("track", "kart", "gender", "period")) {
        values.put(field, config.getJSONObject(field).getString("selected"))
    }
    val options = config.getJSONObject("period").getJSONArray("options").objects()
    // Primo publishes actual date ranges. Keep the opaque option value, including
    // both boundaries for weeks spanning a year change, exactly as received.
    if (period == WidgetPeriod.ALL) {
        if (options.any { it.value("id") == "0" }) values.put("period", "0")
    } else {
        val labels = when (period) {
            WidgetPeriod.DAY -> setOf("day", "today", "день", "сегодня")
            WidgetPeriod.WEEK -> setOf("week", "this week", "неделя", "на этой неделе")
            WidgetPeriod.MONTH -> setOf("month", "this month", "месяц", "этот месяц")
            WidgetPeriod.QUARTER -> setOf("quarter", "this quarter", "квартал", "этот квартал")
            WidgetPeriod.YEAR -> setOf("year", "this year", "год", "этот год")
            else -> return null
        }
        val start = period.calendarStart(today)
        val format = DateTimeFormatter.ofPattern("uuuu/MM/dd", Locale.ROOT)
        val current = options.firstOrNull { item ->
            val parts = item.value("id")?.split(';') ?: return@firstOrNull false
            if (parts.size == 1) return@firstOrNull item.value("label")?.lowercase() in labels
            if (parts.size != 3 || parts[1] != format.format(start)) return@firstOrNull false
            val end = when (period) {
                WidgetPeriod.WEEK -> start.plusWeeks(1)
                WidgetPeriod.MONTH -> start.plusMonths(1)
                WidgetPeriod.QUARTER -> start.plusMonths(3)
                WidgetPeriod.YEAR -> start.plusYears(1)
                else -> return@firstOrNull false
            }
            parts[2] == format.format(end.minusDays(1))
        } ?: return null
        values.put("period", current.getString("id"))
    }
    return values.put("search", "")
}
