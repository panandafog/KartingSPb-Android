package com.panandafog.karting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private enum class LiveAction(val title: Int) {
    DISPLAY(R.string.driver_display), VOICE(R.string.radio_title)
}

@Composable
internal fun LiveActions(club: Club, primo: PrimoPilot?) {
    val monitor = LocalMonitor.current
    val feed = monitor.feeds.getValue(club)
    val speaking = RaceAssistant.active?.takeIf { it.voiceActive }
    var picker by remember(club) { mutableStateOf<LiveAction?>(null) }

    fun open(action: LiveAction) {
        val started = feed.mine?.let {
            if (action == LiveAction.VOICE) RaceAssistant.startVoice(it, feed.board) else monitor.openDisplay(it)
        }
        if (started != true) picker = action
    }

    if (RaceAssistant.options.voiceEnabled) {
        if (speaking == null) {
            IconButton({ open(LiveAction.VOICE) }) {
                Icon(painterResource(R.drawable.headphones), stringResource(R.string.radio_start_engineer),
                    Modifier.size(25.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            IconButton(speaking::stopVoice) {
                Icon(painterResource(R.drawable.stop_engineer), stringResource(R.string.radio_stop_engineer),
                    Modifier.size(25.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
    IconButton({ open(LiveAction.DISPLAY) }) {
        Icon(painterResource(R.drawable.speedometer), stringResource(R.string.driver_display),
            Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    picker?.let { action ->
        if (action == LiveAction.DISPLAY) {
            DisplayDriverPicker(club, feed) { picker = null }
        } else if (speaking != null || !RaceAssistant.options.voiceEnabled) {
            LaunchedEffect(Unit) { picker = null }
        } else {
            LiveDriverPicker(club, feed, primo, action, { picker = null }) { target ->
                RaceAssistant.startVoice(target, feed.board)
            }
        }
    }
}

@Composable
internal fun DisplayDriverPicker(club: Club, feed: ClubFeed, dismiss: () -> Unit) {
    val monitor = LocalMonitor.current
    LiveDriverPicker(club, feed, null, LiveAction.DISPLAY, dismiss, monitor::openDisplay)
}

@Composable
private fun LiveDriverPicker(club: Club, feed: ClubFeed, primo: PrimoPilot?, action: LiveAction, dismiss: () -> Unit,
                             choose: (DisplayTarget) -> Boolean) {
    val monitor = LocalMonitor.current
    var query by remember { mutableStateOf("") }
    var changed by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    val now = timingClock()
    val board = feed.board
    val voice = action == LiveAction.VOICE
    MenuSheet(action.title, dismiss) {
        if (voice) {
            val book = LocalPilots.current
            val debug = BuildConfig.DEBUG && diagnostics()?.enabled == true
            val identified = if (club == Club.PRIMO) primo != null else book.identified
            if (identified || debug) SettingsGroup {
                if (identified) SettingsLink(R.string.radio_wait_for_me) {
                    if (RaceAssistant.waitForMe(book, primo)) dismiss() else changed = true
                }
                if (debug) SettingsLink(R.string.radio_debug_next) {
                    if (RaceAssistant.waitForNextDriver(club, board)) dismiss() else changed = true
                }
            }
        }
        Caption(stringResource(if (voice) R.string.live_pick_voice else R.string.live_pick_display))
        OutlinedTextField(query, { query = it; changed = false }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.live_find_driver)) }, singleLine = true)
        val filter = kartNumber(query)
        val drivers = board?.rows.orEmpty().filter {
            filter.isEmpty() || it.kart?.trim().equals(filter, ignoreCase = true) || it.name.contains(filter, ignoreCase = true)
        }
        val byNumber = drivers.isEmpty() || filter.any(Char::isDigit) || query.trimStart().let { it.startsWith('#') || it.startsWith('№') } ||
            drivers.any { it.kart?.trim().equals(filter, ignoreCase = true) }
        if (!voice && filter.isNotEmpty() && byNumber) {
            Button(onClick = {
                monitor.selectKart(club, query)
                dismiss()
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.display_open_kart, filter), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SettingsGroup {
            when {
                board == null || board.rows.isEmpty() -> Text(stringResource(R.string.waiting))
                !board.fresh(now) -> Text(stringResource(R.string.stale))
                voice && !board.canSelectVoice(now) -> Text(stringResource(R.string.live_no_active_heat))
                drivers.isEmpty() -> Text(stringResource(R.string.live_no_match))
                else -> drivers.forEach { row ->
                    key(row.id) {
                        Row(Modifier.fillMaxWidth().clickable {
                            if (choose(DisplayTarget(club, board, row))) dismiss() else changed = true
                        }.heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.kart?.takeIf { it.isNotBlank() }?.let {
                                Text("#$it", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(row.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            row.position?.let { Caption("P$it") }
                        }
                    }
                }
            }
        }
        if (changed) Caption(stringResource(R.string.driver_missing))
        if (voice) {
            SettingsGroup { SettingsLink(R.string.radio_menu) { settings = true } }
            if (settings) RadioSettings { settings = false }
        }
    }
}
