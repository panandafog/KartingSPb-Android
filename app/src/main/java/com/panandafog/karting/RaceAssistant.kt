package com.panandafog.karting

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow

/** Only a confirmed personal race can enter the background. The service never scans clubs. */
internal object RaceAssistant {
    private lateinit var app: Application
    lateinit var speech: RaceSpeech
        private set
    var options by mutableStateOf(RadioOptions())
        private set
    var active by mutableStateOf<RaceRun?>(null)
        private set
    var backgroundFailed by mutableStateOf(false)
        private set
    private var stopped by mutableStateOf<DisplayTarget?>(null)
    private val voicePolicy = RaceVoicePolicy()
    private var visible = false
    private var sequence = 0L

    fun init(context: Application) {
        if (::app.isInitialized) return
        app = context
        options = RadioOptions.read(app)
        speech = RaceSpeech(app)
    }

    fun configure(value: RadioOptions) {
        val old = options
        options = value
        value.save(app)
        active?.syncVoice(settingsChanged = true)
        if (!value.background) active?.stopBackground()
        if (value.background && !old.background) backgroundFailed = false
    }

    fun visibility(shown: Boolean) {
        visible = shown
        active?.updatePower()
        if (!shown && active?.inBackgroundService != true) {
            active?.end()
            speech.close()
        }
        if (shown) backgroundFailed = false
    }

    fun check(monitor: RaceMonitor, books: Map<Club, PilotBook>, primo: PrimoPilot?,
              boards: (Club) -> Flow<Board> = LiveHub::boards) {
        if (!visible) return
        val now = System.currentTimeMillis()
        val running = active
        if (running != null) {
            val club = running.tracker.target.club
            val valid = if (club == Club.PRIMO) primo === running.owner else {
                val book = books.getValue(club)
                book.identified && book.radioScope === running.owner && (book.signedIn || book.myArchiveId == running.selection)
            }
            if (!valid) {
                running.end()
                return
            }
            if (options.background && !backgroundFailed && !running.inBackgroundService &&
                RaceService.canNotify(app)) running.startBackground()
            return
        }
        // Keep manual controls available for a confirmed race even with both automatic options off.
        for ((club, feed) in monitor.feeds) {
            val board = feed.board ?: continue
            if (!board.trackable(now)) continue
            val row = feed.participant(now) ?: continue
            if (isStopped(club, board)) continue
            if (club == Club.PRIMO) {
                if (primo == null || feed.mine?.primoOwner !== primo) continue
                start(DisplayTarget(club, board, row, primo), primo, null, boards(club))
            } else {
                val book = books.getValue(club)
                if (!book.identified) continue
                start(DisplayTarget(club, board, row), book.radioScope, book.myArchiveId, boards(club))
            }
            return
        }
    }

    internal fun start(target: DisplayTarget, owner: Any, selection: Long?, boards: Flow<Board>) {
        if (!visible || active != null || !target.initial.trackable(System.currentTimeMillis())) return
        val run = RaceRun(++sequence, target, owner, selection)
        active = run
        if (options.background && !backgroundFailed && RaceService.canNotify(app)) run.startBackground()
        run.listen(boards)
    }

    fun isStopped(club: Club, board: Board?) = stopped?.club == club && board != null && stopped?.resolve(board) != null

    fun resume() { stopped = null }

    fun stopForHeat() {
        stopped = active?.tracker?.target
        active?.end()
    }

    class RaceRun(val id: Long, target: DisplayTarget, val owner: Any, val selection: Long?) {
        val tracker = RaceTracker(target)
        val club = target.club
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var radio = LapRadio(club)
        private var requested = false
        private var service by mutableStateOf<RaceService?>(null)
        val inBackgroundService get() = requested || service != null
        val backgroundActive get() = service != null && !finishing
        var lost by mutableStateOf(false)
            private set
        var finishing by mutableStateOf(false)
            private set
        private var voiceMode by mutableStateOf(VoiceMode.OFF)
        val voiceActive get() = voiceMode != VoiceMode.OFF && !finishing

        private var pending: Job? = null

        fun toggleVoice() {
            if (active !== this || finishing) return
            if (voiceActive) {
                voicePolicy.stop(tracker.target)
                setVoice(VoiceMode.OFF)
            } else if (!lost && tracker.board.trackable(System.currentTimeMillis())) {
                voicePolicy.resume(club)
                setVoice(VoiceMode.MANUAL)
            }
        }

