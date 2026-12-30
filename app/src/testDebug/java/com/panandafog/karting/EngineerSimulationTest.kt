package com.panandafog.karting

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.model.FrameworkMethod
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.internal.bytecode.InstrumentationConfiguration
import org.robolectric.shadows.ShadowPowerManager

// JNI can be loaded once per JVM. Share the real host bridge across Robolectric SDKs.
class EngineerRunner(test: Class<*>) : RobolectricTestRunner(test) {
    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method))
            .doNotAcquireClass(NativeArchive::class.java).build()
}

@RunWith(EngineerRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class EngineerSimulationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val main = shadowOf(Looper.getMainLooper())
    private val journal = EngineerJournal(app)

    private fun session(block: () -> Unit) {
        RaceAssistant.init(app)
        RaceAssistant.visibility(true)
        RaceAssistant.configure(RadioOptions(headphones = true, automaticStart = true, background = true))
        EngineerLog.sink = journal
        try {
            block()
        } finally {
            RaceAssistant.active?.end()
            RaceAssistant.visibility(false)
            EngineerLog.sink = null
        }
    }

    @Test fun waitingAndRacingEachContinuePastTwoHoursAndReleasePowerOnStop() = session {
        val service = Robolectric.buildService(RaceService::class.java).create()
        try {
            val club = Club.PREMIUM
            val frames = MutableStateFlow(Board("Waiting", emptyList(), null, phase = BoxPhase.WAITING))
            check(RaceAssistant.waitForRace(club, RaceAssistant.Simulation("Test"), null, frames) { feed, updates ->
                updates.collect { frame ->
                    feed.mine = frame?.rows?.singleOrNull()?.let { DisplayTarget(club, frame, it) }
                }
            })
            val run = checkNotNull(RaceAssistant.active)
            service.get().onStartCommand(Intent(app, RaceService::class.java).putExtra(RaceService.RUN, run.id), 0, 1)
            RaceAssistant.visibility(false)
            val lock = checkNotNull(ShadowPowerManager.getLatestWakeLock())
            repeat(122) {
                frames.value = frames.value.copy(received = System.currentTimeMillis())
                main.idleFor(1, TimeUnit.MINUTES)
                check(RaceAssistant.active === run && run.waiting && lock.isHeld)
            }
            repeat(245) { lap ->
                val driver = LiveRow("driver", "Test", "17", 1, lap, 30_000, 30_000)
                frames.value = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "7")
                main.idleFor(30, TimeUnit.SECONDS)
                check(RaceAssistant.active === run && !run.waiting && run.tracker.driver.laps == lap && lock.isHeld)
            }
            RaceAssistant.stopForHeat()
            check(!lock.isHeld && RaceAssistant.active == null)
        } finally { service.destroy() }
    }

    @Test fun delayedTestSurvivesBackgroundWaitAndReleasesServiceAtFinish() = session {
        val service = Robolectric.buildService(RaceService::class.java).create()
        try {
            check(startEngineerTest(Club.DRIVE, EngineerTestRace("Practice", 60_000)))
            val run = checkNotNull(RaceAssistant.active)
            check(run.waiting && run.voiceActive && run.simulation != null)
            check(RaceNotifications.snapshot(app, run).title.contains("Practice"))
            service.get().onStartCommand(Intent(app, RaceService::class.java).putExtra(RaceService.RUN, run.id), 0, 1)
            RaceAssistant.visibility(false)
            val lock = checkNotNull(ShadowPowerManager.getLatestWakeLock())
            check(lock.isHeld && run.backgroundActive)
            main.idleFor(59, TimeUnit.SECONDS)
            check(run.waiting)
            main.idleFor(2, TimeUnit.SECONDS)
            check(!run.waiting && run.tracker.driver.laps == 0 && run.voiceActive)
            main.idleFor(29, TimeUnit.SECONDS)
            check(run.tracker.driver.laps == 1 && run.tracker.driver.last == 29_000)
            check(RaceAssistant.speech.status == R.string.radio_headset && !RaceAssistant.speech.busy)
            main.idleFor(691, TimeUnit.SECONDS)
            check(run.finishing && run.tracker.driver.laps == 24)
            check(RaceAssistant.active == null && !lock.isHeld && !run.inBackgroundService)
            check(!RaceAssistant.isStopped(Club.DRIVE, run.tracker.board))
            check(app.getSystemService(NotificationManager::class.java).activeNotifications.none { it.id == 5002 })
            val log = journal.report()
            check("Wait matched" in log && "Service running" in log && "Finish lap=24" in log)
            check(log.lineSequence().count { "Crossing lap=" in it } == 23)
            check("test-driver" !in log && "Practice" !in log)
        } finally { service.destroy() }
    }

    @Test fun immediatePracticeCannotReplaceAnActiveDriverOrChangeTheirStopMarker() = session {
        val club = Club.PREMIUM
        val row = LiveRow("pilot", "Driver", "31")
        val race = Board("Heat", listOf(row), null, phase = BoxPhase.RUNNING, raceID = "7")
        RaceAssistant.start(DisplayTarget(club, race, row), Any(), null, MutableStateFlow(race))
        val real = checkNotNull(RaceAssistant.active)
        check(!startEngineerTest(club, EngineerTestRace("Test")))
        check(RaceAssistant.active === real)
        RaceAssistant.stopForHeat()
        check(RaceAssistant.isStopped(club, race))
        check(startEngineerTest(club, EngineerTestRace("Test")))
        val test = checkNotNull(RaceAssistant.active)
        check(!test.waiting && test.voiceActive)
        RaceAssistant.stopForHeat()
        main.idleFor(31, TimeUnit.SECONDS)
        check(RaceAssistant.active == null && test.tracker.driver.laps == 0)
        check(RaceAssistant.isStopped(club, race))
        RaceAssistant.configure(RadioOptions(voiceEnabled = false))
        check(!startEngineerTest(club, EngineerTestRace("Test")))
    }

    @Test fun journalBoundariesPersistenceAndClear() {
        journal.event("oldest")
        repeat(EngineerJournal.CAPACITY) { journal.event("sample $it") }
        val restored = EngineerJournal(app)
        check(restored.events.value.size == EngineerJournal.CAPACITY && "oldest" !in restored.report())
        restored.clear()
        restored.packet(12345, BoxPhase.RUNNING, 2, false)
        repeat(40) { restored.packet(12345, BoxPhase.RUNNING, 2, false) }
        restored.tick()
        main.idleFor(11, TimeUnit.SECONDS)
        restored.tick()
        restored.packet(12346, null, 0, true)
        val report = EngineerJournal(app).report()
        check(report.lineSequence().count { "rows=2" in it } == 1 && "Monitor gap=" in report)
        check("1970-01-01T00:00:12.345Z" in report && "disconnected" in report)
        restored.clear()
        check(EngineerJournal(app).events.value.isEmpty() && "packet: none" in restored.report())
    }
}
