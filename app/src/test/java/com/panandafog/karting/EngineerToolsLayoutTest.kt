package com.panandafog.karting

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.*
import androidx.core.view.descendants
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.android.asCoroutineDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog

@RunWith(EngineerRunner::class)
@Config(application = KartingApplication::class, sdk = [28, 35], qualifiers = "ru-rRU-w360dp-h800dp-xhdpi")
class EngineerToolsLayoutTest {
    @Test fun versionRequiresTenConsecutiveTaps() {
        val taps = VersionTaps()
        var time = 0L
        fun tap(): Boolean {
            taps.touchDown()
            return taps.register(time.also { time += 120 })
        }
        repeat(9) { check(!tap()) }
        time += 1_001
        repeat(9) { check(!tap()) }
        taps.touchDown() // Touched a different setting.
        repeat(9) { check(!tap()) }
        taps.reset()
        repeat(9) { check(!tap()) }
        check(tap())
        check(!tap())
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun versionUnlocksSettingsButDoesNotStartLogging() = withWindow { activity, clock ->
        val app = activity.application as KartingApplication
        val settings = RaceSettings(app.getSharedPreferences("settings", 0)) {}
        val updates = AppUpdates(app)
        val book = PilotBook(app, Club.DRIVE, BoxAccount(app))
        val open = mutableStateOf(false)
        RaceAssistant.init(app)
        activity.setContent(parent = clock) {
            KartingTheme {
                CompositionLocalProvider(LocalPilots provides book) {
                    if (open.value) RaceSettingsPage(activity, settings, updates, false) { open.value = false }
                }
            }
        }
        settle()
        open.value = true
        settle()
        val dialog = checkNotNull(ShadowDialog.getLatestDialog())
        check(dialog.isShowing)
        val sheet = checkNotNull(dialog.window)
        check(app.available == BuildConfig.DEBUG && !app.enabled && EngineerLog.sink == null)
        check((sheet.node(R.string.debug_toggle) != null) == BuildConfig.DEBUG)
        if (BuildConfig.DEBUG) {
            check(sheet.node(R.string.debug_hide) == null)
            return@withWindow
        }
        val prefs = app.getSharedPreferences("release-diagnostics", 0)
        val scroll = checkNotNull(sheet.findNode { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) })
        val range = scroll.config[SemanticsProperties.VerticalScrollAxisRange]
        check(scroll.config[SemanticsActions.ScrollBy].action?.invoke(0f, range.maxValue()) == true)
        settle()
        fun tap(resource: Int) {
            val row = checkNotNull(sheet.node(resource))
            val bounds = row.boundsInWindow
            check(!bounds.isEmpty) {
                "Row ${app.getString(resource)} at ${row.positionInWindow} size ${row.size} outside " +
                    "${sheet.decorView.width} x ${sheet.decorView.height}, scroll ${range.value()}/${range.maxValue()}"
            }
            val start = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, bounds.center.x, bounds.center.y, 0)
                dialog.dispatchTouchEvent(event)
                event.recycle()
            }
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(120, TimeUnit.MILLISECONDS)
        }
        repeat(5) { tap(R.string.app_version) }
        tap(R.string.updates_info)
        repeat(9) { tap(R.string.app_version) }
        check(!app.available && sheet.node(R.string.debug_toggle) == null)
        tap(R.string.app_version)
        settle()
        check(app.available && !app.enabled && prefs.getBoolean("unlocked", false))
        check(sheet.node(R.string.debug_toggle) != null && EngineerLog.sink == null)
        check(sheet.node(R.string.race_source) == null)
        sheet.click(R.string.debug_sources)
        check(app.sources && EngineerLog.sink == null)
        sheet.click(R.string.debug_toggle)
        check(app.enabled && EngineerLog.sink != null && sheet.node(R.string.debug_test_now) != null)
        EngineerLog.sink?.event("test event")
        check(EngineerJournal(app).events.value.any { it.contains("test event") })
        sheet.click(R.string.debug_hide)
        check(!app.available && !app.enabled && !app.sources && EngineerLog.sink == null && prefs.all.isEmpty())
        check(EngineerJournal(app).events.value.isEmpty())
        check(sheet.node(R.string.debug_title) == null)
        sheet.click(R.string.app_version)
        check(!app.available)
    }

    private fun withWindow(animate: Boolean = false, block: (ComponentActivity, CompositionContext) -> Unit) {
        // The spinner preview needs a real interval between simulated frames.
        if (animate) {
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val motion = object : MotionDurationScale { override val scaleFactor = if (animate) 1f else 0f }
            val clock = activity.window.decorView.createLifecycleAwareWindowRecomposer(
                Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate +
                    AndroidUiFrameClock(Choreographer.getInstance()) + motion, activity.lifecycle)
            try {
                block(activity, clock)
            } finally {
                EngineerLog.sink = null
            }
        }
    }

    @Test fun diagnosticsControlStartsAndStopsAnIsolatedTestAndClearsTheReport() = withWindow(animate = true) { activity, clock ->
        val root = activity.window
        val debug = activity.application as Diagnostics
        if (!debug.available) debug.unlock()
        RaceAssistant.init(activity.application)
        RaceAssistant.visibility(true)
        try {
            activity.setContent(parent = clock) {
                KartingTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) { debug.Settings(Club.DRIVE) {} }
                }
            }
            settle()
            check(!debug.enabled && EngineerLog.sink == null && root.node(R.string.debug_test_now) == null)
            root.click(R.string.debug_toggle)
            check(debug.enabled && root.node(R.string.debug_test_later) != null)
            LoadingStyle.entries.forEach { style ->
                root.click(style.label)
                check(root.node(style.label)?.config?.getOrNull(SemanticsProperties.Selected) == true)
            }
            root.click(R.string.debug_test_now)
            check(RaceAssistant.active?.simulation != null)
            root.click(R.string.debug_stop)
            check(RaceAssistant.active == null)
            root.click(R.string.debug_engineer_journal)
            val journal = checkNotNull(ShadowDialog.getLatestDialog()?.window)
            check(journal.node(R.string.debug_copy) != null)
            journal.click(R.string.debug_engineer_clear)
            check(journal.node(R.string.debug_engineer_empty) != null)
            journal.click(R.string.back)
            root.click(R.string.debug_test_later)
            check(RaceAssistant.active?.waiting == true)
            root.click(R.string.debug_toggle)
            check(!debug.enabled && EngineerLog.sink == null && RaceAssistant.active == null)
        } finally {
            RaceAssistant.active?.end()
            RaceAssistant.visibility(false)
        }
    }

    private fun settle() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
    }

    private fun Window.findNode(matches: (SemanticsNode) -> Boolean): SemanticsNode? {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (matches(node)) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        val root = (decorView as ViewGroup).descendants.filterIsInstance<RootForTest>().first()
        // A dialog can have a pending layout pass after a sheet or scroll animation.
        Snapshot.sendApplyNotifications()
        root.measureAndLayoutForTest()
        return find(root.semanticsOwner.rootSemanticsNode)
    }

    private fun Window.node(res: Int): SemanticsNode? {
        val label = context.getString(res)
        return findNode { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
        }
    }

    private fun Window.click(res: Int) {
        check(node(res)?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) { context.getString(res) }
        settle()
    }
}
