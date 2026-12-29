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
import kotlinx.coroutines.flow.MutableStateFlow

/** One service owns both the optional wait in Live and the resulting race. */
internal object RaceAssistant {
    private object SelectedDriver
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
        if (!value.voiceEnabled) active?.takeIf { it.selected || it.waiting }?.end()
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
            val club = running.club
            val valid = if (running.selected) true else if (club == Club.PRIMO) primo === running.owner else {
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
        launchRun(target, owner, selection, boards)
    }

    fun isStopped(club: Club, board: Board?) = stopped?.club == club && board != null && stopped?.resolve(board) != null

    fun startVoice(target: DisplayTarget, latest: Board?, boards: (Club) -> Flow<Board> = LiveHub::boards): Boolean {
        if (!visible || !options.voiceEnabled || active?.voiceActive == true) return false
        val fresh = target.refreshed(latest, System.currentTimeMillis(), voice = true) ?: return false
        val running = active
        if (running != null && !running.finishing && running.club == fresh.club &&
            running.tracker.target.refreshed(fresh.initial, System.currentTimeMillis(), voice = true)?.driver == fresh.driver) {
            running.startManualVoice()
            return running.voiceActive
        }
        running?.end()
        if (stopped?.club == fresh.club) stopped = null
        // This selection is scoped to the heat. It never sets feed.mine or changes a pilot profile.
        return launchRun(fresh, SelectedDriver, null, boards(fresh.club)).voiceActive
    }

    private fun launchRun(target: DisplayTarget, owner: Any, selection: Long?, boards: Flow<Board>): RaceRun {
        val run = RaceRun(++sequence, target.club, target, owner, selection)
        active = run
        if (options.background && !backgroundFailed && RaceService.canNotify(app)) run.startBackground()
        if (run.selected) run.startManualVoice()
        run.listen(boards)
        return run
    }

    fun waitForMe(book: PilotBook, primo: PrimoPilot?): Boolean {
        val club = book.club
        if (club == Club.PRIMO) {
            if (primo == null) return false
            return waitForRace(club, primo, null, LiveHub.boards(club)) { feed, updates ->
                detectPrimo(feed, primo, updates)
            }
        }
        if (!book.identified) return false
        val revision = book.account.sessionScope(club)
        val selection = book.myArchiveId
        return waitForRace(club, book.radioScope, selection, LiveHub.boards(club), {
            book.account.sessionScope(club) === revision && (book.signedIn || book.myArchiveId == selection)
        }) { feed, _ -> detect(feed, book, book.account, waiting = true) }
    }

    fun waitForNextDriver(club: Club, current: Board?): Boolean {
        if (!BuildConfig.DEBUG) return false
        return waitForRace(club, SelectedDriver, null, LiveHub.boards(club)) { feed, updates ->
            updates.collect { board ->
                feed.mine = board?.takeIf { it.isNextHeat(current, System.currentTimeMillis()) }
                    ?.let { next -> next.rows.randomOrNull()?.let { DisplayTarget(club, next, it) } }
            }
        }
    }

    internal fun waitForRace(club: Club, owner: Any, selection: Long?, boards: Flow<Board>,
                            valid: () -> Boolean = { true },
                            detector: suspend (ClubFeed, Flow<Board?>) -> Unit): Boolean {
        if (!visible || !options.voiceEnabled || active?.voiceActive == true) return false
        active?.end()
        val run = RaceRun(++sequence, club, null, owner, selection)
        active = run
        if (options.background && !backgroundFailed && RaceService.canNotify(app)) run.startBackground()
        run.awaitDriver(boards, valid, detector)
        return true
    }

    fun stopForHeat() {
        active?.takeUnless { it.waiting }?.let { stopped = it.tracker.target }
        active?.end()
    }

    class RaceRun(val id: Long, val club: Club, target: DisplayTarget?, val owner: Any, val selection: Long?) {
        val selected = owner === SelectedDriver
        private var race by mutableStateOf(target?.let(::RaceTracker))
        val waiting get() = race == null
        val tracker get() = checkNotNull(race)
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
        private var baseline: LiveRow? = null

        private var greeting: Int? = null

        private fun greet() {
            val phrase = greeting ?: return
            if (options.requiresHeadphones && !speech.headphonesConnected()) return
            greeting = null
            speech.speak(options.speech.strings(app).getString(phrase))
        }

