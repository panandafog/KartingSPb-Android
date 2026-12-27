package com.panandafog.karting

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import kotlinx.coroutines.android.asCoroutineDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "ru-rRU-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SheetLayoutTest {
    private fun settle() {
        // Deliver state writes to this test's recomposer before advancing Robolectric's frame clock.
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
    }

    // Robolectric resets the looper and choreographer between tests. Use the current
    // pair so sheet animations aren't queued on a previous test's frame clock.
    private fun ComponentActivity.frameClock() = window.decorView.createLifecycleAwareWindowRecomposer(
        Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate + AndroidUiFrameClock(Choreographer.getInstance()),
        lifecycle
    )

    @Test fun dismissingRemovalByBackOrOutsideTapNeverConfirms() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val open = mutableStateOf(false)
            var confirmed = false
            activity.setContent(parent = activity.frameClock()) {
                KartingTheme {
                    if (open.value) ConfirmationSheet(R.string.erase_confirm, activity.getString(R.string.erase_details),
                        R.string.erase_data, dismiss = { open.value = false }, destructive = true) { confirmed = true }
                }
            }

            fun show(): android.app.Dialog {
                open.value = true
                settle()
                return checkNotNull(ShadowDialog.getLatestDialog()).also { check(it.isShowing) }
            }
            val first = show()
            @Suppress("DEPRECATION")
            first.onBackPressed()
            settle()
            check(!open.value && !first.isShowing && !confirmed)

            val second = show()
            val start = SystemClock.uptimeMillis()
            val root = checkNotNull(second.window).decorView
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, root.width / 2f, root.height / 8f, 0)
                second.dispatchTouchEvent(event)
                event.recycle()
            }
            settle()
            check(!open.value && !second.isShowing && !confirmed)
        }
    }

    @Test fun transferUsesSecureFullScreenWindow() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent(parent = activity.frameClock()) {
                KartingTheme { SignInQRPage(Club.PREMIUM, "sample-only") {} }
            }
            settle()
            val window = checkNotNull(ShadowDialog.getLatestDialog()?.window)
            check(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            val metrics = activity.resources.displayMetrics
            check(window.decorView.width >= metrics.widthPixels * .98)
            check(window.decorView.height >= metrics.heightPixels * .9)
        }
    }
}
