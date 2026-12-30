package com.panandafog.karting

import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.edit
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35])
class WidgetHostTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val manager get() = AppWidgetManager.getInstance(context)
    private val store get() = WidgetStore(context)
    private val scheduler get() = context.getSystemService(JobScheduler::class.java)
    private val club = Club.PREMIUM
    private val sample = WidgetSample(32001, "01.03  14:30", 2, at = 100L)

    @After fun end() {
        WidgetStore.endTemporarySessions(context)
        scheduler.cancelAll()
    }

    private fun add(id: Int, kind: WidgetKind, settings: WidgetOptions = WidgetOptions()): WidgetInstance {
        val info = AppWidgetProviderInfo().apply {
            provider = ComponentName(context, kind.receiver)
            initialLayout = R.layout.club_statistics
        }
        shadowOf(manager).addBoundWidget(id, info)
        store.configure(id, settings.forKind(kind))
        return store.instance(id, kind)
    }

    @Test fun anInstanceCanFollowTheAppWhileAnotherRemainsPinned() {
        val one = add(11, WidgetKind.OVERVIEW)
        val two = add(12, WidgetKind.PACE, WidgetOptions(Club.NARVSKAYA, WidgetPeriod.YEAR, 12, WidgetTheme.DARK))
        assertEquals(Club.PREMIUM, one.club)
        assertEquals(2, store.all().size)
        context.getSharedPreferences("navigation", Context.MODE_PRIVATE).edit { putString("club", Club.PRIMO.key) }
        val follow = store.instance(one.id, one.kind)
        assertEquals(Club.PRIMO, follow.club)
        assertNull(follow.options.club)
        assertEquals(two, store.instance(two.id, two.kind))
        assertEquals(WidgetFeed.PROFILE, follow.query.feed)
        assertEquals(WidgetFeed.PRIMO_RACES, follow.copy(kind = WidgetKind.FORM).query.feed)
        assertEquals(WidgetFeed.PRIMO_RACES, follow.copy(options = WidgetOptions(period = WidgetPeriod.DAY)).query.feed)
        assertEquals(WidgetPeriod.ALL, add(13, WidgetKind.RANK, WidgetOptions(Club.PRIMO)).query.period)
        assertEquals(WidgetPeriod.FORTNIGHT, add(14, WidgetKind.KARTS, WidgetOptions(Club.PRIMO)).query.period)
        assertEquals(WidgetOptions(), WidgetOptions.decode("garbage", WidgetKind.PACE))
        assertEquals(WidgetOptions(), WidgetOptions.decode("""{"limit":600,"theme":"invalid","period":"bad","club":"removed"}""",
            WidgetKind.SUMMARY))
    }

    @Test fun restorationMovesOverlappingIdsAndDeletionDiscardsTheConfiguration() {
        val kind = WidgetKind.PACE
        val first = WidgetOptions(Club.PULKOVO, WidgetPeriod.MONTH, 16, WidgetTheme.DARK)
        val second = WidgetOptions(Club.DRIVE, WidgetPeriod.DAY, 4, WidgetTheme.LIGHT)
        store.configure(4, first)
        store.configure(5, second)
        val provider = PaceClubStatsWidget()
        provider.onRestored(context, intArrayOf(4, 5), intArrayOf(5, 6))
        assertEquals(WidgetOptions(), store.options(4, kind))
        assertEquals(first, store.options(5, kind))
        assertEquals(second, store.options(6, kind))
        provider.onDeleted(context, intArrayOf(5))
        assertEquals(WidgetOptions(), store.options(5, kind))
        assertEquals(second, store.options(6, kind))
    }

    @Test fun resultsAreIsolatedByPeriodAndClubAndCannotReturnAfterLogout() {
        val owner = store.generation(club)
        val query = WidgetQuery(club, WidgetFeed.PROFILE, WidgetPeriod.WEEK)
        val all = query.copy(period = WidgetPeriod.ALL)
        val other = all.copy(club = Club.DRIVE)
        val data = WidgetResult(WidgetStats(club, linked = true, samples = listOf(sample)), 501)
        assertTrue(store.publish(query, owner, data, true))
        assertNull(store.read(all))
        assertNull(store.read(other))
        assertEquals(data, store.read(query))
        assertFalse(store.publish(other, store.generation(other.club), data, true))
        val archive = data.copy(stats = data.stats.copy(club = other.club))
        assertTrue(store.publish(other, store.generation(other.club), archive, true))
        WidgetStore.invalidate(context, club)
        assertNull(store.read(query))
        assertFalse(store.publish(query, owner, data, true))
        assertEquals(archive, store.read(other))
        assertTrue(store.publish(query, store.generation(club), data, false))
        assertEquals(data, store.read(query))
        val prefs = context.getSharedPreferences("clubWidget", Context.MODE_PRIVATE)
        assertFalse(prefs.contains("result/${query.key}"))
        WidgetStore.endTemporarySessions(context)
        assertNull(store.read(query))
        assertEquals(archive, store.read(other))
    }

    @Test fun actionsAreRestrictedToTheActualWidgetAndSignedInSession() {
        val shortcuts = add(31, WidgetKind.ACTIONS)
        val links = WidgetLinks(context, shortcuts)
        val intent = shadowOf(links.open(WidgetTarget.ENGINEER)).savedIntent
        assertEquals(WidgetTarget.ENGINEER, WidgetRequest.read(context, intent)?.target)
        val forged = Intent(intent).apply { removeExtra("generation") }
        assertNull(WidgetRequest.read(context, forged))
        val other = add(32, WidgetKind.RANK)
        assertNull(WidgetRequest.read(context, shadowOf(WidgetLinks(context, other).open(WidgetTarget.ENGINEER)).savedIntent))
        store.configure(31, WidgetOptions(Club.REVO))
        assertNull(WidgetRequest.read(context, intent))
        store.configure(31, WidgetOptions())
        store.clear(club)
        assertNull(WidgetRequest.read(context, intent))
        assertNull(WidgetRequest.read(context, Intent(WidgetRequest.OPEN)))
    }

    @Test fun shortcutsAndSettingsOpenTheCorrectActivityForThePinnedClub() {
        val instance = add(33, WidgetKind.ACTIONS, WidgetOptions(Club.NARVSKAYA))
        val stats = WidgetStats(instance.club)
        val root = clubStatsViews(context, stats, 310, height = 145, instance = instance)
            .apply(context, FrameLayout(context))
        fun tap(id: Int): Intent {
            assertTrue(root.findViewById<View>(id).performClick())
            return requireNotNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
        }
        for ((control, target) in listOf(R.id.widget_live to WidgetTarget.LIVE,
            R.id.widget_display to WidgetTarget.DISPLAY, R.id.widget_engineer to WidgetTarget.ENGINEER)) {
            val intent = tap(control)
            assertEquals(ComponentName(context, MainActivity::class.java), intent.component)
            val request = requireNotNull(WidgetRequest.read(context, intent))
            assertEquals(target, request.target)
            assertEquals(Club.NARVSKAYA, request.instance.club)
        }
        for (control in listOf(R.id.widget_club, R.id.widget_configure)) {
            val intent = tap(control)
            assertEquals(ComponentName(context, WidgetConfigureActivity::class.java), intent.component)
            assertEquals(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE, intent.action)
            assertEquals(instance.id, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
            assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        }
        assertTrue(scheduler.allPendingJobs.isEmpty())
    }

    @Test fun firstLoadIsNotMistakenForLogoutAndOfflineWithoutDataNeverClaimsSavedResults() {
        val instance = add(36, WidgetKind.OVERVIEW)
        val provider = OverviewClubStatsWidget()
        provider.onUpdate(context, manager, intArrayOf(instance.id))
        val first = requireNotNull(shadowOf(manager).getViewFor(instance.id))
        assertEquals(context.getString(R.string.widget_refreshing), first.findViewById<TextView>(R.id.widget_empty).text)
        assertEquals(1, scheduler.allPendingJobs.size)
        val failed = WidgetResult(WidgetStats(club), 0, failed = true)
        val view = clubStatsViews(context, failed.stats, 329, height = 345, instance = instance, result = failed)
            .apply(context, FrameLayout(context))
        assertEquals(context.getString(R.string.widget_refresh_failed), view.findViewById<TextView>(R.id.widget_empty).text)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_header_info).visibility)
    }

    @Test fun linksSelectTheTappedRowAcrossResizesAndRejectUnknownRows() {
        val instance = add(51, WidgetKind.OVERVIEW)
        val other = WidgetSample(30954, "02.03  10:11", 1, at = 300)
        val result = WidgetResult(WidgetStats(club, samples = listOf(sample, other)), 902)
        store.publish(instance.query, store.generation(club), result, true)
        val links = WidgetLinks(context, instance)
        val first = links.open(WidgetTarget.RACE, sample, 0)
        val second = links.open(WidgetTarget.RACE, other, 1)
        assertNotEquals(first, second)
        assertEquals(sample, WidgetRequest.read(context, shadowOf(first).savedIntent)?.sample)
        assertEquals(other, WidgetRequest.read(context, shadowOf(second).savedIntent)?.sample)
        val invalid = Intent(shadowOf(first).savedIntent).putExtra("ms", 9999)
        assertNull(WidgetRequest.read(context, invalid)?.sample)
        val views = clubStatsViews(context, result.stats, 329, instance.kind.receiver.name, 345, instance, result)
        val root = views.apply(context, FrameLayout(context))
        assertTrue(root.findViewById<android.view.View>(R.id.widget_graph).performClick())
        val open = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(WidgetTarget.PROGRESS, WidgetRequest.read(context, open)?.target)
        assertTrue(root.findViewById<View>(R.id.widget_root).performClick())
        val profile = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(WidgetTarget.PROFILE, WidgetRequest.read(context, profile)?.target)
        assertTrue(root.findViewById<View>(R.id.widget_row).performClick())
        val row = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(other, WidgetRequest.read(context, row)?.sample)
    }

    @Test fun cachedLauncherTapsCannotBeRetargetedToAnotherRaceOrLogin() {
        val instance = add(53, WidgetKind.LATEST)
        val owner = store.generation(club)
        val next = sample.copy(ms = 30123, at = 901, label = "03.03  15:00")
        val initial = WidgetLinks(context, instance)
        val staleRow = initial.open(WidgetTarget.RACE, sample, 0)
        val valid = WidgetLinks(context, instance).open(WidgetTarget.RACE, next, 0)
        store.publish(instance.query, owner, WidgetResult(WidgetStats(club, samples = listOf(next)), 905), true)
        assertNotEquals(staleRow, valid)
        assertNull(WidgetRequest.read(context, shadowOf(staleRow).savedIntent)?.sample)
        assertEquals(next, WidgetRequest.read(context, shadowOf(valid).savedIntent)?.sample)
        val shortcuts = add(54, WidgetKind.ACTIONS)
        val oldShortcut = WidgetLinks(context, shortcuts).open(WidgetTarget.ENGINEER)
        val oldRefresh = initial.refresh()
        store.clear(club)
        assertNotEquals(oldShortcut, WidgetLinks(context, shortcuts).open(WidgetTarget.ENGINEER))
        assertNotEquals(oldRefresh, WidgetLinks(context, instance).refresh())
        assertNull(WidgetRequest.read(context, shadowOf(oldShortcut).savedIntent))
        assertNull(WidgetRequest.read(context, shadowOf(oldRefresh).savedIntent))
    }

    @Test fun automaticUpdatesAreOneShotAndRefreshDoesNotRebuildOtherFeeds() {
        val overview = add(41, WidgetKind.OVERVIEW)
        add(42, WidgetKind.KARTS)
        val board = Board("Heat", emptyList(), null, phase = BoxPhase.FINISHED, raceID = "u")
        WidgetUpdates.finished(context, club, board.copy(disconnected = true))
        WidgetUpdates.finished(context, club, board.copy(state = null))
        assertTrue(scheduler.allPendingJobs.isEmpty())
        WidgetUpdates.finished(context, club, board)
        WidgetUpdates.finished(context, club, board)
        val finish = scheduler.allPendingJobs.single()
        assertTrue(finish.extras.getBoolean("finish"))
        assertFalse(finish.isPeriodic)
        assertEquals(10_000L, finish.minLatencyMillis)
        val intent = shadowOf(WidgetLinks(context, overview).refresh()).savedIntent
        OverviewClubStatsWidget().onReceive(context, intent)
        OverviewClubStatsWidget().onReceive(context, intent)
        val refresh = scheduler.allPendingJobs.single { !it.extras.getBoolean("finish") }
        assertEquals(overview.query.key, refresh.extras.getString("query"))
        assertEquals(overview.id, refresh.extras.getInt("widget"))
        assertFalse(refresh.isPeriodic)
        assertEquals(2, scheduler.allPendingJobs.size)
    }

    @Test fun queuedRefreshShowsFeedbackWithoutOverwritingTheSavedResult() {
        val instance = add(45, WidgetKind.OVERVIEW)
        val data = WidgetResult(WidgetStats(club, best = "32.001", linked = true, samples = listOf(sample)), 501)
        store.publish(instance.query, store.generation(club), data, true)
        val intent = shadowOf(WidgetLinks(context, instance).refresh()).savedIntent
        OverviewClubStatsWidget().onReceive(context, intent)
        fun current() = requireNotNull(shadowOf(manager).getViewFor(instance.id))
        fun refreshing() = current().findViewById<View>(R.id.widget_refresh)
            .contentDescription.contains(context.getString(R.string.widget_refreshing))
        assertTrue(refreshing())
        assertEquals("32.001", current().findViewById<TextView>(R.id.widget_best).text)
        assertEquals(data, store.read(instance.query))
        scheduler.cancelAll()
        WidgetUpdates.render(context, instance)
        assertFalse(refreshing())
    }

    @Test fun reconfiguredWidgetCanReplaceItsQueuedRefresh() {
        val instance = add(46, WidgetKind.OVERVIEW)
        WidgetUpdates.schedule(context, club, manual = instance)
        store.configure(instance.id, WidgetOptions(period = WidgetPeriod.MONTH))
        val changed = store.instance(instance.id, instance.kind)
        WidgetUpdates.schedule(context, club, manual = changed)
        assertEquals(changed.query.key, scheduler.allPendingJobs.single().extras.getString("query"))
    }

    @Test fun resizeNeverTriggersNetworkOrStartsTheEngineer() {
        val actions = add(71, WidgetKind.ACTIONS)
        ActionsClubStatsWidget().onUpdate(context, manager, intArrayOf(71))
        val card = add(72, WidgetKind.OVERVIEW)
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 250)
        }
        OverviewClubStatsWidget().onAppWidgetOptionsChanged(context, manager, card.id, options)
        assertTrue(scheduler.allPendingJobs.isEmpty())
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity)
        assertNotNull(shadowOf(manager).getViewFor(actions.id))
    }
}
