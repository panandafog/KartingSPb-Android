package com.panandafog.karting

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

internal class LiveScales(rows: List<LiveRow>) {
    val last = PaceColors(rows.mapNotNull { it.last })
    val best = PaceColors(rows.mapNotNull { it.best })
    val average = PaceColors(rows.mapNotNull { it.average })
}

@Composable
internal fun LiveDriverCard(row: LiveRow, name: String, scales: LiveScales, modifier: Modifier,
                            avatar: @Composable () -> Unit, actions: () -> Unit, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.surface)
        .then(modifier).combinedClickable(onClick = open, onLongClick = actions,
            onLongClickLabel = stringResource(R.string.live_driver_actions))
        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.position?.toString() ?: "–", Modifier.width(32.dp), color = colors.primary)
            avatar()
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            row.kart?.let { Text(stringResource(R.string.kart, it), Modifier.padding(start = 8.dp)) }
            Chevron(Modifier.padding(start = 4.dp), ChevronDirection.FORWARD)
        }
        if (row.hasLapCount || row.kartModel != null || row.last != null || row.best != null || row.average != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.kartModel?.let { Caption(it) }
                if (row.hasLapCount) Caption(stringResource(R.string.laps, row.laps))
                row.last?.let { LiveTime(R.string.last_lap, it, scales.last[it]) }
                row.best?.let { LiveTime(R.string.best, it, scales.best[it]) }
                row.average?.let { LiveTime(R.string.average, it, scales.average[it]) }
            }
        }
        val previous = listOfNotNull(row.previous, row.lapBeforePrevious)
        if (previous.isNotEmpty()) Caption(stringResource(R.string.live_earlier, previous.joinToString(" · ", transform = ::lapTime)))
        val gap = row.gapLabel()
        val interval = liveGapLabel(row.interval, row.intervalLaps)
        if (gap != null || interval != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                gap?.let { Caption(stringResource(R.string.to_leader) + " " + it) }
                interval?.let { Caption(stringResource(R.string.to_ahead) + " " + it) }
            }
        }
        if (row.currentLapTime != null || row.sessionTime != null || row.pits != null || row.pitTime != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.currentLapTime?.let { LiveTime(R.string.live_on_lap, it) }
                row.sessionTime?.let { LiveTime(R.string.report_session_time, it) }
                row.pits?.let { Caption(stringResource(R.string.primo_live_pits) + " " + it) }
                row.pitTime?.let { LiveTime(R.string.report_pit_time, it) }
            }
        }
        row.stint?.let { stint ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Caption(stringResource(R.string.report_stint, stint.number))
                stint.laps?.let { Caption(stringResource(R.string.laps, it)) }
                stint.best?.let { LiveTime(R.string.best, it) }
                stint.average?.let { LiveTime(R.string.average, it) }
            }
        }
    }
}

@Composable
private fun LiveTime(label: Int, time: Int, tint: Color = Color.Unspecified) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Caption(stringResource(label) + " ")
        Text(lapTime(time), color = tint, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
    }
}
