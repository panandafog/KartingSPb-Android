package com.panandafog.karting

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "ru-rRU-w360dp-h1800dp-hdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KartInsightLayoutTest {
    @Test fun insightsAreOptInAndDoNotControlTrends() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("insight-test", Context.MODE_PRIVATE)
        fun settings() = RaceSettings(prefs) { error("Unexpected data source change") }
        check(!settings().kartInsights)
        settings().showKartInsights(true)
        check(settings().kartInsights && !settings().kartTrends)
        settings().showKartTrends(true)
        settings().showKartInsights(false)
        check(!settings().kartInsights && settings().kartTrends)
    }

    @Test fun drawDailyChartAndExchangesOnNarrowScreen() {
        val day = 1797800400L
        val times = listOf(30552, 30112, 30430, 30370, 30560, 30063, 30078, 30200, 29996, 30022, 30112)
        val points = times.mapIndexed { i, t -> KartDay(day + (i - 12) * 86400, t) } + KartDay(day, 30160)
        val swap = KartSwap(day + 39000, day + 39900, "3", -167.0, -111.0, -139.0, true)
        val rotation = KartRotation(day + 43200, day + 46320, 30378.0, listOf(
            KartRotation.Entry("1", -166.0, 1..1), KartRotation.Entry("7", -110.0, 2..3),
            KartRotation.Entry("14", 14.0, 2..3), KartRotation.Entry("12", 84.0, 4..4),
            KartRotation.Entry("3", 176.0, 5..5)))
        val fixture = KartInsight(true, null, 11, 29996, 30022, 30063, 30136.0, points, listOf(swap), listOf(rotation))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.setContent {
                KartingTheme {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            KartGroupPlot(-0.5, listOf(-1.4, -1.05, -0.75, -0.5, -0.1, 0.0, 0.2, 0.2, 0.5, 0.87, 1.08))
                            KartInsights("7", listOf(fixture))
                            KartVoteBar("7", KartMatch("1", 2, 3, 0, 166, null, null))
                        }
                    }
                }
            }
            shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)
            val root = activity.window.decorView
            val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(image))
            val dir = File("build/reports/kart-previews").apply { mkdirs() }
            File(dir, "insights.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val accent = activity.getColor(R.color.karting_accent)
            fun hasPlot(from: Int, to: Int) = (from until to).any { y ->
                (0 until image.width).any { x -> image.getPixel(x, y) == accent }
            }
            check(hasPlot(0, image.height / 2) && hasPlot(image.height / 2, image.height))
            image.recycle()
        }
    }
}
