package com.panandafog.karting

import android.appwidget.AppWidgetManager
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

// Use the platform inflater, parcel reader and resources. No launcher permissions,
// account, network access or changes to the user's home screen are required.
@RunWith(AndroidJUnit4::class)
class WidgetDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val club = Club.NARVSKAYA
    private val stats = WidgetStats(club, "32.105", "36", "4", linked = true, podiums = "12",
        samples = List(12) { index -> WidgetSample(32500 - 35 * index, "07.05  17:20", index + 1) })
    private val data = WidgetResult(stats, 0, rank = WidgetRank(14, 32105, 490, 17),
        karts = listOf(WidgetKart("3", -0.5, null, 10), WidgetKart("5", -0.1, null, 3)))

    @Test fun allCardsCanBeInflatedInAllSizesAndEveryTheme() {
        val installed = AppWidgetManager.getInstance(context).installedProviders
            .filter { it.provider.packageName == context.packageName }
        check(installed.map { it.provider.className }.toSet() == WidgetKind.entries.map { it.receiver.name }.toSet())
        check(installed.all { it.configure?.className == WidgetConfigureActivity::class.java.name })
        for (kind in WidgetKind.entries) {
            for (theme in WidgetTheme.entries) {
                val options = WidgetOptions(theme = theme).forKind(kind)
                val instance = WidgetInstance(AppWidgetManager.INVALID_APPWIDGET_ID, kind, options, club)
                val compact = kind in listOf(WidgetKind.SUMMARY, WidgetKind.LATEST)
                checkCard(instance, if (compact) 110 else 212, 100)
                if (kind in listOf(WidgetKind.OVERVIEW, WidgetKind.PACE, WidgetKind.SPREAD)) {
                    checkCard(instance, 165, 232)
                }
                checkCard(instance, 264, 288)
                checkCard(instance, 330, if (kind == WidgetKind.OVERVIEW) 460 else 155)
                // A launcher may allocate a smaller content area than its reported grid slot.
                checkCard(instance, 304, 219, hostWidth = 272, hostHeight = 184)
                checkCard(instance, 224, 219, hostWidth = 192, hostHeight = 184)
            }
        }
    }

    private fun checkCard(instance: WidgetInstance, width: Int, height: Int,
                          hostWidth: Int = width, hostHeight: Int = height) {
        val kind = instance.kind
        val shown = data.shown(instance.options.limit)
        val card = clubStatsViews(context, shown.stats, width, kind.receiver.name, height, instance, shown)
        val parcel = Parcel.obtain()
        val remote = try {
            card.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
        val test = runCatching {
            val result = java.util.concurrent.FutureTask {
                val root = remote.apply(context, FrameLayout(context))
                remote.reapply(context, root)
                fun size(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * context.resources.displayMetrics.density).toInt(),
                    View.MeasureSpec.EXACTLY)
                root.measure(size(hostWidth), size(hostHeight))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                check(root.findViewById<TextView>(R.id.widget_club).text.isNotBlank())
                check(root.findViewById<View>(R.id.widget_header).height > 0)
                if (width == 165) check(root.findViewById<View>(R.id.widget_graph).visibility == View.VISIBLE)
                if (hostHeight < height && kind in listOf(WidgetKind.OVERVIEW, WidgetKind.SUMMARY, WidgetKind.WIDE, WidgetKind.PACE)) {
                    val best = root.findViewById<TextView>(R.id.widget_best)
                    check(best.text.toString() == stats.best && best.layout.height <= best.height)
                    check(root.findViewById<View>(R.id.widget_graph).height >= 40 * context.resources.displayMetrics.density)
                }
                if (kind == WidgetKind.OVERVIEW && height > 300) {
                    check(root.findViewById<ViewGroup>(R.id.widget_recent).childCount >= 5)
                    check(root.findViewById<View>(R.id.widget_graph).height > 0)
                }
                if (root.findViewById<View>(R.id.widget_graph)?.visibility == View.VISIBLE) {
                    val images = listOf(R.id.widget_graph_day, R.id.widget_graph_night).map { root.findViewById<ImageView>(it) }
                    val image = images.single { it.visibility == View.VISIBLE }
                    check(image.drawable != null && image.width > 0 && image.height > 0) {
                        "Visible chart has size ${image.width} × ${image.height}, drawable=${image.drawable != null}"
                    }
                }
            }
            instrumentation.runOnMainSync(result)
            result.get()
        }
        test.exceptionOrNull()?.let {
            throw AssertionError("$kind, ${instance.options.theme}, $width x $height in $hostWidth x $hostHeight", it)
        }
    }
}
