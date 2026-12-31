package com.panandafog.karting

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.*
import androidx.core.view.descendants
import kotlinx.coroutines.android.asCoroutineDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35], qualifiers = "ru-rRU-w360dp-h800dp-xhdpi")
class RaceChartLayoutTest {
    private fun settle() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
    }

    private inner class ChartScreen(val activity: ComponentActivity, val root: RootForTest) {
        private fun nodes(node: SemanticsNode): List<SemanticsConfiguration> =
            listOf(node.config) + node.children.flatMap(::nodes)
        private fun matching(label: String) = nodes(root.semanticsOwner.rootSemanticsNode).filter {
            it.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                it.getOrNull(SemanticsProperties.Text)?.any { text -> label in text.text } == true
        }
        fun has(label: String) = matching(label).isNotEmpty()
        fun click(label: String) {
            check(matching(label).any { it.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true }) { label }
            settle()
        }
    }

    private fun screen(content: @androidx.compose.runtime.Composable () -> Unit, verify: ChartScreen.() -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val decor = activity.window.decorView as ViewGroup
            val clock = decor.createLifecycleAwareWindowRecomposer(
                Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate +
                    AndroidUiFrameClock(Choreographer.getInstance()), activity.lifecycle)
            activity.setContent(parent = clock) { KartingTheme { content() } }
            settle()
            val root = decor.descendants.filterIsInstance<RootForTest>().first()
            ChartScreen(activity, root).verify()
        }
    }

    private fun chart(drivers: List<Driver>, verify: ChartScreen.() -> Unit) = screen({
        Column(Modifier.verticalScroll(rememberScrollState())) {
            LapChart(drivers, slots = listOf(1, 4)) { index, modifier ->
                Box(modifier.semantics { contentDescription = "avatar-$index" })
            }
        }
    }, verify)

    @Test fun anonymousPrimoResultsUseKartNumbersInRussian() = checkKartLabels("Карт №12")

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h800dp-xhdpi")
    fun anonymousPrimoResultsUseKartNumbersInEnglish() = checkKartLabels("Kart #12")

    private fun checkKartLabels(label: String) {
        val lap = Lap(1, "29.030", "P1", null, true, 29030)
        val kart = Driver("1", "", "12", lap.time, 1, null, null, listOf(lap), anonymous = true)
        val podium = listOf(kart, kart.copy(position = "2", kart = "8"), kart.copy(position = "3", kart = "3"))
        screen({ LazyColumn { driverRows(podium, source = Provider.KART_CENTER) {} } }) {
            check(has(label) && has(activity.getString(R.string.primo_anonymous_results)))
            check(!has(activity.getString(R.string.pilot_profile)))
        }
        chart(listOf(kart, kart.copy(position = "2", kart = "7", name = "Blue", anonymous = false))) {
            check(has(label) && !has("$label · #12") && !has("#12 · #12"))
            check(has("Blue · #7"))
        }
    }

    @Test fun primoLeaderGapIsIndependentOfTheCompletedLapCount() {
        val lap = Lap(7, "28.341", "P1", null, true, 28341, details = LapDetails(gap = "Lap 12"))
        val leader = Driver("1", "", "4", lap.time, 7, "Lap 13", null, listOf(lap), anonymous = true)
        val second = leader.copy(position = "2", kart = "9", gap = "1 Lap", laps = emptyList())
        screen({ LazyColumn { driverRows(listOf(leader, second), source = Provider.KART_CENTER) {} } }) {
            check(has(activity.getString(R.string.laps, 7)) && has("Lap 13"))
            check(has(activity.resources.getQuantityString(R.plurals.gap_laps, 1, 1).replace(' ', '\u00a0')))
        }
        screen({
            LazyColumn {
                driverFacts(leader)
                item { Caption(lapNotes(lap)) }
            }
        }) {
            check(has("Lap 13") && has("Lap 12"))
        }
    }

    @Test fun comparisonWaitsForConfirmationAndKeepsTheChosenParticipants() {
        fun pilot(id: Int) = PrimoParticipant(org.json.JSONObject().put("id", id).put("memberID", "m$id").put("name", "Driver $id"))
        val pilots = listOf(pilot(11), pilot(13), pilot(17))
        val picked = androidx.compose.runtime.mutableStateOf(intArrayOf(11))
        var confirmed: IntArray? = null
        screen({
            PrimoComparisonPicker(pilots, pilots.first(), picked.value, RaceAnalysis.PACE, { picked.value = it }) {
                confirmed = picked.value
            }
        }) {
            check(has(activity.getString(R.string.primo_need_two)))
            click(activity.getString(R.string.select_all))
            check(picked.value.size == 3)
            click(activity.getString(R.string.deselect_all))
            check(picked.value.isEmpty())
            click("Driver 13")
            click("Driver 17")
            check(confirmed == null && !has(activity.getString(R.string.primo_need_two)))
            click(activity.getString(R.string.comparison) + " · 2")
            check(confirmed?.toList() == listOf(13, 17))
        }
    }

    @Test fun liveExposesSessionDetailsAndBothTimestamps() {
        val board = Board("Practice", emptyList(), 9000L, received = 10000L, phase = BoxPhase.RUNNING, remaining = 8,
            ranking = LiveOrder.BEST_LAP, configuration = "Sprint", pitlaneKarts = listOf(5, 6))
        screen({ Column { LiveRaceInfo(board, 12000L); LiveFreshness(board, 12000L) } }) {
            check(has("Sprint") && has(activity.getString(R.string.report_by_best)))
            check(has(activity.getString(R.string.laps_left) + " · 8"))
            check(has(activity.getString(R.string.live_pitlane, "5, 6")))
            check(has(activity.getString(R.string.live_seconds_ago, 3)) && has(activity.getString(R.string.live_seconds_ago, 2)))
        }
    }

    @Test fun arrowsAndMetricPickerChangeDriverDetailsWithTheSelectedCrossing() {
        val start = Lap(0, "–", "P3", null, false, 0, details = LapDetails(start = true))
        val first = Lap(1, "31.500", "P2", null, true, 31500, sectors = listOf(6100, null, 6300, null, 7000),
            live = LiveLapInfo("8", 600, null, 300, null))
        val last = first.copy(number = 3, live = null, position = "P1", sectors = emptyList())
        val other = first.copy(milliseconds = 31000, time = "31.000", position = "P1", live = null, sectors = emptyList())
        val drivers = listOf(Driver("1", "Alex", "9", null, null, null, null, listOf(start, first, last)),
            Driver("2", "Sam", "3", null, null, null, null, listOf(other)))
        chart(drivers) {
            val split = activity.getString(R.string.chart_sector_time, 5, "7.000")
            check(!has(split))
            click(activity.getString(R.string.previous_lap))
            check(has(split))
            check(has("Alex · #8") && has("P2"))
            check(has("avatar-0") && has("avatar-1"))
            click(activity.getString(R.string.positions))
            check(!has(split))
            check(has(activity.getString(R.string.chart_lap_time, "31.500")))
            check(has(activity.getString(R.string.to_leader) + " +0.600"))
            check(has(activity.getString(R.string.to_ahead) + " +0.300"))
            click(activity.getString(R.string.previous_lap))
            check(has(activity.getString(R.string.report_start)) && has("P3") && !has("31.500"))
            click(activity.getString(R.string.chart_next))
            check(has("P2") && !has("P3"))
        }
    }

    @Test fun missingSplitOrFilteredDriverKeepsTheSelectedLapBetweenOtherReadings() {
        val first = Lap(1, "31.500", "P1", null, true, 31500, sectors = listOf(null, null, null, null, 7000))
        val last = first.copy(number = 3, sectors = listOf(null, null, null, null, 7100))
        val middle = Lap(2, "32.300", "P2", null, true, 32300)
        val drivers = listOf(Driver("1", "Alex", "9", null, null, null, null, listOf(first, last)),
            Driver("2", "Sam", "3", null, null, null, null, listOf(middle)))
        chart(drivers) {
            val second = activity.getString(R.string.lap) + " 2"
            val empty = activity.getString(R.string.chart_empty_lap)
            val previous = activity.getString(R.string.previous_lap)
            click(previous)
            check(has(second) && has("32.300"))
            click("S5")
            check(has(second) && has(empty) && !has("7.000") && !has("7.100"))
            click(activity.getString(R.string.chart_next))
            check(has("7.100") && !has(empty))
            click(activity.getString(R.string.lap_times))
            click(previous)
            // Both start visible. Hide the driver with the only reading on lap 2.
            click("Sam · #3")
            check(has(second) && has(empty) && !has("32.300"))
            click(previous)
            check(has(activity.getString(R.string.chart_sector_time, 5, "7.000")) && !has(empty))
            click(activity.getString(R.string.all))
            click(activity.getString(R.string.chart_next))
            check(has(second) && has("32.300"))
            click(activity.getString(R.string.chart_hide_all))
            check(!has(second) && !has("32.300") && !has("31.500"))
            click("Sam · #3")
            check(has("32.300") && !has("31.500"))
            click("Sam · #3")
            check(!has("32.300") && !has("31.500"))
            click(activity.getString(R.string.all))
            check(has(second) && has("32.300"))
        }
    }
}
