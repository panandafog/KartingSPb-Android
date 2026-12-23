package com.panandafog.karting

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun timingClock(period: Long = 1000): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(System.currentTimeMillis(), lifecycle, period) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                value = System.currentTimeMillis()
                delay(period)
            }
        }
    }.value
}

@Composable
internal fun RaceBanner(monitor: RaceMonitor, visible: Club?, modifier: Modifier, open: (Club) -> Unit) {
    val now = timingClock()
    val club = monitor.feeds.filter { (club, feed) -> club != visible && feed.offersBanner(now) }
        .maxByOrNull { (_, feed) -> if (feed.board?.state == BoxPhase.RUNNING) 1 else 0 }?.key ?: return
    val dismiss = stringResource(R.string.dismiss_banner)
    val feed = monitor.feeds.getValue(club)
    Surface(modifier.safeDrawingPadding().padding(12.dp), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primary, shadowElevation = 6.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ open(club) }, Modifier.weight(1f, fill = false)) {
                Text(stringResource(R.string.your_race, stringResource(club.title)) + "  →", color = Color.Black)
            }
            IconButton({ feed.dismissed = feed.mine }) {
                Text("×", fontSize = 24.sp, color = Color.Black, modifier = Modifier.semantics {
                    contentDescription = dismiss
                })
            }
        }
    }
}

@Composable
internal fun LiveRow.gapLabel() = gap?.let { "+" + lapTime(it) }
    ?: gapLaps?.let { pluralStringResource(R.plurals.gap_laps, it, it) }

@Composable
internal fun LapProgress(row: LiveRow, now: Long) {
    val start = row.lapStart ?: return
    val duration = row.duration ?: return
    if (duration > 0) LinearProgressIndicator(
        progress = { ((now - start).toFloat() / duration).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun DriverDisplay(activity: Activity, target: DisplayTarget, feed: ClubFeed, close: () -> Unit) {
    BackHandler(onBack = close)
    DisposableEffect(activity) {
        val orientation = activity.requestedOrientation
        val window = activity.window
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val keepOn = window.attributes.flags and flag != 0
        window.addFlags(flag)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (!keepOn) window.clearFlags(flag)
            activity.requestedOrientation = orientation
        }
    }
    val now = timingClock(200)
    val board = feed.board ?: target.initial
    val row = target.resolve(board)
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            if (row == null) {
                Text(stringResource(R.string.driver_missing), Modifier.align(Alignment.Center))
            } else {
                val finish = board.state == BoxPhase.FINISHED
                val current = board.fresh(now)
                Column(Modifier.fillMaxSize().padding(top = 8.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                    Row(Modifier.fillMaxWidth().padding(end = 64.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        row.kart?.let { Text(stringResource(R.string.kart, it), color = MaterialTheme.colorScheme.primary) }
                        if (row.hasLapCount) Text(stringResource(R.string.laps, row.laps))
                        val status = when {
                            finish -> null
                            board.disconnected -> R.string.reconnect
                            !current -> R.string.stale
                            board.state == BoxPhase.PAUSED -> R.string.paused
                            board.state == BoxPhase.STOPPED -> R.string.stopped
                            else -> null
                        }
                        if (status != null) Text(stringResource(status), color = MaterialTheme.colorScheme.error)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.position?.let { Metric(R.string.position, "P$it", 54, MaterialTheme.colorScheme.primary) }
                        val lap = if (finish) row.best else row.last
                        Metric(if (finish) R.string.best else R.string.last_lap, lap?.let(::lapTime) ?: "–", 64)
                        if (!finish && current) {
                            board.remaining?.let { Metric(R.string.laps_left, it.toString(), 40) }
                            if (board.remaining == null) board.seconds?.let {
                                val elapsed = if (board.state == BoxPhase.RUNNING) (now - board.received).coerceAtLeast(0) / 1000 else 0L
                                val left = (it - elapsed).coerceAtLeast(0)
                                Metric(R.string.time_left, String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60), 30)
                            }
                        }
                    }
                    if (current && !finish) LapProgress(row, now)
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        if (finish) {
                            row.average?.let { Metric(R.string.average, lapTime(it)) }
                            board.fastest?.let { Metric(R.string.race_fastest, lapTime(it)) }
                            row.last?.let { Metric(R.string.last_lap, lapTime(it)) }
                        } else {
                            row.best?.let { Metric(R.string.best, lapTime(it)) }
                            row.delta?.let {
                                val sign = if (it < 0) "−" else "+"
                                Metric(R.string.lap_delta, sign + lapTime(abs(it)), color =
                                    if (it < 0) Color(0xFF81ED93) else if (it > 0) Color(0xFFFF867F) else Color.White)
                            }
                            if (row.interval != null) Metric(R.string.to_ahead, "+" + lapTime(row.interval))
                            else row.gapLabel()?.let { Metric(R.string.to_leader, it) }
                        }
                    }
                    if (finish) Text(stringResource(R.string.finished), color = MaterialTheme.colorScheme.primary)
                }
            }
            TextButton(close, Modifier.align(Alignment.TopEnd)) { Text(stringResource(R.string.back)) }
        }
    }
}

@Composable
private fun Metric(label: Int, value: String, size: Int = 24, color: Color = Color.White) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = Color.LightGray, maxLines = 1)
        Text(value, fontSize = size.sp, lineHeight = (size + 4).sp, fontWeight = FontWeight.Bold, maxLines = 1, color = color)
    }
}
