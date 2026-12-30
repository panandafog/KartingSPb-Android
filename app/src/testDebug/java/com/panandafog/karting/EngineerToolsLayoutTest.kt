package com.panandafog.karting

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.android.asCoroutineDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog

@RunWith(EngineerRunner::class)
@Config(application = DebugApplication::class, sdk = [28, 35], qualifiers = "ru-rRU-w360dp-h800dp-xhdpi")
class EngineerToolsLayoutTest {
    @Test fun diagnosticsControlStartsAndStopsAnIsolatedTestAndClearsTheReport() {
        // An infinite preview needs a real interval between simulated frames.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = activity.window
            val clock = root.decorView.createLifecycleAwareWindowRecomposer(
                Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate +
                    AndroidUiFrameClock(Choreographer.getInstance()), activity.lifecycle)
            val debug = activity.application as Diagnostics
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
                    check(root.node(style.label)?.getOrNull(SemanticsProperties.Selected) == true)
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
                EngineerLog.sink = null
            }
        }
    }

    private fun settle() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS)
    }

    private fun Window.node(res: Int): SemanticsConfiguration? {
        val label = context.getString(res)
        fun find(node: SemanticsNode): SemanticsConfiguration? {
            val config = node.config
            if (config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return config
            return node.children.firstNotNullOfOrNull(::find)
        }
        val root = (decorView as ViewGroup).descendants.filterIsInstance<RootForTest>().first()
        return find(root.semanticsOwner.rootSemanticsNode)
    }

    private fun Window.click(res: Int) {
        check(node(res)?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) { context.getString(res) }
        settle()
    }
}
