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

    private fun chart(drivers: List<Driver>, verify: ChartScreen.() -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val decor = activity.window.decorView as ViewGroup
            val clock = decor.createLifecycleAwareWindowRecomposer(
                Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate +
                    AndroidUiFrameClock(Choreographer.getInstance()), activity.lifecycle)
            activity.setContent(parent = clock) {
                KartingTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        LapChart(drivers, slots = listOf(1, 4)) { index, modifier ->
                            Box(modifier.semantics { contentDescription = "avatar-$index" })
                        }
                    }
                }
            }
            settle()
            val root = decor.descendants.filterIsInstance<RootForTest>().first()
            ChartScreen(activity, root).verify()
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
            click("Alex · #9")
            check(has(second) && has(empty) && !has("32.300"))
            click(previous)
            check(has(activity.getString(R.string.chart_sector_time, 5, "7.000")) && !has(empty))
            click(activity.getString(R.string.all))
            click(activity.getString(R.string.chart_next))
            check(has(second) && has("32.300"))
        }
    }
}