        fun syncVoice(settingsChanged: Boolean = false) {
            if (finishing) return
            val next = voicePolicy.mode(voiceMode, options, club, tracker.board,
                System.currentTimeMillis(), speech::headphonesConnected)
            if (next != voiceMode && (!lost || next == VoiceMode.OFF)) setVoice(next)
            else if (voiceActive && settingsChanged) speech.prepare(options.requiresHeadphones, options.speech)
        }

        private fun setVoice(mode: VoiceMode) {
            voiceMode = mode
            if (voiceActive) speech.prepare(options.requiresHeadphones, options.speech) else speech.close()
            resetVoice()
        }

        private fun resetVoice() {
            pending?.cancel()
            radio = LapRadio(club)
            if (voiceActive && !lost) radio.step(tracker.board, tracker.driver, options)
        }

        private fun announce() {
            val row = tracker.driver
            val cue = radio.step(tracker.board, row, options) ?: return
            speech.speak(cue.message(app, row, options))
        }

        private fun updateVoice(previous: LiveRow) {
            if (voiceMode == VoiceMode.OFF) return
            if (club != Club.PRIMO || finishing) {
                pending?.cancel()
                announce()
            } else if (tracker.driver.laps != previous.laps || tracker.driver.passing != previous.passing) {
                // Apex can send the crossing, time and position in separate frames.
                pending?.cancel()
                pending = scope.launch {
                    delay(350)
                    announce()
                }
            }
        }

        fun updatePower() { service?.keepAwake(!visible && !finishing) }

        fun startBackground() {
            if (finishing || !visible) return
            requested = true
            try {
                app.startForegroundService(Intent(app, RaceService::class.java).putExtra(RaceService.RUN, id))
            } catch (_: RuntimeException) {
                failed()
            }
        }

        fun attach(host: RaceService): Boolean {
            if (!requested || active !== this) return false
            requested = false
            service = host
            return true
        }

        fun detached(host: RaceService) {
            if (service !== host) return
            service = null
            failed()
        }

        fun failed() {
            requested = false
            backgroundFailed = true
            if (!visible) end()
        }

        fun stopBackground() {
            if (!inBackgroundService) return
            requested = false
            service = null
            app.stopService(Intent(app, RaceService::class.java))
        }

        fun listen(boards: Flow<Board>) {
            syncVoice()
            scope.launch {
                boards.collect { board ->
                    if (finishing) return@collect
                    val previous = tracker.driver
                    when (tracker.update(board, System.currentTimeMillis())) {
                        RaceUpdate.END -> end()
                        RaceUpdate.LOST -> signalLost()
                        RaceUpdate.CURRENT, RaceUpdate.FINISH -> {
                            val recovered = lost
                            lost = false
                            finishing = board.state == BoxPhase.FINISHED
                            if (finishing) updatePower()
                            if (recovered) resetVoice() else updateVoice(previous)
                            service?.refresh(this@RaceRun)
                            if (finishing) {
                                delay(15_000)
                                end()
                            }
                        }
                    }
                }
            }
            scope.launch {
                val started = SystemClock.elapsedRealtime()
                while (isActive && !finishing) {
                    delay(1000)
                    if (finishing) break
                    val now = System.currentTimeMillis()
                    val age = now - tracker.board.received
                    if (SystemClock.elapsedRealtime() - started > 7_200_000) {
                        stopForHeat()
                    } else if (age > 120_000 || age < -2000) {
                        end()
                    } else if (!tracker.board.fresh(now)) {
                        if (!lost) LiveHub.retry(club)
                        signalLost()
                    } else if (!lost) {
                        if (!voiceActive) syncVoice() else speech.refresh()
                    }
                }
            }
        }

        private fun signalLost() {
            if (lost) return
            lost = true
            speech.stop()
            resetVoice()
            service?.refresh(this)
        }

        fun end() {
            if (active !== this) return
            active = null
            scope.cancel()
            speech.close()
            stopBackground()
        }
    }
}

@Composable
internal fun ObserveRace(monitor: RaceMonitor, books: Map<Club, PilotBook>, primo: PrimoAccount) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentMonitor by rememberUpdatedState(monitor)
    val currentBooks by rememberUpdatedState(books)
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            RaceAssistant.visibility(true)
            try {
                while (isActive) {
                    RaceAssistant.check(currentMonitor, currentBooks, primo.pilot)
                    delay(750)
                }
            } finally { RaceAssistant.visibility(false) }
        }
    }
}
