package com.panandafog.karting

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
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
