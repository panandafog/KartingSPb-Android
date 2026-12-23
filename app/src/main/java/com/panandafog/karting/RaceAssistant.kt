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
        if (!value.enabled) speech.close()
        else if (active != null) speech.prepare(value.headphones)
        if (value.enabled != old.enabled) active?.resetVoice()
        if (!value.background) active?.stopBackground()
        if (!value.background && !value.enabled) active?.end()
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

    fun check(monitor: RaceMonitor, books: Map<Club, PilotBook>) {
        if (!visible) return
        val now = System.currentTimeMillis()
        val running = active
        if (running != null) {
            val club = running.tracker.target.club
            val book = books.getValue(club)
            if (!book.identified || book.radioScope !== running.owner || (!book.signedIn && book.myArchiveId != running.selection)) {
                running.end()
                return
            }
            if (options.background && !backgroundFailed && !running.inBackgroundService &&
                RaceService.canNotify(app)) running.startBackground()
            return
        }
        if (!options.enabled && !options.background) return
        for ((club, feed) in monitor.feeds) {
            val board = feed.board ?: continue
            if (!board.trackable(now)) continue
            val row = feed.participant(now) ?: continue
            if (isStopped(club, board)) continue
            val book = books.getValue(club)
            if (!book.identified) continue
            start(DisplayTarget(club, board, row), book.radioScope, book.myArchiveId, LiveHub.boards(club))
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
        private var service: RaceService? = null
        val inBackgroundService get() = requested || service != null
        var lost by mutableStateOf(false)
            private set
        private var finishing = false

        fun resetVoice() { radio = LapRadio(club) }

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
            if (options.enabled) speech.prepare(options.headphones)
            radio.step(tracker.board, tracker.driver, options)
            scope.launch {
                boards.collect { board ->
                    if (finishing) return@collect
                    when (tracker.update(board, System.currentTimeMillis())) {
                        RaceUpdate.END -> end()
                        RaceUpdate.LOST -> signalLost()
                        RaceUpdate.CURRENT, RaceUpdate.FINISH -> {
                            lost = false
                            finishing = board.state == BoxPhase.FINISHED
                            if (finishing) updatePower()
                            val row = tracker.driver
                            val cue = radio.step(board, row, options)
                            if (cue != null) speech.speak(cue.message(app, row, options))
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
internal fun ObserveRace(monitor: RaceMonitor, books: Map<Club, PilotBook>) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, monitor) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            RaceAssistant.visibility(true)
            try {
                while (isActive) {
                    RaceAssistant.check(monitor, books)
                    delay(750)
                }
            } finally { RaceAssistant.visibility(false) }
        }
    }
}