        fun awaitDriver(boards: Flow<Board>, valid: () -> Boolean,
                        detector: suspend (ClubFeed, Flow<Board?>) -> Unit) {
            voiceMode = VoiceMode.MANUAL
            speech.prepare(options.requiresHeadphones, options.speech)
            greeting = R.string.radio_waiting
            greet()
            // This feed must keep receiving boards when the UI lifecycle stops.
            val feed = ClubFeed()
            val updates = MutableStateFlow<Board?>(null)
            scope.launch {
                val detection = launch { detector(feed, updates) }
                val collection = launch {
                    boards.collect { board ->
                        feed.board = board
                        updates.value = board
                    }
                }
                val started = SystemClock.elapsedRealtime()
                var nextRefresh = 0L
                while (isActive) {
                    val now = System.currentTimeMillis()
                    val elapsed = SystemClock.elapsedRealtime() - started
                    if (!valid() || elapsed >= 7_200_000) {
                        end()
                        return@launch
                    }
                    val board = feed.board
                    val fresh = feed.mine?.refreshed(board, now, voice = true)
                    if (fresh != null && fresh.club == club) {
                        detection.cancel()
                        race = RaceTracker(fresh)
                        lost = false
                        if (stopped?.club == club) stopped = null
                        startManualVoice()
                        service?.refresh(this@RaceRun)
                        // Subscribe before releasing the waiting collector so the shared socket stays open.
                        listen(boards)
                        collection.cancel()
                        return@launch
                    }
                    if (elapsed >= nextRefresh) {
                        nextRefresh = elapsed + 1000
                        val disconnected = board?.let { !it.fresh(now) } ?: (elapsed > 15_000)
                        if (lost != disconnected) {
                            lost = disconnected
                            if (lost) LiveHub.retry(club)
                            service?.refresh(this@RaceRun)
                        }
                        speech.refresh()
                        greet()
                    }
                    delay(250)
                }
            }
        }

        fun startManualVoice() {
            if (active !== this || finishing || lost || !options.voiceEnabled) return
            voicePolicy.resume(club)
            setVoice(VoiceMode.MANUAL)
        }

        fun stopVoice() {
            if (active !== this || !voiceActive) return
            if (waiting) return end()
            voicePolicy.stop(tracker.target)
            if (selected) end() else setVoice(VoiceMode.OFF)
        }

        fun syncVoice(settingsChanged: Boolean = false) {
            if (finishing) return
            if (waiting) {
                if (settingsChanged) speech.prepare(options.requiresHeadphones, options.speech)
                return
            }
            val next = voicePolicy.mode(voiceMode, options, club, tracker.board,
                System.currentTimeMillis(), speech::headphonesConnected)
            if (next != voiceMode && (!lost || next == VoiceMode.OFF)) setVoice(next)
            else if (voiceActive && settingsChanged) speech.prepare(options.requiresHeadphones, options.speech)
        }

        private fun setVoice(mode: VoiceMode) {
            voiceMode = mode
            if (voiceActive) speech.prepare(options.requiresHeadphones, options.speech) else speech.close()
            resetVoice()
            greeting = R.string.radio_connected.takeIf { voiceActive }
            greet()
        }

        private fun resetVoice() {
            pending?.cancel()
            radio = LapRadio(club)
            baseline = if (voiceActive && !lost) tracker.driver else null
            baseline?.let { radio.step(tracker.board, it, options) }
        }

        private fun updateVoice(previous: LiveRow) {
            if (voiceMode == VoiceMode.OFF) return
            if (finishing) {
                pending?.cancel()
                if (options.finish) speech.speak(RadioCue(true, false, null, null).message(app, tracker.driver, options))
                return
            }
            val board = tracker.board
            val row = tracker.driver
            if (board.state == BoxPhase.PAUSED) {
                resetVoice()
                return
            }
            if (!row.crossedSince(previous, club)) return
            // A time can also arrive before its lap counter. Compare to the last settled lap.
            val before = baseline ?: previous
            // Both Apex and Activity Box can publish lap count, time and position separately.
            pending?.cancel()
            pending = scope.launch {
                delay(350)
                if (tracker.driver.settledAfter(before).last == null) delay(850)
                val latest = tracker.board
                if (!latest.fresh(System.currentTimeMillis())) return@launch
                val settled = tracker.driver.settledAfter(before)
                baseline = tracker.driver
                val cue = radio.step(latest, settled, options) ?: return@launch
                speech.speak(cue.message(app, settled, options))
            }
        }

        fun updatePower() { service?.keepAwake(!visible && !finishing) }

        fun startBackground() {
            if (finishing || !visible) return
            requested = true
            try {
                // Requested only from a visible activity. A quick stop can cancel delivery before
                // onStartCommand, which would violate startForegroundService's five-second contract.
                if (app.startService(Intent(app, RaceService::class.java).putExtra(RaceService.RUN, id)) == null) failed()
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
                        RaceUpdate.IGNORED -> return@collect
                        RaceUpdate.END -> end()
                        RaceUpdate.LOST -> signalLost()
                        RaceUpdate.CURRENT, RaceUpdate.FINISH -> {
                            val recovered = lost
                            lost = false
                            finishing = board.state == BoxPhase.FINISHED
                            if (finishing) updatePower()
                            if (recovered && !finishing) resetVoice() else updateVoice(previous)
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
                    } else if (tracker.missingExpired(now) || age > 120_000 || age < -2000) {
                        end()
                    } else if (!tracker.board.fresh(now)) {
                        if (!lost) LiveHub.retry(club)
                        signalLost()
                    } else if (!lost) {
                        if (!voiceActive) syncVoice() else { speech.refresh(); greet() }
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
