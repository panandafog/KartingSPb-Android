package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

// No LiveHub subscription, archive writes or simulated identity in the shared club feed.
internal fun startEngineerTest(club: Club, test: EngineerTestRace): Boolean {
    if (RaceAssistant.active != null || !RaceAssistant.options.voiceEnabled || !RaceAssistant.visible) return false
    val owner = RaceAssistant.Simulation(test.title)
    val source = test.boards()
    if (test.delayMs > 0) {
        return RaceAssistant.waitForRace(club, owner, null, source) { feed, updates ->
            updates.collect { board ->
                feed.mine = board?.rows?.singleOrNull()?.let { DisplayTarget(club, board, it) }
            }
        }
    }
    val first = test.board(0, System.currentTimeMillis())
    RaceAssistant.start(DisplayTarget(club, first, first.rows.single()), owner, null, source)
    return RaceAssistant.active?.owner === owner
}

@Composable
internal fun EngineerDiagnostics(club: Club, journal: EngineerJournal, copy: @Composable (() -> String) -> Unit) {
    val context = LocalContext.current
    val options = RaceAssistant.options
    val active = RaceAssistant.active
    val title = stringResource(R.string.debug_test_race)
    var failed by remember { mutableStateOf(false) }
    var logOpen by rememberSaveable { mutableStateOf(false) }
    Text(title, style = MaterialTheme.typography.titleMedium)
    if (active?.simulation != null) {
        // RaceTracker is mutable. Refresh just the debug readout on the live clock.
        val now = timingClock()
        val driver = if (active.waiting) null else active.tracker.driver
        val progress = if (driver == null) stringResource(R.string.radio_waiting) else
            stringResource(R.string.debug_test_progress, driver.laps)
        Caption(stringResource(active.club.title) + " · " + progress)
        Caption(stringResource(when {
            active.finishing -> R.string.finished
            active.lost || (!active.waiting && !active.tracker.board.fresh(now)) -> R.string.reconnect
            RaceAssistant.speech.status != R.string.radio_ready -> RaceAssistant.speech.status
            active.backgroundActive -> R.string.radio_background_active
            else -> R.string.radio_foreground
        }))
        TextButton(active::end) { Text(stringResource(R.string.debug_stop)) }
    } else if (active != null || !options.voiceEnabled) {
        Caption(stringResource(if (active != null) R.string.debug_test_busy else R.string.debug_test_disabled))
    } else {
        Caption(stringResource(R.string.debug_test_info))
        if (options.requiresHeadphones && !RaceAssistant.speech.headphonesConnected(options.trustedBluetooth)) {
            Caption(stringResource(R.string.radio_headset))
        }
        if (!options.background || !RaceService.canNotify(context) || RaceAssistant.backgroundFailed) {
            Caption(stringResource(R.string.debug_test_background))
        }
        Button({ failed = !startEngineerTest(club, EngineerTestRace(title)) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.debug_test_now))
        }
        OutlinedButton({ failed = !startEngineerTest(club, EngineerTestRace(title, 60_000)) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.debug_test_later))
        }
        if (failed) Caption(stringResource(R.string.debug_test_unavailable))
    }
    SettingsLink(R.string.debug_engineer_journal) { logOpen = true }
    if (logOpen) DetailPage(stringResource(R.string.debug_engineer_journal), { logOpen = false }) {
        val events by journal.events.collectAsState()
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Caption(stringResource(R.string.debug_engineer_help, EngineerJournal.CAPACITY))
            var environment by remember { mutableStateOf(journal.environment()) }
            Caption(environment)
            TextButton({ environment = journal.environment(); journal.event("Manual check $environment") }) {
                Text(stringResource(R.string.debug_check_audio))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                copy(journal::report)
                TextButton(journal::clear, enabled = events.isNotEmpty()) { Text(stringResource(R.string.debug_engineer_clear)) }
            }
            if (events.isEmpty()) Caption(stringResource(R.string.debug_engineer_empty))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(events.asReversed()) {
                    Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
