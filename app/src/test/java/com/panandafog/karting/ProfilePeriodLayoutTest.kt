package com.panandafog.karting

import android.app.Application
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AndroidUiFrameClock
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.*
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35], qualifiers = "ru-rRU-w360dp-h800dp-xhdpi")
class ProfilePeriodLayoutTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun missingPortraitsRetryWithoutFlickerOrReusingAnotherPilotsPhoto() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val page = mutableStateOf<PageRefresh?>(null)
        val pilot = mutableStateOf(1)
        val photo = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        var loads = 0
        withLayout({
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalPageRefresh provides page.value) {
                val id = pilot.value
                val result = key(id) {
                    rememberPortrait {
                        loads++
                        if (loads == 2 || loads == 4) photo else null
                    }
                }
                Text(if (result === photo) "photo $id" else "initials $id")
            }
        }) { _, window ->
            check(loads == 1 && window.node("initials 1") != null)
            page.value = PageRefresh(1)
            settle()
            check(loads == 2 && window.node("photo 1") != null)
            page.value = PageRefresh(2)
            settle()
            check(loads == 2 && window.node("photo 1") != null)
            pilot.value = 2
            settle()
            check(loads == 3 && window.node("initials 2") != null)
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            settle()
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            settle()
            check(loads == 4 && window.node("photo 2") != null)
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }

    @Test fun matchingPilotIsShownInBothSourcesAndOpensTheRightProtocol() {
        val store = FinishStore(folder.root, Club.PREMIUM)
        val driver = Driver("1", "Лётчик", "4", "31.000", 1, null, null, emptyList(), person = "123")
        val saved = LiveFinish("s1", "Saved", 100, 100, 120, listOf(driver))
        val personal = PersonalRace("p1", "Personal", "01.01.2026", "31.200", 4)
        val roster = listOf(ProtocolPilot("Лётчик", "123"))
        val index = ProtocolIndex(listOf(personal), mapOf(personal.id to roster), loading = false)
        runBlocking { store.save(saved) }
        var savedId: Long? = null
        var race: PersonalRace? = null
        withLayout({
            FinishList(store, null, "летч", index, { error("Unexpected retry") }, { savedId = it }, { race = it })
        }) { _, window ->
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (window.node("Saved") == null && System.nanoTime() < deadline) settle()
            check(window.node("Лётчик") != null)
            window.click("Personal")
            check(race == personal && savedId == null)
            window.click("Saved")
            check(runBlocking { store.details(checkNotNull(savedId)) } == saved)
        }
    }

    @Test fun kartWindowsStayIndependentAndAllTimeLoadsOnlyRecordedLaps() {
        val store = FinishStore(folder.root, Club.PREMIUM)
        val laps = listOf(Lap(1, "31.702", null, null, true, 31702, live = LiveLapInfo("7", null, null, null, null)))
        val driver = Driver("1", "Pilot", "7", "30.020", 2, null, null, laps)
        runBlocking { store.save(LiveFinish("S", "Old heat", 100, 100, 130, listOf(driver))) }
        withLayout({
            Column {
                KartPeriods(7, canShowSaved = true) { period ->
                    if (period == null) SavedKartHistory(store, "7") else Text("Window $period")
                }
            }
        }) { activity, window ->
            check(window.node("Window 7") != null)
            window.click(activity.getString(R.string.day))
            check(window.node("Window 1") != null && window.node("Window 7") == null)
            window.click(activity.getString(R.string.kart_all_time))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (window.node("Old heat") == null && System.nanoTime() < deadline) settle()
            check(window.node("Old heat") != null && window.node("31.702") != null && window.node("30.020") == null)
            window.click(activity.getString(R.string.fortnight))
            check(window.node("Window 14") != null && window.node("Old heat") == null)
            window.click(activity.getString(R.string.week))
            check(window.node("Window 7") != null)
        }
    }

    @Test fun primoKartCanOpenTheSelectedHeatWithoutLoopingBackToItself() {
        val run = PrimoKartRun(org.json.JSONObject("""{"kart":7,"heat":18,"time":21999,
            "name":"Kart race","date":"01.02.2026","clock":"14:00","pilot":"Test pilot"}"""))
        val data = Load.Ready(listOf(PrimoKart(7, 21999, 21999, 1, listOf(run))))
        var target: Race? = null
        var back: (() -> Unit)? = null
        withLayout({
            androidx.compose.runtime.CompositionLocalProvider(LocalPrimoKartRace provides { race, dismiss ->
                val path = LocalPrimoKartPath.current
                check(primoKartNumber("07", path) == null && primoKartNumber("8", path) == 8)
                androidx.compose.runtime.DisposableEffect(race) {
                    target = race
                    back = dismiss
                    onDispose { target = null; back = null }
                }
            }) {
                PrimoKartWindow(7, {}, ranking = data)
            }
        }) { _, _ ->
            val sheet = checkNotNull(ShadowDialog.getLatestDialog()?.window)
            sheet.click("Test pilot")
            check(target?.id == 18L)
            checkNotNull(back).invoke()
            settle()
            check(target == null && sheet.node("Test pilot") != null)
        }
    }

    @Test fun primoCardsKeepThePeriodControlWhenTheKartIsAbsent() {
        withLayout({
            Column {
                KartPeriods(14, canShowSaved = false) { period ->
                    val rows = listOf(PrimoKart(if (period == 1) 3 else 7, 21999, 22100, 5, emptyList()))
                    PrimoKartResults(7, Load.Ready(rows), { error("Unexpected retry") }) { error("No runs") }
                }
            }
        }) { activity, window ->
            check(window.node("21.999") != null && window.node(activity.getString(R.string.kart_all_time)) == null)
            window.click(activity.getString(R.string.day))
            check(window.node("21.999") == null && window.node(activity.getString(R.string.kart_empty)) != null)
            window.click(activity.getString(R.string.week))
            check(window.node("21.999") != null && window.node(activity.getString(R.string.kart_empty)) == null)
        }
    }

    @Test fun myResultRemainsVisibleWhenTheProtocolHasNoRows() {
        val race = PersonalRace("r1", "Sprint", "", "33.007", 3)
        val protocol = Load.Ready(emptyList<Driver>())
        withLayout({
            Results(protocol, rememberLazyListState(), {},
                header = race.resultHeader(protocol, null)) { error("No drivers") }
        }) { activity, window ->
            check(window.node(activity.getString(R.string.my_result)) != null && window.node("33.007") != null)
            check(window.node(activity.getString(R.string.my_result_median)) == null)
            check(window.node(activity.getString(R.string.my_result_archive)) == null)
        }
    }

    @Test fun unavailablePersonalProtocolPreservesSummaryAndArchiveAccess() {
        val race = PersonalRace("r1", "Sprint", "", "33.007", 3)
        var archive = false
        val protocol = androidx.compose.runtime.mutableStateOf<Load<Driver>>(Load.Error)
        withLayout({
            Results(protocol.value, rememberLazyListState(), { protocol.value = Load.Loading },
                header = race.resultHeader(protocol.value) { archive = true }) { error("No drivers") }
        }) { activity, window ->
            check(window.node("33.007") != null && window.node(activity.getString(R.string.failed)) != null)
            check(window.node(activity.getString(R.string.my_result_median)) == null)
            window.click(activity.getString(R.string.my_result_archive))
            check(archive && protocol.value == Load.Error)
            window.click(activity.getString(R.string.retry))
            check(protocol.value == Load.Loading && window.node(activity.getString(R.string.retry)) == null)
            check(window.node("33.007") != null && window.node(activity.getString(R.string.my_result_archive)) != null)
        }
    }

    private fun withLayout(content: @androidx.compose.runtime.Composable () -> Unit,
                           verify: (ComponentActivity, Window) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val window = activity.window
            val clock = window.decorView.createLifecycleAwareWindowRecomposer(
                Handler(Looper.getMainLooper()).asCoroutineDispatcher().immediate +
                    AndroidUiFrameClock(Choreographer.getInstance()), activity.lifecycle)
            activity.setContent(parent = clock) { KartingTheme { content() } }
            settle()
            verify(activity, window)
        }
    }

    private fun settle() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
    }

    private fun Window.node(label: String): SemanticsConfiguration? {
        fun find(node: SemanticsNode): SemanticsConfiguration? {
            val config = node.config
            if (config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return config
            return node.children.firstNotNullOfOrNull(::find)
        }
        val root = (decorView as ViewGroup).descendants.filterIsInstance<RootForTest>().first()
        return find(root.semanticsOwner.rootSemanticsNode)
    }

    private fun Window.click(label: String) {
        check(node(label)?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true) { label }
        settle()
    }

    @Test fun narrowProfileAllowsChangingTheYearByArrowAndByDateList() {
        val dates = listOf(ProgressInterval(1735678800, 1767214800), ProgressInterval(1767214800, 1798750800))
        withLayout({
            val period = rememberProfilePeriod(initialPeriod = "year")
            val range = dates.firstOrNull { it.start == period.start } ?: dates.last()
            val first = range == dates.first()
            val ms = if (first) 33500 else 32000
            val run = ProgressRun("1", range.start, lapTime(ms), if (first) "Older" else "Recent")
            val chart = Progress(range.start, range.end, dates.first().start.takeUnless { first },
                dates.last().start.takeIf { first }, 1, 1, ms, ms, null, 0, 0,
                listOf(TrendPoint(run, ms)), dates, listOf(0))
            ProgressCard(ProfileProgress(period, "year", chart, listOf(run), true, false, false))
        }) { activity, window ->
            check(window.node("Recent") != null)
            window.click(activity.getString(R.string.previous_period))
            check(window.node("Older") != null && window.node("Recent") == null)
            window.click("2025")
            checkNotNull(ShadowDialog.getLatestDialog()?.window).click("2026")
            check(window.node("Recent") != null && window.node("Older") == null)
        }
    }
}
