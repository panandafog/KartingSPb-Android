package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class LiveTimestamp(val label: Int, val at: Long)

// lastPassing also carries an observed lap for providers without crossing timestamps.
// Prefer either official timestamp to a local observation, even after a reconnect.
internal val Board.latestTiming: LiveTimestamp?
    get() = when {
        !observedLap && lastPassing != null && (lastSession == null || lastPassing >= lastSession) ->
            LiveTimestamp(R.string.passing, lastPassing)
        lastSession != null -> LiveTimestamp(R.string.live_session_event, lastSession)
        lastPassing != null -> LiveTimestamp(R.string.live_lap_observed, lastPassing)
        else -> null
    }

@Composable
internal fun LiveRaceInfo(data: Board, now: Long) {
    val phase = when (data.state) {
        BoxPhase.RUNNING -> R.string.running
        BoxPhase.PAUSED -> R.string.paused
        BoxPhase.STOPPED -> R.string.stopped
        BoxPhase.FINISHED -> R.string.finished
        else -> null
    }
    val status = listOfNotNull(phase?.let { stringResource(it) },
        data.actualStart?.let { stringResource(R.string.live_start, it.rankDate()) })
    if (status.isNotEmpty()) Caption(status.joinToString(" · "))
    if (data.title.isNotBlank()) Text(data.title, style = MaterialTheme.typography.titleLarge)
    data.progressReading(now)?.let {
        Text(stringResource(it.label) + " · " + it.value, style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary)
    }
    val details = listOfNotNull(data.configuration?.takeUnless { it.equals(data.title, true) },
        data.ranking?.let { stringResource(if (it == LiveOrder.POSITION) R.string.report_by_pos else R.string.report_by_best) })
    if (details.isNotEmpty()) Caption(details.joinToString(" · "))
    if (data.pitlaneKarts.isNotEmpty()) Caption(stringResource(R.string.live_pitlane, data.pitlaneKarts.joinToString()))
}

private val liveTime = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss").withZone(ZoneId.of("Europe/Moscow"))

@Composable
private fun TimestampLine(stamp: LiveTimestamp, now: Long) {
    val seconds = (now - stamp.at) / 1000
    val age = when {
        seconds < -2 -> null
        seconds <= 0 -> stringResource(R.string.live_just_now)
        seconds < 60 -> stringResource(R.string.live_seconds_ago, seconds)
        seconds < 3600 -> stringResource(R.string.live_minutes_ago, seconds / 60)
        else -> stringResource(R.string.live_hours_ago, seconds / 3600)
    }
    val label = stringResource(stamp.label, liveTime.format(Instant.ofEpochMilli(stamp.at)))
    Caption(listOfNotNull(label, age).joinToString(" · "))
}

@Composable
internal fun LiveFreshness(data: Board, now: Long) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.live_freshness), style = MaterialTheme.typography.titleMedium)
        data.latestTiming?.let { TimestampLine(it, now) }
        TimestampLine(LiveTimestamp(R.string.live_received, data.received), now)
    }
}

@Composable
internal fun PrimoLiveWebsite() {
    val context = LocalContext.current
    TextButton(onClick = { context.openClubLink("https://www.apex-timing.com/live-timing/primo-karting/") },
        modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.live_website)) }
}
