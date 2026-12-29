package com.panandafog.karting

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class RaceNotificationsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val now = System.currentTimeMillis() / 1000 * 1000
    private val driver = LiveRow("12", "Pilot A", "7", 2, 4, 32123, 33456,
        lapStart = now - 16_000, duration = 32_000)
    private val initial = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "7", received = now)
    private val target = DisplayTarget(Club.PREMIUM, initial, driver)

    @Test fun followsTheSelectedPilotAndAdvancesBetweenPackets() {
        val run = RaceAssistant.RaceRun(1, target.club, target, Any(), null)
        val first = RaceNotifications.snapshot(app, run, now)
        val notice = first.ongoing(app, run.id)
        check(notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains(driver.name))
        check(notice.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString() == app.getString(target.club.title))
        check(notice.extras.getInt(Notification.EXTRA_PROGRESS_MAX) == 100)
        check(notice.extras.getInt(Notification.EXTRA_PROGRESS) == 50)
        check(notice.actions.size == 1 && notice.flags and Notification.FLAG_ONGOING_EVENT != 0)
        check(RaceNotifications.snapshot(app, run, now + 250) == first)
        check(RaceNotifications.snapshot(app, run, now + 8_000).progress == 75)
        check(RaceNotifications.snapshot(app, run, now + 20_000).progress == 100)
        check(RaceNotifications.snapshot(app, run, now + 91_000).progress == null)
        val next = driver.copy(laps = 5, lapStart = now)
        check(run.tracker.update(initial.copy(rows = listOf(next)), now) == RaceUpdate.CURRENT)
        check(RaceNotifications.snapshot(app, run, now).progress == 0)
    }

    @Test fun noProgressWhileWaitingPausedOrWithoutTiming() {
        val waiting = RaceAssistant.RaceRun(2, target.club, null, Any(), null)
        val pending = RaceNotifications.snapshot(app, waiting, now)
        check(pending.text == app.getString(R.string.radio_waiting) && pending.progress == null)
        val run = RaceAssistant.RaceRun(3, target.club, target, Any(), null)
        run.tracker.update(initial.copy(state = BoxPhase.PAUSED), now)
        check(RaceNotifications.snapshot(app, run, now).progress == null)
        run.tracker.update(initial.copy(rows = listOf(driver.copy(duration = null))), now)
        check(RaceNotifications.snapshot(app, run, now).progress == null)
    }

    @Test fun partialFinishKeepsOnlyTimesConfirmedForThatLap() {
        fun result(row: LiveRow): RaceNotice {
            val run = RaceAssistant.RaceRun(4, target.club, target, Any(), null)
            val finish = initial.copy(state = BoxPhase.FINISHED, rows = listOf(row))
            check(run.tracker.update(finish, now) == RaceUpdate.FINISH)
            return RaceNotifications.snapshot(app, run, now).also { check(it.progress == null) }
        }
        val partial = driver.copy(last = null, best = null)
        val same = result(partial).text
        check("32.123" in same && "33.456" in same)
        val changed = result(partial.copy(laps = 5)).text
        check("33.456" !in changed && "32.123" !in changed)
        check("33.456" !in result(driver.copy(laps = 5)).text)
        val unknown = result(partial.copy(laps = 0, hasLapCount = false)).text
        check("33.456" !in unknown && "32.123" !in unknown)
        val corrected = result(driver.copy(last = 31234, best = 31234)).text
        check("31.234" in corrected && "32.123" !in corrected && "33.456" !in corrected)
    }

    @Test fun backgroundFinishReleasesCpuBeforeServiceDestruction() {
        RaceAssistant.init(app)
        RaceAssistant.visibility(true)
        RaceAssistant.configure(RadioOptions(voiceEnabled = false, background = true))
        val feed = MutableStateFlow(initial)
        val service = Robolectric.buildService(RaceService::class.java).create()
        try {
            RaceAssistant.start(target, Any(), null, feed)
            val run = checkNotNull(RaceAssistant.active)
            RaceAssistant.visibility(false)
            service.get().onStartCommand(Intent(app, RaceService::class.java).putExtra(RaceService.RUN, run.id), 0, 1)
            val lock = checkNotNull(ShadowPowerManager.getLatestWakeLock())
            check(lock.isHeld)
            feed.value = initial.copy(state = BoxPhase.FINISHED)
            shadowOf(Looper.getMainLooper()).idle()
            check(run.finishing && RaceAssistant.active == null && !lock.isHeld)
            check(manager.activeNotifications.any { it.notification.timeoutAfter == 300_000L })
        } finally {
            RaceAssistant.stopForHeat()
            RaceAssistant.visibility(false)
            service.destroy()
        }
    }

    @Test fun onlyConfirmedFinishLeavesOneTimedResultAndNoRunningAssistant() {
        RaceAssistant.init(app)
        RaceAssistant.visibility(true)
        RaceAssistant.configure(RadioOptions(voiceEnabled = false, background = true))
        val feed = MutableStateFlow(initial)
        val finish = initial.copy(state = BoxPhase.FINISHED)
        val main = shadowOf(Looper.getMainLooper())
        try {
            RaceAssistant.start(target, Any(), null, feed)
            val run = checkNotNull(RaceAssistant.active)
            check(run.inBackgroundService)
            feed.value = finish
            main.idle()
            check(run.finishing && !run.inBackgroundService && RaceAssistant.active == null)
            check(RaceAssistant.isStopped(target.club, initial))
            feed.value = finish.copy(received = now + 1_000)
            main.idle()
            val result = manager.activeNotifications.single().notification
            check(result.timeoutAfter == 300_000L)
            check(result.actions.isNullOrEmpty() && result.flags and Notification.FLAG_ONGOING_EVENT == 0)
            check(result.flags and Notification.FLAG_AUTO_CANCEL != 0)
            check(result.extras.getInt(Notification.EXTRA_PROGRESS_MAX) == 0)
            check(result.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("32.123"))
            check(result.extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains(driver.name))

            val next = initial.copy(raceID = "8")
            feed.value = next
            RaceAssistant.start(target.copy(initial = next), Any(), null, feed)
            check(manager.activeNotifications.isEmpty())
            feed.value = initial.copy(raceID = "9")
            main.idle()
            check(RaceAssistant.active == null && manager.activeNotifications.isEmpty())

            feed.value = initial
            RaceAssistant.start(target, Any(), null, feed)
            shadowOf(manager).setNotificationsEnabled(false)
            feed.value = finish
            main.idle()
            check(RaceAssistant.active == null && manager.activeNotifications.isEmpty())
        } finally {
            shadowOf(manager).setNotificationsEnabled(true)
            RaceAssistant.stopForHeat()
            RaceAssistant.visibility(false)
        }
    }
}
