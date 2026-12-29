package com.panandafog.karting

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

// Exercise the real tracker and lap rules without changing identity, persistence, or the service.
@Composable
internal fun VoicePreview(club: Club, board: Board) {
    val options = RaceAssistant.options
    val monitor = LocalMonitor.current
    val now = timingClock()
    if (RaceAssistant.active != null || monitor.feeds.values.any { it.participant(now) != null } ||
        !board.trackable(now) || board.rows.isEmpty()) return
    val app = LocalContext.current.applicationContext as Application
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var picker by remember { mutableStateOf(false) }
    var selected by remember(club, board.raceID) { mutableStateOf<DisplayTarget?>(null) }
    val target = selected
    if (target == null) {
        TextButton({ picker = true }) { Text(stringResource(R.string.debug_voice)) }
        if (picker) MenuSheet(R.string.debug_voice, { picker = false }) {
            Caption(stringResource(R.string.debug_voice_help))
            board.rows.forEach { row ->
                TextButton(onClick = {
                    selected = DisplayTarget(club, board, row)
                    picker = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(listOfNotNull(row.kart, row.name).joinToString(" · "))
                }
            }
        }
        return
    }
    val current by rememberUpdatedState(board)
    val speech = remember(target) { RaceSpeech(app) }
    LaunchedEffect(lifecycle, target, options) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val tracker = RaceTracker(target)
            val radio = LapRadio(club)
            val caution = EngineerCaution()
            try {
                speech.prepare(options.requiresHeadphones, options.speech, options.trustedBluetooth)
                if (club == Club.DRIVE && options.yellow) launch {
                    DriveCautions.warnings(current = { tracker.board }).collect {
                        if (!tracker.lost && selected == target) speech.speak(options.phrases(app).yellow)
                    }
                }
                snapshotFlow { current }.collect { next ->
                    when (tracker.update(next, System.currentTimeMillis())) {
                        RaceUpdate.IGNORED -> Unit
                        RaceUpdate.CURRENT -> {
                            val row = tracker.driver
                            val warning = if (caution.update(next, System.currentTimeMillis()) && options.yellow)
                                options.phrases(app).yellow + "." else null
                            val cue = radio.step(next, row, options)?.message(app, row, options)
                            speech.speak(listOfNotNull(warning, cue).joinToString(" "))
                        }
                        RaceUpdate.END, RaceUpdate.LOST, RaceUpdate.FINISH -> selected = null
                    }
                }
            } finally { speech.close() }
        }
    }
    Row {
        TextButton({ selected = null }) { Text(stringResource(R.string.debug_stop)) }
        TextButton({ monitor.display = target }) { Text(stringResource(R.string.driver_display)) }
    }
    Caption(target.driver.name + " · " + stringResource(speech.status))
}
