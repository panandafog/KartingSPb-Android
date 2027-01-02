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
        Card(ConsistencyClubStatsWidget::class.java), Card(FormClubStatsWidget::class.java),
        Card(RankClubStatsWidget::class.java), Card(KartsClubStatsWidget::class.java), Card(ActionsClubStatsWidget::class.java)
    )

    private fun View.drawWidget(width: Int, height: Int): Bitmap {
        val density = context.resources.displayMetrics.density
        fun size(dp: Int) = MeasureSpec.makeMeasureSpec((dp * density).toInt(), MeasureSpec.EXACTLY)
        measure(size(width), size(height))
        layout(0, 0, measuredWidth, measuredHeight)
        return Bitmap.createBitmap(measuredWidth, measuredHeight, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
    }

    private fun sampleResult(stats: WidgetStats) =
        WidgetInstance(AppWidgetManager.INVALID_APPWIDGET_ID, WidgetKind.OVERVIEW, WidgetOptions(), stats.club)
            .example().copy(stats = stats)

    private fun render(name: String, stats: WidgetStats?, width: Int, height: Int, previous: View? = null,
                       provider: String? = null, result: WidgetResult? = null, instance: WidgetInstance? = null,
                       hostWidth: Int = width, hostHeight: Int = height): View {
        val views = clubStatsViews(context, stats, width, provider, height, instance, result)
        val root = previous?.also { views.reapply(context, it) } ?: views.apply(context, FrameLayout(context))
        val image = root.drawWidget(hostWidth, hostHeight)
        val dir = File("build/reports/widget-previews").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        val graph = root.findViewById<View>(R.id.widget_graph)
        if (graph?.visibility == View.VISIBLE) {
            assertTrue("$name: invisible graph ${graph.width} x ${graph.height}", graph.width > 0 && graph.height > 0)
        }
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
                assertEquals(WidgetConfigureActivity::class.java.name, xml.getAttributeValue(android, "configure"))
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
        val overview = dense(OverviewClubStatsWidget::class.java, height = 210)
        assertEquals(View.VISIBLE, overview.findViewById<View>(R.id.widget_graph).visibility)
        assertEquals(0, overview.findViewById<ViewGroup>(R.id.widget_recent).childCount)
        assertEquals(context.getString(R.string.widget_spread),
            dense(ConsistencyClubStatsWidget::class.java).findViewById<TextView>(R.id.widget_best_label).text)
        assertEquals(View.VISIBLE, dense(PaceClubStatsWidget::class.java).findViewById<View>(R.id.widget_graph).visibility)
    }

    @Test @Config(sdk = [28, 35])
    fun launcherInsetsLeaveRoomForBestTimeAndTrend() {
        // MIUI reports the grid slot, then insets the RemoteViews on all four sides.
        val full = testHistory()
        val data = sampleResult(full)
        val density = context.resources.displayMetrics.density
        for (width in listOf(224, 304)) {
            for (kind in WidgetKind.entries) {
                val root = render("insets-$width-${kind.name}", full, width, 219,
                    provider = kind.receiver.name, result = data, hostWidth = width - 32, hostHeight = 184)
                if (kind in listOf(WidgetKind.OVERVIEW, WidgetKind.SUMMARY, WidgetKind.WIDE, WidgetKind.PACE)) {
                    val time = root.findViewById<TextView>(R.id.widget_best)
                    assertEquals(full.best, time.text.toString())
                    assertTrue("${kind.name}: clipped time", time.height / density >= 24f)
                    assertTrue("${kind.name}: squashed graph", root.findViewById<View>(R.id.widget_graph).height / density >= 40f)
                }
            }
        }
    }

    // The launcher keeps a parcel, not a live reference to the app. It can inflate it in
    // either theme without asking the provider for a fresh snapshot first.
    @Test @Config(sdk = [28, 35])
    fun cachedWidgetsFollowLauncherTheme() {
        val history = testHistory()
        fun layout(card: Card): RemoteViews {
            val parcel = Parcel.obtain()
            try {
                clubStatsViews(context, history, card.width, card.provider.name, card.height,
                    result = sampleResult(history)).writeToParcel(parcel, 0)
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

    @Test @Config(sdk = [28, 35])
    fun firstOverviewKeepsItsLayoutAsHistoryArrivesAndClearsOnReuse() {
        val provider = OverviewClubStatsWidget::class.java.name
        val initial = render("overview-no-history", profile, 270, 416, provider = provider)
        val graph = initial.findViewById<View>(R.id.widget_graph)
        val hint = initial.findViewById<TextView>(R.id.widget_hint)
        val rows = initial.findViewById<ViewGroup>(R.id.widget_recent)
        assertEquals(View.GONE, graph.visibility)
        assertEquals(context.getString(R.string.widget_open_history), hint.text.toString())
        assertEquals("32.605", initial.findViewById<TextView>(R.id.widget_best).text.toString())
        val full = testHistory()
        render("overview-first-load", full, 270, 416, initial, provider)
        assertEquals(View.GONE, hint.visibility)
        assertEquals(View.VISIBLE, graph.visibility)
        assertTrue(graph.height > 0)
        assertEquals(5, rows.childCount)
        render("overview-single", full.copy(samples = full.samples.take(1)), 250, 230, initial, provider)
        assertEquals(context.getString(R.string.widget_more), hint.text.toString())
        assertEquals(View.VISIBLE, hint.visibility)
        render("overview-reset", profile.copy(races = "0", best = null), 250, 230, initial, provider)
        assertEquals(View.GONE, graph.visibility)
        assertEquals(context.getString(R.string.empty), hint.text.toString())
        assertEquals(0, rows.childCount)
        assertEquals("", initial.findViewById<TextView>(R.id.widget_series).text.toString())
        for (card in cards.filter { it.provider in listOf(LatestClubStatsWidget::class.java, PaceClubStatsWidget::class.java,
            TopClubStatsWidget::class.java, ConsistencyClubStatsWidget::class.java) }) {
            val root = render("no-history-${card.provider.simpleName}", profile, card.width, card.height, provider = card.provider.name)
            assertEquals(context.getString(R.string.widget_open_history), root.findViewById<TextView>(R.id.widget_empty).text.toString())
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

    @Test @Config(sdk = [28, 35])
    fun pinnedColorsOverrideTheLauncherAndDoNotSurviveASwitchBackToSystem() {
        val full = testHistory()
        val result = sampleResult(full)
        for (card in cards) {
            val kind = requireNotNull(WidgetKind.find(card.provider.name))
            val light = WidgetInstance(0, kind, WidgetOptions(theme = WidgetTheme.LIGHT).forKind(kind), full.club)
            val dark = light.copy(options = light.options.copy(theme = WidgetTheme.DARK))
            fun paint(instance: WidgetInstance, previous: View?, expectDark: Boolean): View {
                val views = clubStatsViews(context, full, card.width, card.provider.name, card.height, instance, result)
                val view = previous?.also { views.reapply(context, it) } ?: views.apply(context, FrameLayout(context))
                val image = view.drawWidget(card.width, card.height)
                val surface = image.getPixel(image.width / 2, 4)
                val ink = view.findViewById<TextView>(R.id.widget_club).currentTextColor
                assertEquals(kind.name, expectDark, ColorUtils.calculateLuminance(surface) < .5)
                assertTrue(kind.name, ColorUtils.calculateContrast(ink, surface) >= 4.5)
                val graph = view.findViewById<View>(R.id.widget_graph)
                if (graph?.visibility == View.VISIBLE) {
                    assertEquals(kind.name, expectDark, view.findViewById<View>(R.id.widget_graph_night).visibility == View.VISIBLE)
                    assertEquals(kind.name, !expectDark, view.findViewById<View>(R.id.widget_graph_day).visibility == View.VISIBLE)
                }
                image.recycle()
                return view
            }
            val view = paint(dark, null, true)
            val again = paint(light, view, false)
            assertEquals(1, (again as ViewGroup).childCount)
            RuntimeEnvironment.setQualifiers("+night")
            paint(light, null, false)
            paint(light.copy(options = WidgetOptions().forKind(kind)), null, true)
            RuntimeEnvironment.setQualifiers("+notnight")
        }
    }

    @Test @Config(sdk = [28, 35])
    fun sameOverviewGrowsFromTwoMetricsToAChartAndHistory() {
        val provider = OverviewClubStatsWidget::class.java.name
        val full = testHistory()
        val tiny = render("adaptive-small", full, 130, 110, provider = provider)
        assertEquals(View.VISIBLE, tiny.findViewById<View>(R.id.widget_summary).visibility)
        val narrow = render("adaptive-narrow", full, 165, 232, tiny, provider)
        assertEquals(View.VISIBLE, narrow.findViewById<View>(R.id.widget_graph).visibility)
        val low = render("adaptive-low", full, 264, 96, narrow, provider)
        assertEquals(View.GONE, low.findViewById<View>(R.id.widget_empty).visibility)
        assertEquals(View.VISIBLE, low.findViewById<View>(R.id.widget_data).visibility)
        val compact = render("adaptive-medium", full, 290, 130, provider = provider)
        assertEquals(View.VISIBLE, compact.findViewById<View>(R.id.widget_graph).visibility)
        val chart = render("adaptive-chart", full, 315, 195, provider = provider)
        assertEquals(0, chart.findViewById<ViewGroup>(R.id.widget_recent).childCount)
        assertEquals(View.VISIBLE, chart.findViewById<View>(R.id.widget_change).visibility)
        val history = render("adaptive-large", full, 315, 320, chart, provider)
        assertEquals(3, history.findViewById<ViewGroup>(R.id.widget_recent).childCount)
        val phone = render("adaptive-phone", full, 264, 488, history, provider)
        assertEquals(View.VISIBLE, phone.findViewById<View>(R.id.widget_change).visibility)
        assertEquals(7, phone.findViewById<ViewGroup>(R.id.widget_recent).childCount)
        val tall = render("adaptive-tall", full, 315, 454, chart, provider)
        assertEquals(6, tall.findViewById<ViewGroup>(R.id.widget_recent).childCount)
        assertTrue(tall.findViewById<View>(R.id.widget_graph).height > 0)
    }

    @Test @Config(sdk = [28, 35])
    fun examplesFollowClubPeriodAndLengthButAreNeverCreatedForInstalledWidgets() {
        val kind = WidgetKind.OVERVIEW
        val item = WidgetInstance(AppWidgetManager.INVALID_APPWIDGET_ID, kind,
            WidgetOptions(Club.PREMIUM, WidgetPeriod.MONTH, 12, WidgetTheme.DARK), Club.PREMIUM)
        val data = item.example()
        assertEquals(12, data.stats.samples.size)
        val root = render("settings-example-ru", data.stats, 350, 260, result = data, instance = item)
        assertTrue(root.findViewById<TextView>(R.id.widget_club).text.contains(context.getString(Club.PREMIUM.title)))
        assertEquals(context.getString(R.string.widget_month), root.findViewById<TextView>(R.id.widget_header_info).text)
        assertFalse(root.findViewById<View>(R.id.widget_graph).hasOnClickListeners())
        assertThrows(IllegalArgumentException::class.java) { item.copy(id = 3).example() }
        val primo = item.copy(club = Club.PRIMO, options = WidgetOptions(Club.PRIMO))
        assertTrue(primo.example().stats.lapSeries)
        assertFalse(primo.copy(kind = WidgetKind.FORM).example().stats.lapSeries)
        assertTrue(primo.copy(kind = WidgetKind.KARTS).example().karts.all { it.average != null })
    }

    @Test @Config(sdk = [28, 35])
    fun squareComparisonsUseTheAvailableHeightAndOnlyShowKnownGaps() {
        val full = testHistory()
        val data = sampleResult(full)
        val rank = RankClubStatsWidget::class.java.name
        val card = render("rank-square-ru", full, 264, 288, provider = rank, result = data)
        val metrics = card.findViewById<ViewGroup>(R.id.widget_metrics)
        assertEquals(3, metrics.childCount)
        assertEquals("32.115", metrics.getChildAt(1).findViewById<TextView>(R.id.widget_value).text.toString())
        val unknown = data.copy(rank = WidgetRank(17, 34102, null))
        render("rank-unknown-ru", full, 212, 224, card, rank, unknown)
        assertEquals(1, metrics.childCount)
        val first = data.copy(rank = WidgetRank(1, 32000, 0))
        render("rank-leading-ru", full, 212, 224, card, rank, first)
        assertEquals(2, metrics.childCount)
        val form = render("form-square-ru", full, 264, 288,
            provider = FormClubStatsWidget::class.java.name, result = data)
        assertTrue(form.findViewById<View>(R.id.widget_graph).width > form.width / 2)
    }

    @Test @Config(sdk = [28, 35], fontScale = 1.35f)
    fun increasedFontScaleAndLongTimesDoNotClipOrHideControls() {
        val full = testHistory().copy(best = "1:03.504")
        val saved = sampleResult(full).copy(failed = true, updated = 1_700_000_000L)
        val pending = saved.copy(loading = true)
        for (card in cards) {
            val id = card.provider.name
            val width = if (card.width < 200) 135 else 270
            val original = render("large-type-${card.provider.simpleName}", full, width, card.height, provider = id, result = saved)
            render("updating-${card.provider.simpleName}", full, width, card.height, original, id, pending)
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
        val result = sampleResult(full)
        for (kind in listOf(WidgetKind.FORM, WidgetKind.RANK, WidgetKind.KARTS, WidgetKind.ACTIONS)) {
            val name = kind.name.lowercase()
            val view = render("$name-$language", full, 329, 155, provider = kind.receiver.name, result = result)
            val square = render("$name-tall-$language", full, 264, 288, provider = kind.receiver.name, result = result)
            if (kind == WidgetKind.ACTIONS) {
                assertEquals(context.getString(R.string.radio_title), square.findViewById<TextView>(R.id.widget_engineer).text)
                assertTrue(square.findViewById<View>(R.id.widget_live).width > square.width / 2)
            }
            if (kind == WidgetKind.KARTS) {
                val picks = square.findViewById<ViewGroup>(R.id.widget_podium)
                assertEquals(3, picks.childCount)
                assertTrue(picks.getChildAt(1).top >= picks.getChildAt(0).bottom)
            }
            render("$name-min-$language", full, 212, 100, view, kind.receiver.name, result)
            when (kind) {
                WidgetKind.FORM -> assertTrue(view.findViewById<TextView>(R.id.widget_best).text.startsWith("−0."))
                WidgetKind.RANK -> assertEquals("#12", view.findViewById<TextView>(R.id.widget_best).text)
                WidgetKind.KARTS -> assertEquals(3, view.findViewById<ViewGroup>(R.id.widget_podium).childCount)
                else -> assertTrue(view.findViewById<View>(R.id.widget_engineer).height >= 50)
            }
        }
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
