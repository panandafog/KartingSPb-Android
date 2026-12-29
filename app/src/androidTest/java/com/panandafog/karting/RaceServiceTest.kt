package com.panandafog.karting

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RaceServiceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val manager = app.getSystemService(NotificationManager::class.java)

    private fun notification(): Bundle? = manager.activeNotifications.firstOrNull {
        it.notification.channelId == "personal-race"
    }?.notification?.extras

    private suspend fun awaitState(condition: () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(100)
    }

    @Test fun manualSelectionIsIndependentOfPersonalRaceDetection() = runBlocking {
        assumeTrue(RadioOptions.read(app).voiceEnabled)
        val driver = LiveRow("12", "A", "3", 1, 2, 33000, 33025)
        val board = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "manual")
        val boards = MutableStateFlow(board)
        val target = DisplayTarget(Club.PREMIUM, board, driver)
        withContext(Dispatchers.Main) {
            RaceAssistant.init(app)
            RaceAssistant.visibility(true)
            try {
                val monitor = RaceMonitor()
                check(RaceAssistant.startVoice(target, board) { boards })
                val run = checkNotNull(RaceAssistant.active)
                check(run.selected && run.voiceActive)
                RaceAssistant.check(monitor, emptyMap(), null)
                check(RaceAssistant.active === run && monitor.feeds.values.all { it.mine == null })
                check(!RaceAssistant.startVoice(target, board) { boards })
                run.stopVoice()
                check(RaceAssistant.active == null)
                check(RaceAssistant.startVoice(target, board) { boards })
                boards.value = board.copy(raceID = "next")
                awaitState { RaceAssistant.active == null }
                check(!RaceAssistant.startVoice(target, boards.value) { boards })
            } finally {
                RaceAssistant.active?.end()
                RaceAssistant.visibility(false)
            }
        }
    }

    @Test fun immediateStopDoesNotLeaveAnUnfulfilledServiceStart() = runBlocking {
        assumeTrue(RaceService.canNotify(app) && RadioOptions.read(app).background)
        withContext(Dispatchers.Main) {
            RaceAssistant.init(app)
            RaceAssistant.visibility(true)
            try {
                repeat(5) {
                    val driver = LiveRow("12", "A", "3")
                    val board = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "fast-$it")
                    RaceAssistant.start(DisplayTarget(Club.PREMIUM, board, driver), Any(), null, MutableStateFlow(board))
                    RaceAssistant.stopForHeat()
                }
                delay(6000)
                check(RaceAssistant.active == null && notification() == null)
            } finally {
                RaceAssistant.active?.end()
                RaceAssistant.visibility(false)
            }
        }
    }

    @Test fun waitingContinuesInTheSameServiceUntilTheConfirmedRaceEnds() = runBlocking {
        assumeTrue(RaceService.canNotify(app))
        val options = RadioOptions.read(app)
        assumeTrue(options.background && options.voiceEnabled)
        val other = LiveRow("12", "A", "3")
        val mine = LiveRow("13", "B", "7")
        val initial = Board("Heat", listOf(other), null, phase = BoxPhase.RUNNING, raceID = "other")
        val boards = MutableStateFlow(initial)
        withContext(Dispatchers.Main) {
            RaceAssistant.init(app)
            RaceAssistant.visibility(true)
            try {
                check(RaceAssistant.waitForRace(Club.PREMIUM, Any(), null, boards) { feed, updates ->
                    updates.collect { board ->
                        feed.mine = board?.rows?.singleOrNull { it.id == mine.id }?.let {
                            DisplayTarget(Club.PREMIUM, board, it)
                        }
                    }
                })
                val run = checkNotNull(RaceAssistant.active)
                awaitState { notification()?.getCharSequence(Notification.EXTRA_TEXT) == app.getString(R.string.radio_waiting) }
                RaceAssistant.visibility(false)
                delay(500)
                check(run.waiting && run.backgroundActive)
                boards.value = initial.copy(raceID = "mine", rows = listOf(other, mine))
                awaitState { !run.waiting }
                check(run === RaceAssistant.active && run.voiceActive && run.backgroundActive && run.tracker.driver == mine)
                boards.value = boards.value.copy(rows = emptyList())
                awaitState { run.lost }
                boards.value = boards.value.copy(rows = listOf(mine), state = BoxPhase.FINISHED)
                awaitState { run.finishing && !run.lost }
                RaceAssistant.stopForHeat()
                awaitState { notification() == null && RaceAssistant.active == null }
            } finally {
                RaceAssistant.active?.end()
                RaceAssistant.visibility(false)
            }
        }
    }

    @Test fun followsOnlyTheCurrentHeatAfterLeavingTheApp() = runBlocking {
        assumeTrue(RaceService.canNotify(app))
        val options = RadioOptions.read(app)
        assumeTrue(options.background)
        val driver = LiveRow("12", "A", "3", 1, 2, 33000, 33025)
        val initial = Board("Heat", listOf(driver), null, phase = BoxPhase.RUNNING, raceID = "7")
        val boards = MutableStateFlow(initial)
        withContext(Dispatchers.Main) {
            RaceAssistant.init(app)
            RaceAssistant.visibility(true)
            try {
                RaceAssistant.start(DisplayTarget(Club.PREMIUM, initial, driver), Any(), null, boards)
                awaitState { notification() != null }
                RaceAssistant.visibility(false)
                boards.value = initial.copy(rows = listOf(driver.copy(laps = 3, last = 32123, best = 32123)))
                awaitState { notification()?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.contains("32.123") == true }
                boards.value = initial.copy(raceID = "8")
                awaitState { RaceAssistant.active == null && notification() == null }
            } finally {
                RaceAssistant.active?.end()
                RaceAssistant.visibility(false)
            }
        }
    }

    @Test fun primoDetectionToBackgroundNotification() = runBlocking {
        assumeTrue(RaceService.canNotify(app))
        val options = RadioOptions.read(app)
        assumeTrue(options.background)
        val pilot = PrimoPilot("87901", "Blue")
        val row = LiveRow("r12", "Blue", "7", 2, 4)
        val initial = Board("Heat", listOf(row), null, raceID = "alpha", state = BoxPhase.RUNNING)
        val boards = MutableStateFlow(initial)
        withContext(Dispatchers.Main) {
            RaceAssistant.init(app)
            RaceAssistant.visibility(true)
            val monitor = RaceMonitor()
            val feed = monitor.feeds.getValue(Club.PRIMO)
            feed.board = initial
            val lookup = CompletableDeferred<String>()
            var queries = 0
            val detector = launch {
                detectPrimo(feed, pilot) { target ->
                    queries++
                    target.lookupMember { lookup.await() }
                }
            }
            try {
                awaitState { queries == 1 }
                check(feed.mine == null)
                feed.board = initial.copy(rows = listOf(row.copy(position = 1)))
                Snapshot.sendApplyNotifications()
                lookup.complete("D12.INF#<info id='r12' center='51' member='87901'/>")
                awaitState { feed.offersBanner(System.currentTimeMillis()) }
                check(feed.mine?.driver?.position == 1)
                check(queries == 1)
                RaceAssistant.check(monitor, emptyMap(), PrimoPilot("87901", "Blue")) { boards }
                check(RaceAssistant.active == null)
                RaceAssistant.check(monitor, emptyMap(), pilot) { boards }
                awaitState {
                    val notice = notification()
                    notice?.getCharSequence(Notification.EXTRA_TITLE)?.contains(row.name) == true &&
                        notice.getCharSequence(Notification.EXTRA_SUB_TEXT) == app.getString(R.string.primo)
                }
                val running = checkNotNull(RaceAssistant.active)
                val updated = RaceMonitor(monitor.feeds + (Club.PREMIUM to ClubFeed()))
                RaceAssistant.check(updated, emptyMap(), pilot) { boards }
                check(RaceAssistant.active === running)
                RaceAssistant.visibility(false)
                detector.cancelAndJoin()
                check(feed.mine == null)
                boards.value = initial.copy(rows = listOf(row.copy(laps = 5, last = 28302, best = 28302)))
                awaitState { notification()?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.contains("28.302") == true }
                boards.value = initial.copy(raceID = "beta")
                awaitState { RaceAssistant.active == null && notification() == null }
            } finally {
                detector.cancelAndJoin()
                RaceAssistant.active?.end()
                RaceAssistant.visibility(false)
            }
        }
    }

    @Test fun synthesizeSampleWithoutPlayback() = runBlocking {
        val output = File.createTempFile("tts-check", ".wav", app.cacheDir)
        val ready = CompletableDeferred<Int>()
        val done = CompletableDeferred<Boolean>()
        val engine = TextToSpeech(app) { ready.complete(it) }
        try {
            check(withTimeout(10_000) { ready.await() } == TextToSpeech.SUCCESS)
            check(engine.setLanguage(app.resources.configuration.locales[0]) >= 0)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) { done.complete(true) }
                @Deprecated("Android TTS callback")
                override fun onError(id: String) { done.complete(false) }
            })
            val row = LiveRow("12", position = 2, last = 32040)
            val text = RadioCue(false, false, 32200, null).message(app, row, RadioOptions())
            check(engine.synthesizeToFile(text, Bundle(), output, "sample") == TextToSpeech.SUCCESS)
            check(withTimeout(15_000) { done.await() } && output.length() > 44)
        } finally {
            engine.shutdown()
            output.delete()
        }
    }

    @Test fun checkSystemVoiceWithoutPlayback() = runBlocking {
        withContext(Dispatchers.Main) {
            val speech = RaceSpeech(app)
            val sample = RaceSpeech(app)
            try {
                speech.prepare(true)
                sample.prepareSample(VoiceOptions())
                awaitState { sample.status != R.string.radio_starting }
                check(sample.status == R.string.radio_ready) { app.getString(sample.status) }
                awaitState { speech.status != R.string.radio_starting }
                val expected = if (speech.headphonesConnected()) R.string.radio_ready else R.string.radio_headset
                check(speech.status == expected) { app.getString(speech.status) }
            } finally {
                sample.close()
                speech.close()
            }
        }
    }
}
