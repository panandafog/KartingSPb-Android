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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow

/** One service owns both the optional wait in Live and the resulting race. */
internal object RaceAssistant {
    private object SelectedDriver
    class Simulation(val title: String)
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
    @Volatile var visible = false
        private set
    private var sequence = 0L

    fun init(context: Application) {
        if (::app.isInitialized) {
            // An Android language change can recreate the activity in the same process.
            if (options.speech.language.isEmpty()) {
                options = RadioOptions.read(context)
                active?.syncVoice(settingsChanged = true)
            }
            return
        }
        app = context
        options = RadioOptions.read(app)
        speech = RaceSpeech(app)
    }

    fun configure(value: RadioOptions) {
        val old = options
        options = value
        value.save(app)
        engineerEvent { "Settings enabled=${value.voiceEnabled} auto=${value.automaticStart} background=${value.background} headphones=${value.requiresHeadphones} every=${value.frequency}" }
        if (!value.voiceEnabled) active?.takeIf { it.selected || it.waiting }?.end()
        active?.syncVoice(settingsChanged = true)
        if (!value.background) {
            active?.stopBackground()
            if (old.background) RaceNotifications.clearResult(app)
        }
        if (value.background && !old.background) backgroundFailed = false
    }

    fun visibility(shown: Boolean) {
        visible = shown
        if (active != null) engineerEvent { "App visible=$shown service=${active?.inBackgroundService}" }
        active?.updatePower()
        if (!shown && active?.inBackgroundService != true) {
            if (active != null) engineerEvent { "Stopping: background service unavailable" }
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
                engineerEvent { "Stopping: profile changed" }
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
        activate(run)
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
        activate(run)
        run.awaitDriver(boards, valid, detector)
        return true
    }

    private fun activate(run: RaceRun) {
        if (run.simulation == null) RaceNotifications.clearResult(app)
        active = run
        if (BuildConfig.DEBUG) EngineerLog.sink?.resetMonitor()
        engineerEvent { "Session club=${run.club.name} test=${run.simulation != null} selected=${run.selected} waiting=${run.waiting} background=${options.background} notify=${RaceService.canNotify(app)} every=${options.frequency}" }
        if (options.background && !backgroundFailed && RaceService.canNotify(app)) run.startBackground()
    }

    fun stopForHeat() {
        val run = active
        if (run?.simulation == null) {
            run?.takeUnless { it.waiting }?.let { stopped = it.tracker.target }
            RaceNotifications.clearResult(app)
        }
        run?.end()
    }

    class RaceRun(val id: Long, val club: Club, target: DisplayTarget?, val owner: Any, val selection: Long?) {
        val simulation = if (BuildConfig.DEBUG) owner as? Simulation else null
        val selected = owner === SelectedDriver || simulation != null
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

        private var greetingPending = false
        private var lastWaitCue = 0L
        private var caution = EngineerCaution()
        private var cautionPending: Long? = null

        private fun greet() {
            if (!greetingPending || (options.requiresHeadphones && !speech.headphonesConnected(options.trustedBluetooth))) return
            greetingPending = false
            if (waiting) lastWaitCue = SystemClock.elapsedRealtime()
            val phrases = options.phrases(app)
            engineerEvent { "Greeting waiting=$waiting" }
            speech.speak(if (waiting) phrases.waiting else phrases.introduction)
        }

        fun awaitDriver(boards: Flow<Board>, valid: () -> Boolean,
                        detector: suspend (ClubFeed, Flow<Board?>) -> Unit) {
            voiceMode = VoiceMode.MANUAL
            speech.prepare(options.requiresHeadphones, options.speech, options.trustedBluetooth)
            greetingPending = true
            greet()
            // This feed must keep receiving boards when the UI lifecycle stops.
            val feed = ClubFeed()
            val updates = MutableStateFlow<Board?>(null)
            scope.launch {
                val detection = launch { detector(feed, updates) }
                val collection = launch {
                    boards.collect { board ->
                        engineerPacket(board)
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
                        engineerEvent { "Wait ended timeout=${elapsed >= 7_200_000}" }
                        end()
                        return@launch
                    }
                    val board = feed.board
                    val fresh = feed.mine?.refreshed(board, now, voice = true)
                    if (fresh != null && fresh.club == club) {
                        detection.cancel()
                        race = RaceTracker(fresh)
                        lost = false
                        engineerEvent { "Wait matched after=${elapsed}ms rows=${fresh.initial.rows.size}" }
                        if (simulation == null && stopped?.club == club) stopped = null
                        startManualVoice()
                        service?.refresh(this@RaceRun)
                        // Subscribe before releasing the waiting collector so the shared socket stays open.
                        listen(boards)
                        collection.cancel()
                        return@launch
                    }
                    if (elapsed >= nextRefresh) {
                        nextRefresh = elapsed + 1000
                        if (BuildConfig.DEBUG) EngineerLog.sink?.tick()
                        val disconnected = board?.let { !it.fresh(now) } ?: (elapsed > 15_000)
                        if (lost != disconnected) {
                            lost = disconnected
                            engineerEvent { "Waiting signal lost=$lost" }
                            if (lost && simulation == null) LiveHub.retry(club)
                            service?.refresh(this@RaceRun)
                        }
                        speech.refresh()
                        greet()
                        val clock = SystemClock.elapsedRealtime()
                        if (!greetingPending && !speech.busy && clock - lastWaitCue >= 45_000 &&
                            (!options.requiresHeadphones || speech.headphonesConnected(options.trustedBluetooth))) {
                            lastWaitCue = clock
                            val phrases = options.phrases(app)
                            engineerEvent { "Wait reminder disconnected=$disconnected elapsed=${elapsed}ms" }
                            speech.speak(if (disconnected) phrases.disconnected else phrases.listening)
                        }
                    }
                    delay(250)
                }
            }
        }

        fun startManualVoice() {
            if (active !== this || finishing || lost || !options.voiceEnabled) return
            if (simulation == null) voicePolicy.resume(club)
            setVoice(VoiceMode.MANUAL)
        }

        fun stopVoice() {
            if (active !== this || !voiceActive) return
            engineerEvent { "Voice manually stopped" }
            if (waiting || simulation != null) return end()
            voicePolicy.stop(tracker.target)
            if (selected) end() else setVoice(VoiceMode.OFF)
        }

        fun syncVoice(settingsChanged: Boolean = false) {
            if (finishing) return
            if (waiting) {
                if (settingsChanged) speech.prepare(options.requiresHeadphones, options.speech, options.trustedBluetooth)
                return
            }
            var needsHeadphones = false
            val next = voicePolicy.mode(voiceMode, options, club, tracker.board, System.currentTimeMillis()) {
                speech.headphonesConnected(options.trustedBluetooth).also { needsHeadphones = !it }
            }
            engineerDecision("voice") {
                "Voice decision mode=$next enabled=${options.voiceEnabled} auto=${options.automaticStart} needsHeadphones=$needsHeadphones lost=$lost"
            }
            if (next != voiceMode && (!lost || next == VoiceMode.OFF)) setVoice(next)
            else if (voiceActive && settingsChanged) speech.prepare(options.requiresHeadphones, options.speech, options.trustedBluetooth)
        }

        private fun setVoice(mode: VoiceMode) {
            voiceMode = mode
            engineerEvent { "Voice mode=$mode headphones=${options.requiresHeadphones}" }
            if (voiceActive) speech.prepare(options.requiresHeadphones, options.speech, options.trustedBluetooth) else speech.close()
            resetVoice()
            greetingPending = voiceActive
            greet()
        }

        private fun resetVoice() {
            pending?.cancel()
            radio = LapRadio(club)
            caution = EngineerCaution()
            cautionPending = null
            baseline = if (voiceActive && !lost) tracker.driver else null
            baseline?.let {
                radio.step(tracker.board, it, options)
                caution.update(tracker.board, System.currentTimeMillis())
            }
        }

        private fun watchDriveCautions() {
            if (club != Club.DRIVE || simulation != null) return
            scope.launch {
                snapshotFlow { voiceActive && !waiting && !lost && options.yellow }.collectLatest { enabled ->
                    if (enabled) {
                        DriveCautions.warnings(current = { tracker.board }).collect { stamp ->
                            if (voiceActive && !lost && options.yellow) queueCaution(stamp)
                        }
                    } else cautionPending = null
                }
            }
        }

        // Join a warning to the settled lap if its result is arriving separately.
        // On its own it should not interrupt an announcement already in progress.
        private fun queueCaution(stamp: Long) {
            engineerEvent { "Caution queued" }
            cautionPending = stamp
            if (pending?.isActive == true) return
            pending = scope.launch {
                delay(550)
                while (speech.busy && System.currentTimeMillis() - stamp < 15_000) delay(100)
                takeCaution()?.let { speech.speak(it) }
            }
        }

        private fun takeCaution(): String? {
            val stamp = cautionPending ?: return null
            cautionPending = null
            val now = System.currentTimeMillis()
            if (!voiceActive || lost || !options.yellow || now - stamp !in -3_000L..15_000L ||
                !tracker.board.canSelectVoice(now)) return null
            return options.phrases(app).yellow + "."
        }

        private fun updateVoice(previous: LiveRow) {
            if (voiceMode == VoiceMode.OFF) return
            if (finishing) {
                pending?.cancel()
                engineerEvent { "Finish lap=${tracker.driver.laps} announce=${options.finish}" }
                if (options.finish) speech.speak(RadioCue(true, false, null, null).message(app, tracker.driver, options))
                return
            }
            val board = tracker.board
            val row = tracker.driver
            if (board.state == BoxPhase.PAUSED) {
                resetVoice()
                return
            }
            if (caution.update(board, System.currentTimeMillis()) && options.yellow) {
                board.lastPassing?.let(::queueCaution)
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
                if (!latest.fresh(System.currentTimeMillis())) {
                    engineerEvent { "Skipped crossing: stale board" }
                    return@launch
                }
                val settled = tracker.driver.settledAfter(before)
                baseline = tracker.driver
                val cue = radio.step(latest, settled, options)
                val phrase = listOfNotNull(takeCaution(), cue?.message(app, settled, options)).joinToString(" ")
                engineerEvent { "Crossing lap=${settled.laps} time=${settled.last != null} every=${options.frequency} cue=${cue != null} announce=${phrase.isNotBlank()}" }
                speech.speak(phrase)
            }
        }

        // Keep the CPU available through the final phrase and notification handoff.
        // The five-minute result then belongs entirely to NotificationManager.
        fun updatePower() { service?.keepAwake(!visible) }

        fun startBackground() {
            if (finishing || !visible) return
            requested = true
            engineerEvent { "Service requested" }
            try {
                // Requested only from a visible activity. A quick stop can cancel delivery before
                // onStartCommand, which would violate startForegroundService's five-second contract.
                if (app.startService(Intent(app, RaceService::class.java).putExtra(RaceService.RUN, id)) == null) failed()
            } catch (e: RuntimeException) {
                engineerEvent { "Service start failure=${e.javaClass.simpleName}" }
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
            engineerEvent { "Service unavailable visible=$visible" }
            backgroundFailed = true
            if (!visible) end()
        }

        fun stopBackground() {
            if (!inBackgroundService) return
            requested = false
            engineerEvent { "Service stopping" }
            service?.keepAwake(false)
            service = null
            app.stopService(Intent(app, RaceService::class.java))
        }

        fun listen(boards: Flow<Board>) {
            engineerPacket(tracker.board)
            syncVoice()
            watchDriveCautions()
            scope.launch {
                boards.collect { board ->
                    if (finishing) return@collect
                    engineerPacket(board)
                    val previous = tracker.driver
                    when (tracker.update(board, System.currentTimeMillis())) {
                        RaceUpdate.IGNORED -> return@collect
                        RaceUpdate.END -> {
                            engineerEvent { "Tracker ended sameHeat=${tracker.target.sameHeat(board)} missing=${tracker.missingExpired(System.currentTimeMillis())}" }
                            end()
                        }
                        RaceUpdate.LOST -> signalLost()
                        RaceUpdate.CURRENT, RaceUpdate.FINISH -> {
                            val recovered = lost
                            if (recovered) engineerEvent { "Timing recovered" }
                            lost = false
                            finishing = board.state == BoxPhase.FINISHED
                            if (recovered && !finishing) resetVoice() else updateVoice(previous)
                            if (finishing) finish() else service?.refresh(this@RaceRun)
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
                    if (BuildConfig.DEBUG) EngineerLog.sink?.tick()
                    val age = now - tracker.board.received
                    if (SystemClock.elapsedRealtime() - started > 7_200_000) {
                        engineerEvent { "Tracker time limit" }
                        stopForHeat()
                    } else if (tracker.missingExpired(now) || age > 120_000 || age < -2000) {
                        engineerEvent { "Tracker timeout age=${age}ms missing=${tracker.missingExpired(now)}" }
                        end()
                    } else if (!tracker.board.fresh(now)) {
                        if (!lost && simulation == null) LiveHub.retry(club)
                        signalLost()
                    } else if (!lost) {
                        if (!voiceActive) syncVoice() else { speech.refresh(); greet() }
                        if (tracker.driver.lapStart != null) service?.refresh(this@RaceRun)
                    }
                }
            }
        }

        private suspend fun finish() {
            if (!selected) WidgetUpdates.finished(app, club, tracker.board)
            val started = SystemClock.elapsedRealtime()
            // Only keep the service for speech that is actually pending. A broken TTS engine
            // must not hold the feed open indefinitely if it never reports completion.
            if (voiceMode != VoiceMode.OFF && options.finish && speech.busy) {
                service?.refresh(this)
                while (speech.busy && SystemClock.elapsedRealtime() - started < 15_000) delay(100)
            }
            if (active !== this) return
            // The UI's feed may still have the last pre-finish packet when the service ends.
            if (simulation == null) stopped = tracker.target
            if (simulation == null && inBackgroundService && options.background) {
                RaceNotifications.publishResult(app, this, SystemClock.elapsedRealtime() - started)
            }
            end()
        }

        private fun signalLost() {
            if (lost) return
            lost = true
            engineerEvent { "Tracker signal lost" }
            speech.stop()
            resetVoice()
            service?.refresh(this)
        }

        fun end() {
            if (active !== this) return
            engineerEvent { "Session ended waiting=$waiting finished=$finishing lost=$lost" }
            active = null
            scope.cancel()
            try { speech.close() } finally { stopBackground() }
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
