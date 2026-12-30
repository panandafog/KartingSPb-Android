package com.panandafog.karting

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.LongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "ru-rRU-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveDriverLayoutTest {
    @Test @Config(sdk = [28, 35])
    fun lapFillMovesBetweenTimingPacketsAndStopsWhenPaused() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val looper = shadowOf(Looper.getMainLooper())
            val now = System.currentTimeMillis()
            val row = LiveRow("pilot", lapStart = now - 2000, duration = 10000)
            lateinit var clock: LongState
            var compositions = 0
            val frames = BroadcastFrameClock()
            val recomposer = activity.window.decorView.createLifecycleAwareWindowRecomposer(
                Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate + frames, activity.lifecycle
            )
            var elapsed = 0L
            fun advance(milliseconds: Long = 24) {
                elapsed += milliseconds
                frames.sendFrame(elapsed * 1_000_000)
                Snapshot.sendApplyNotifications()
                looper.idle()
            }
            activity.setContent(parent = recomposer) {
                val tick = checkNotNull(rememberLapClock(listOf(row)))
                SideEffect { clock = tick; compositions++ }
                Box(Modifier.fillMaxSize().background(Color.Black).lapFill(row, tick, now))
            }
            looper.idleFor(100, TimeUnit.MILLISECONDS)
            repeat(3) { advance() }
            val root = activity.findViewById<View>(android.R.id.content)
            // Read only the bottom of the gradient. No timing data changes during the test.
            val strip = Bitmap.createBitmap(root.width, 1, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(strip).apply { translate(0f, 3f - root.height) }
            val initial = compositions
            val positions = List(12) {
                advance()
                root.draw(canvas)
                val background = strip.getPixel(root.width - 1, 0)
                (root.width - 1 downTo 0).firstOrNull { strip.getPixel(it, 0) != background } ?: -1
            }
            strip.recycle()
            // 720px over 10s is 1.728px per 24ms frame.
            check(positions.zipWithNext().all { (a, b) -> b - a in 1..3 }) { positions }
            check(compositions == initial)
            controller.pause()
            looper.idle()
            val stopped = clock.longValue
            repeat(3) { advance() }
            check(clock.longValue == stopped)
            controller.resume()
            repeat(3) { advance() }
            val resumed = clock.longValue
            advance()
            check(clock.longValue == resumed + 24)
            advance(10000)
            check(clock.longValue == row.lapEnd)
        }
    }

    @Test fun liveResultUsesTheWholeWindow() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val club = Club.PREMIUM
            val pilot = LiveRow("12", "Alex", "8", 3, 5, 33200, 33400, 1800, publicId = 24,
                average = 33602, previous = 33466, interval = 520, duration = 33602, lapStart = 1000)
            val board = Board("Заезд 12", listOf(pilot), null, phase = BoxPhase.RUNNING, raceID = "7",
                received = 19000, fastest = 32680, remaining = 8)
            val target = DisplayTarget(club, board, pilot)
            activity.setContent {
                KartingTheme {
                    LiveDriverPage(target, board.received, disconnected = false, present = true,
                        close = {}, openDisplay = {}) { Text(pilot.name) }
                }
            }
            shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
            val window = checkNotNull(ShadowDialog.getLatestDialog()?.window)
            val root = window.decorView
            val metrics = activity.resources.displayMetrics
            check(root.width >= metrics.widthPixels * .98 && root.height >= metrics.heightPixels * .9) {
                "Dialog was ${root.width}x${root.height} on ${metrics.widthPixels}x${metrics.heightPixels}"
            }
            val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(image))
            val dir = File("build/reports/live-previews").apply { mkdirs() }
            File(dir, "driver.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
    }
}
