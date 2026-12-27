package com.panandafog.karting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import androidx.core.view.descendants
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-rRU-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetLayoutTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val profile = WidgetStats(Club.NARVSKAYA, "32.605", "46", wins = "8", linked = true)

    private fun render(name: String, stats: WidgetStats?, width: Int, height: Int, previous: View? = null,
                       provider: String? = null): View {
        val views = clubStatsViews(context, stats, width, provider, height)
        val root = previous?.also { views.reapply(context, it) } ?: views.apply(context, FrameLayout(context))
        val density = context.resources.displayMetrics.density
        fun size(dp: Int) = MeasureSpec.makeMeasureSpec((dp * density).toInt(), MeasureSpec.EXACTLY)
        root.measure(size(width), size(height))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(image))
        val dir = File("build/reports/widget-previews").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        for (label in (root as ViewGroup).descendants.filterIsInstance<TextView>()) {
            if (label.text.isEmpty()) continue
            if (generateSequence<View>(label) { it.parent as? View }.any { it.visibility != View.VISIBLE }) continue
            assertTrue("$name: ${label.text}", label.width > 0 && label.layout.height <= label.height)
            assertEquals("$name: ${label.text}", 0, label.layout.getEllipsisCount(0))
            assertEquals("$name: ${label.text}", label.text.length, label.layout.getLineEnd(label.lineCount - 1))
            for (line in 0 until label.lineCount) {
                assertTrue("$name: ${label.text}", label.layout.getLineMax(line) <= label.layout.width + 1)
            }
        }
        return root
    }

    @Test fun narrowRussianLayoutAndRepeatedResizing() {
        val view = render("compact-ru", profile, 110, 110)
        val title = view.findViewById<TextView>(R.id.widget_club)
        assertEquals(context.getString(Club.NARVSKAYA.title), title.text.toString())
        assertNull(title.compoundDrawablesRelative[0])
        render("expanded-ru", profile, 310, 140, view)
        assertNotNull(title.compoundDrawablesRelative[0])
        render("compact-logout-ru", WidgetStats(Club.PRIMO), 110, 110, view)
        assertNull(title.compoundDrawablesRelative[0])
    }

    @Test fun resizesAndReusesTheSameHostAcrossClubsAndLogout() {
        val view = render("compact", profile, 155, 140)
        fun text(id: Int) = view.findViewById<TextView>(id).text.toString()
        assertTrue(text(R.id.widget_summary).contains("46"))
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_metrics).visibility)
        render("wide", profile, 320, 140, view)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_metrics).visibility)
        assertTrue(text(R.id.widget_extra).contains("8"))
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_summary).visibility)
        render("primo", WidgetStats(Club.PRIMO, "21.135", "10", laps = "121", linked = true), 270, 110, view)
        assertEquals("21.135", text(R.id.widget_best))
        assertEquals(context.getString(R.string.widget_latest), text(R.id.widget_best_label))
        assertTrue(text(R.id.widget_extra).contains("121"))
        render("signed-out", WidgetStats(Club.PRIMO), 155, 140, view)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_data).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_summary).visibility)
        assertEquals(context.getString(R.string.widget_profile), text(R.id.widget_empty))
    }

    @Test @Config(qualifiers = "en-rUS-xhdpi")
    fun handlesSmallLaunchersAndMissingResults() {
        assertTrue(widgetIsWide(0, WideClubStatsWidget::class.java.name))
        assertFalse(widgetIsWide(224, WideClubStatsWidget::class.java.name))
        assertTrue(widgetIsWide(225, ClubStatsWidget::class.java.name))
        render("minimum", profile.copy(best = "1:03.675"), 110, 110)
        render("threshold", profile, 225, 110)
        render("empty", null, 110, 110)
        render("no-results", WidgetStats(Club.DRIVE, linked = true), 110, 110)
    }

    @Test fun detailedWidgetsInRussian() = detailedWidgets("ru")

    @Test @Config(qualifiers = "en-rUS-xhdpi")
    fun detailedWidgetsInEnglish() = detailedWidgets("en")

    @Test @Config(sdk = [28], qualifiers = "ru-rRU-xhdpi")
    fun highlightsOnAndroidNine() = highlights("ru-9")

    private fun testHistory() = profile.copy(podiums = "19", samples = listOf(34140, 33562, 33721, 33019, 33177, 32854, 32940, 32605)
        .mapIndexed { index, time -> WidgetSample(time, "1$index.05  19:30", 8 - index) })
    private fun tiedLaps() = WidgetStats(Club.PRIMO, "1:03.125", "15", laps = "321", lastRank = "3", linked = true,
        samples = listOf(WidgetSample(63125, "#1"), WidgetSample(63125, "#2")))

    private fun highlights(language: String) {
        val full = testHistory()
        val primo = tiedLaps()
        val latest = LatestClubStatsWidget::class.java.name
        val top = TopClubStatsWidget::class.java.name
        val consistency = ConsistencyClubStatsWidget::class.java.name
        val result = render("latest-$language", full, 155, 155, provider = latest)
        val badge = result.findViewById<TextView>(R.id.widget_place)
        assertEquals("P1", badge.text.toString())
        render("latest-min-$language", full, 110, 110, result, latest)
        render("latest-primo-$language", primo, 110, 110, result, latest)
        assertEquals(View.GONE, badge.visibility)
        val drive = WidgetStats(Club.DRIVE, samples = listOf(WidgetSample(32000, "17.05  19:30", kart = "17")))
        render("latest-drive-$language", drive, 155, 155, result, latest)
        assertEquals("№17", badge.text.toString())
        val podium = render("top-$language", full, 329, 155, provider = top)
        val steps = podium.findViewById<ViewGroup>(R.id.widget_podium)
        fun stepText(index: Int, id: Int) = steps.getChildAt(index).findViewById<TextView>(id).text.toString()
        assertEquals(listOf("32.854", "32.605", "32.940"), (0..2).map { stepText(it, R.id.widget_time) })
        render("top-min-$language", full, 250, 110, podium, top)
        render("top-primo-$language", primo, 250, 110, podium, top)
        assertEquals(2, steps.childCount)
        assertEquals("#2", stepText(1, R.id.widget_stamp))
        render("top-one-$language", drive, 250, 110, podium, top)
        assertEquals(1, steps.childCount)
        val bars = render("consistency-$language", full, 329, 155, provider = consistency)
        val spread = bars.findViewById<TextView>(R.id.widget_best)
        assertEquals("1.535", spread.text.toString())
        render("consistency-primo-$language", primo, 250, 110, bars, consistency)
        assertEquals("0.000", spread.text.toString())
        render("consistency-one-$language", drive, 250, 110, bars, consistency)
        assertEquals(View.GONE, bars.findViewById<View>(R.id.widget_graph).visibility)
        for (provider in listOf(latest, top, consistency)) {
            val empty = render("empty-$provider-$language", WidgetStats(Club.DRIVE), 250, 110, provider = provider)
            assertEquals(View.VISIBLE, empty.findViewById<View>(R.id.widget_empty).visibility)
        }
    }

    private fun detailedWidgets(language: String) {
        highlights(language)
        val full = testHistory()
        val primo = tiedLaps()
        val pace = PaceClubStatsWidget::class.java.name
        val overview = OverviewClubStatsWidget::class.java.name
        val short = render("pace-$language", full, 329, 155, provider = pace)
        assertTrue(short.findViewById<TextView>(R.id.widget_delta).text.startsWith("−0.335"))
        val large = render("overview-$language", full, 329, 345, provider = overview)
        val rows = large.findViewById<ViewGroup>(R.id.widget_recent)
        assertEquals(3, rows.childCount)
        assertEquals("32.605", rows.getChildAt(0).findViewById<TextView>(R.id.widget_time).text.toString())
        render("overview-min-$language", full, 250, 230, large, overview)
        render("primo-overview-$language", primo, 290, 300, large, overview)
        assertEquals(2, rows.childCount)
        render("primo-pace-$language", primo, 250, 110, short, pace)
        render("one-$language", full.copy(samples = full.samples.take(1)), 250, 110, short, pace)
        assertEquals(View.GONE, short.findViewById<View>(R.id.widget_graph).visibility)
        render("one-large-$language", full.copy(samples = full.samples.take(1)), 250, 230, large, overview)
        assertEquals(1, rows.childCount)
        assertEquals("", short.findViewById<TextView>(R.id.widget_delta).text.toString())
        render("empty-$language", WidgetStats(Club.DRIVE), 310, 140, provider = overview)
    }
}
