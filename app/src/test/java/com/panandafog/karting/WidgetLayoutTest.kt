package com.panandafog.karting

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Parcel
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.descendants
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ru-rRU-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetLayoutTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val profile = WidgetStats(Club.NARVSKAYA, "32.605", "46", wins = "8", linked = true)

    private data class Card(val provider: Class<out ClubStatsWidget>, val width: Int = 329, val height: Int = 155)
    private val cards = listOf(
        Card(ClubStatsWidget::class.java, width = 155), Card(WideClubStatsWidget::class.java),
        Card(LatestClubStatsWidget::class.java, width = 155), Card(TopClubStatsWidget::class.java),
        Card(PaceClubStatsWidget::class.java), Card(OverviewClubStatsWidget::class.java, height = 345),
        Card(ConsistencyClubStatsWidget::class.java)
    )

    private fun View.drawWidget(width: Int, height: Int): Bitmap {
        val density = context.resources.displayMetrics.density
        fun size(dp: Int) = MeasureSpec.makeMeasureSpec((dp * density).toInt(), MeasureSpec.EXACTLY)
        measure(size(width), size(height))
        layout(0, 0, measuredWidth, measuredHeight)
        return Bitmap.createBitmap(measuredWidth, measuredHeight, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
    }

    private fun render(name: String, stats: WidgetStats?, width: Int, height: Int, previous: View? = null,
                       provider: String? = null): View {
        val views = clubStatsViews(context, stats, width, provider, height)
        val root = previous?.also { views.reapply(context, it) } ?: views.apply(context, FrameLayout(context))
        val image = root.drawWidget(width, height)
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

    @Test fun signingOutClearsTheCompactFooterEvenWhenReapplied() {
        val root = render("compact-before-logout", profile, 155, 155)
        render("compact-after-logout", WidgetStats(Club.NARVSKAYA), 155, 155, root)
        val footer = root.findViewById<ViewGroup>(R.id.widget_summary)
        assertEquals(View.GONE, footer.visibility)
        assertEquals(0, footer.childCount)
        assertTrue(root.findViewById<TextView>(R.id.widget_best).text.isEmpty())
    }

    @Test fun resizesAndReusesTheSameHostAcrossClubsAndLogout() {
        val view = render("compact", profile, 155, 140)
        fun text(id: Int) = view.findViewById<TextView>(id).text.toString()
        fun values() = (view as ViewGroup).descendants.filterIsInstance<TextView>()
            .filter { it.id == R.id.widget_value }.map { it.text.toString() }.toList()
        assertEquals(listOf("46"), values())
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_metrics).visibility)
        render("wide", profile, 320, 140, view)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_metrics).visibility)
        assertEquals(listOf("46", "8"), values())
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_summary).visibility)
        render("primo", WidgetStats(Club.PRIMO, "21.135", "10", laps = "121", linked = true), 270, 110, view)
        assertEquals("21.135", text(R.id.widget_best))
        assertEquals(context.getString(R.string.widget_latest), text(R.id.widget_best_label))
        assertEquals(listOf("10", "121"), values())
        render("signed-out", WidgetStats(Club.PRIMO), 155, 140, view)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_data).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_summary).visibility)
        assertEquals(context.getString(R.string.widget_profile), text(R.id.widget_empty))
    }

    @Test @Config(qualifiers = "en-rUS-xhdpi")
    fun handlesSmallLaunchersAndMissingResults() {
        assertTrue(widgetIsWide(0, WideClubStatsWidget::class.java.name))
        assertFalse(widgetIsWide(211, WideClubStatsWidget::class.java.name))
        assertTrue(widgetIsWide(212, WideClubStatsWidget::class.java.name))
        assertFalse(widgetIsWide(224, ClubStatsWidget::class.java.name))
        assertTrue(widgetIsWide(225, ClubStatsWidget::class.java.name))
        render("minimum", profile.copy(best = "1:03.675"), 110, 110)
        render("threshold", profile, 225, 110)
        render("empty", null, 110, 110)
        render("no-results", WidgetStats(Club.DRIVE, linked = true), 110, 110)
    }

    @Test fun detailedWidgetsInRussian() = detailedWidgets("ru")

    @Test @Config(qualifiers = "en-rUS-xhdpi")
    fun detailedWidgetsInEnglish() = detailedWidgets("en")

    @Test @Config(qualifiers = "ru-rRU-night-xhdpi")
    fun nightWidgetsInRussian() = detailedWidgets("ru-night")

    @Test @Config(qualifiers = "en-rUS-night-xhdpi")
    fun nightWidgetsInEnglish() = detailedWidgets("en-night")

    @Test @Config(sdk = [28], qualifiers = "ru-rRU-xhdpi")
    fun widgetsOnAndroidNine() = detailedWidgets("ru-9")

    @Test @Config(sdk = [28], qualifiers = "ru-rRU-night-xhdpi")
    fun nightWidgetsOnAndroidNine() = detailedWidgets("ru-night-9")

    @Test @Config(sdk = [28], qualifiers = "en-rUS-xhdpi")
    fun englishWidgetsOnAndroidNine() = detailedWidgets("en-9")

    @Test @Config(sdk = [28], qualifiers = "en-rUS-night-xhdpi")
    fun englishNightWidgetsOnAndroidNine() = detailedWidgets("en-night-9")

    @Test @Config(sdk = [28, 35])
    @Suppress("DEPRECATION")
    fun launcherOffersEveryVariantWithADistinctPreview() {
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setPackage(context.packageName)
        val receivers = context.packageManager.queryBroadcastReceivers(intent, PackageManager.GET_META_DATA)
        assertEquals(cards.map { it.provider.name }.toSet(), receivers.map { it.activityInfo.name }.toSet())
        val previews = receivers.map { receiver ->
            val resource = receiver.activityInfo.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER)
            context.resources.getXml(resource).use { xml ->
                while (xml.next() != XmlPullParser.START_TAG) { /* Skip the XML header. */ }
                val android = "http://schemas.android.com/apk/res/android"
                val preview = xml.getAttributeResourceValue(android, "previewImage", 0)
                assertNotNull(context.getDrawable(preview))
                preview
            }
        }
        assertEquals(cards.size, previews.distinct().size)
    }

    @Test @Config(sdk = [28, 35])
    fun denseLauncherKeepsEachWidgetDistinct() {
        val history = testHistory()
        fun dense(provider: Class<*>, width: Int = 212, height: Int = 100) =
            render("dense-${provider.simpleName}", history, width, height, provider = provider.name)
        assertEquals(View.VISIBLE, dense(ClubStatsWidget::class.java, 110).findViewById<View>(R.id.widget_summary).visibility)
        assertEquals(View.VISIBLE, dense(WideClubStatsWidget::class.java).findViewById<View>(R.id.widget_metrics).visibility)
        assertEquals("P1", dense(LatestClubStatsWidget::class.java, 110).findViewById<TextView>(R.id.widget_place).text)
        assertEquals(3, dense(TopClubStatsWidget::class.java).findViewById<ViewGroup>(R.id.widget_podium).childCount)
        assertEquals(3, dense(OverviewClubStatsWidget::class.java, height = 210).findViewById<ViewGroup>(R.id.widget_recent).childCount)
        assertEquals(context.getString(R.string.widget_spread),
            dense(ConsistencyClubStatsWidget::class.java).findViewById<TextView>(R.id.widget_best_label).text)
        assertEquals(View.VISIBLE, dense(PaceClubStatsWidget::class.java).findViewById<View>(R.id.widget_graph).visibility)
    }

    // The launcher keeps a parcel, not a live reference to the app. It can inflate it in
    // either theme without asking the provider for a fresh snapshot first.
    @Test @Config(sdk = [28, 35])
    fun cachedWidgetsFollowLauncherTheme() {
        val history = testHistory()
        fun layout(card: Card): RemoteViews {
            val parcel = Parcel.obtain()
            try {
                clubStatsViews(context, history, card.width, card.provider.name, card.height).writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                return RemoteViews.CREATOR.createFromParcel(parcel)
            } finally {
                parcel.recycle()
            }
        }
        fun draw(card: Card, views: RemoteViews) =
            views.apply(context, FrameLayout(context)).drawWidget(card.width, card.height)
        for (night in listOf(true, false)) {
            val cached = cards.associateWith(::layout)
            val previousSurface = context.getColor(R.color.widget_surface)
            RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
            assertNotEquals(previousSurface, context.getColor(R.color.widget_surface))
            val stale = cards.filter { card ->
                val fromCache = draw(card, cached.getValue(card))
                val fresh = draw(card, layout(card))
                val mismatch = !fresh.sameAs(fromCache)
                fromCache.recycle()
                fresh.recycle()
                mismatch
            }
            assertTrue("night=$night, stale ${stale.map { it.provider.simpleName }}", stale.isEmpty())
        }
    }

    @Test fun portraitUsesTheAvailableHeightInsteadOfTheLandscapeMinimum() {
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 280)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 92)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 300)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 420)
        }
        val views = clubWidgetLayouts(context, testHistory(), options, OverviewClubStatsWidget::class.java.name)
        val root = views.apply(context, FrameLayout(context))
        assertEquals(3, root.findViewById<ViewGroup>(R.id.widget_recent).childCount)
    }

    @Test fun largeWidgetsBoundTheirChartBitmaps() {
        val samples = testHistory().samples
        for (bitmap in listOf(paceChart(context, samples, 1800, 900, true), spreadChart(context, samples, 1800, 900))) {
            assertTrue(bitmap.byteCount <= 512 * 1024)
            bitmap.recycle()
        }
    }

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
        val surface = context.getColor(R.color.widget_surface)
        assertEquals(language.contains("night"), ColorUtils.calculateLuminance(surface) < 0.5)
        for (ink in listOf(R.color.widget_primary, R.color.widget_secondary, R.color.widget_faster, R.color.widget_slower)) {
            assertTrue(ColorUtils.calculateContrast(context.getColor(ink), surface) >= 4.5)
        }
        assertTrue(ColorUtils.calculateContrast(context.getColor(R.color.widget_accent_ink), surface) >= 3)
        val full = testHistory()
        render("summary-$language", full, 155, 155)
        render("wide-$language", full, 329, 155, provider = WideClubStatsWidget::class.java.name)
        highlights(language)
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
