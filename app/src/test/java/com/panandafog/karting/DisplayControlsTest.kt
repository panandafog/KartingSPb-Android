package com.panandafog.karting

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.descendants
import kotlinx.coroutines.android.asCoroutineDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35], qualifiers = "ru-rRU-w800dp-h360dp-land-xhdpi")
class DisplayControlsTest {
    private fun settle() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
    }

    private fun ComponentActivity.frameClock() = window.decorView.createLifecycleAwareWindowRecomposer(
        Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate +
            AndroidUiFrameClock(Choreographer.getInstance()), lifecycle)

    private fun Window.find(matches: (SemanticsConfiguration) -> Boolean): SemanticsConfiguration? {
        fun search(node: SemanticsNode): SemanticsConfiguration? {
            val config = node.config
            if (matches(config)) return config
            return node.children.firstNotNullOfOrNull(::search)
        }
        val root = (decorView as ViewGroup).descendants.filterIsInstance<RootForTest>().first()
        return search(root.semanticsOwner.rootSemanticsNode)
    }

    private fun Window.find(label: String) = find { config ->
        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
            config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
    }

    private fun Window.click(label: String) {
        check(find(label)?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) { label }
        settle()
    }

    @Test fun chosenLayoutSurvivesWaitingDriverChangesAndReopeningButNeverReplacesFinish() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val window = activity.window
            val settings = RaceSettings(activity.getSharedPreferences("display", 0)) {}
            settings.forceLandscape(false)
            settings.select(DisplayLayout.GRID)
            val first = LiveRow("1", "Alex", "8", last = 32000)
            val other = LiveRow("2", "Max", "4", last = 34500)
            val race = Board("Heat", listOf(first, other), null, phase = BoxPhase.RUNNING)
            val board = mutableStateOf<Board?>(null)
            val row = mutableStateOf<LiveRow?>(null)
            val visible = mutableStateOf(true)
            activity.setContent(parent = activity.frameClock()) {
                KartingTheme {
                    if (visible.value) DisplayWindow(activity, settings, board.value, row.value, race.received,
                        { visible.value = false }, Club.PREMIUM, if (row.value == null) "8" else null) {
                        row.value = other
                    }
                }
            }
            settle()
            val layout = activity.getString(R.string.display_layout)
            val driver = activity.getString(R.string.display_change_driver)
            val finish = activity.getString(R.string.finished).uppercase()
            val waiting = activity.getString(R.string.display_waiting_kart, "8")
            check(window.find(waiting) != null)
            board.value = race.copy(state = BoxPhase.FINISHED)
            settle()
            check(window.find(waiting) != null && window.find(finish) == null)
            window.click(layout)
            val sheet = checkNotNull(ShadowDialog.getLatestDialog()?.window)
            sheet.click(activity.getString(DisplayLayout.FOCUS.label))
            board.value = race
            row.value = first
            settle()
            check(window.find("32.000") != null)
            window.click(driver)
            check(window.find("34.500") != null && window.find("32.000") == null)
            check(window.find(layout)?.getOrNull(SemanticsProperties.StateDescription) ==
                activity.getString(DisplayLayout.FOCUS.label))
            check(window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
            board.value = race.copy(state = BoxPhase.FINISHED)
            settle()
            check(window.find(finish) != null && window.find(layout) == null && window.find(driver) != null)
            window.click(activity.getString(R.string.back))
            val restored = RaceSettings(activity.getSharedPreferences("display", 0)) {}
            check(restored.layout == DisplayLayout.FOCUS)
            check(window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0)
        }
    }

    @Test fun longPressTogglesFavoriteAndOpensTheRightDriverWhileTapShowsDetails() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val row = LiveRow("12", "Alex", "8", publicId = 24)
            val club = Club.DRIVE
            val monitor = RaceMonitor()
            val feed = monitor.feeds.getValue(club)
            val board = Board("Heat", listOf(row), null, raceID = "7")
            feed.board = board
            var details = 0
            val actions = mutableStateOf(false)
            val pilots = mutableStateOf(emptyList<PilotRow>())
            activity.setContent(parent = activity.frameClock()) {
                KartingTheme {
                    LiveDriverCard(row, row.name, LiveScales(listOf(row)), Modifier, avatar = {},
                        actions = { actions.value = true }, open = { details++ })
                    if (actions.value) CompositionLocalProvider(LocalMonitor provides monitor) {
                        val selection = LiveDriverResult(DisplayTarget(club, board, row), null)
                        LiveDriverActions(selection, feed, emptyMap(), board.received, pilots.value,
                            { pilot, favorite -> pilots.value = listOf(pilot.copy(favorite = favorite)) }
                        ) { actions.value = false }
                    }
                }
            }
            settle()
            fun menu(): Window {
                val card = checkNotNull(activity.window.find(row.name))
                val longClick = card[SemanticsActions.OnLongClick]
                check(longClick.label == activity.getString(R.string.live_driver_actions))
                check(longClick.action?.invoke() == true && actions.value && details == 0)
                settle()
                return checkNotNull(ShadowDialog.getLatestDialog()?.window)
            }
            menu().click(activity.getString(R.string.add_favorite))
            check(!actions.value && pilots.value.single().let { it.id == 24L && it.favorite })
            menu().click(activity.getString(R.string.remove_favorite))
            check(!actions.value && !pilots.value.single().favorite)
            val sheet = menu()
            val next = row.copy(laps = 3, last = 32000)
            feed.board = board.copy(rows = listOf(row.copy(id = "99", publicId = 25), next))
            settle()
            sheet.click(activity.getString(R.string.driver_display))
            check(!actions.value && (monitor.display as DisplayTarget).driver == next)
            val card = checkNotNull(activity.window.find(row.name))
            check(card[SemanticsActions.OnClick].action?.invoke() == true && !actions.value && details == 1)
        }
    }

    @Test fun pickerWaitsForEnteredKartSwitchesDriverAndStopsAtNextHeat() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val window = activity.window
            val club = Club.PREMIUM
            val monitor = RaceMonitor()
            val feed = monitor.feeds.getValue(club)
            val settings = RaceSettings(activity.getSharedPreferences("display", 0)) {}
            settings.forceLandscape(false)
            settings.select(DisplayLayout.FOCUS)
            activity.setContent(parent = activity.frameClock()) {
                KartingTheme {
                    CompositionLocalProvider(LocalMonitor provides monitor) {
                        LiveActions(club, null)
                        monitor.display?.let { target ->
                            DriverDisplay(activity, settings, target, feed) { monitor.display = null }
                        }
                    }
                }
            }
            settle()
            val driver = activity.getString(R.string.display_change_driver)
            window.click(activity.getString(R.string.driver_display))
            val picker = checkNotNull(ShadowDialog.getLatestDialog()?.window)
            val input = picker.find { it.getOrNull(SemanticsActions.SetText) != null }
            check(input?.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString("#8")) == true)
            settle()
            picker.click(activity.getString(R.string.display_open_kart, "8"))
            check(monitor.display == WaitingKart(club, "8"))
            check(window.find(activity.getString(R.string.display_waiting_kart, "8")) != null)

            val first = LiveRow("1", "Alex", "8", last = 32000)
            val other = LiveRow("2", "Max", "4", last = 34500)
            val race = Board("Heat", listOf(first, other), null, phase = BoxPhase.RUNNING, raceID = "7")
            feed.board = race.copy(disconnected = true)
            settle()
            check(monitor.display == WaitingKart(club, "8") && window.find(activity.getString(R.string.reconnect)) != null)
            feed.board = race.copy(received = race.received - 100_000)
            settle()
            check(monitor.display == WaitingKart(club, "8") && window.find(activity.getString(R.string.stale)) != null)
            feed.board = race
            settle()
            check((monitor.display as? DisplayTarget)?.driver == first && window.find("32.000") != null)
            feed.board = race.copy(rows = listOf(first.copy(person = "11", laps = 6, last = 31000), other))
            settle()
            check(window.find("31.000") != null)
            feed.board = race.copy(rows = listOf(first.copy(person = "22", laps = 7, last = 28000), other))
            settle()
            check(window.find("28.000") == null && window.find(activity.getString(R.string.driver_missing)) != null)
            window.click(driver)
            checkNotNull(ShadowDialog.getLatestDialog()?.window).click(other.name)
            val selected = monitor.display as DisplayTarget
            check(selected.driver == other && window.find("34.500") != null)

            feed.board = race.copy(raceID = "8", rows = listOf(other.copy(last = 31000)))
            settle()
            check(monitor.display == selected && window.find(activity.getString(R.string.driver_missing)) != null)
            check(window.find("31.000") == null && window.find("34.500") == null)
        }
    }
}
