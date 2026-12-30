package com.panandafog.karting

import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativePaint
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

internal fun LiveRow.lapFraction(now: Long): Float? {
    val start = lapStart ?: return null
    val length = duration?.takeIf { it > 0 } ?: return null
    return ((now - start).toFloat() / length).coerceIn(0f, 1f)
}

internal val LiveRow.lapEnd: Long?
    get() {
        val start = lapStart ?: return null
        val length = duration?.takeIf { it > 0 } ?: return null
        return (start + length).takeIf { it > start }
    }

// All visible cards read one clock during drawing, without recomposing the list on every frame.
@Composable
internal fun rememberLapClock(rows: List<LiveRow>): LongState? {
    val end = remember(rows) { rows.maxOfOrNull { it.lapEnd ?: 0L } }?.takeIf { it > 0 } ?: return null
    return rememberLapClock(end)
}

@Composable
internal fun rememberLapClock(end: Long): LongState {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle, end) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            clock.longValue = System.currentTimeMillis()
            if (clock.longValue >= end) return@repeatOnLifecycle
            // Use presentation times rather than the (occasionally delayed) callback time.
            val epoch = withFrameMillis { frame ->
                val now = System.currentTimeMillis()
                clock.longValue = now
                now - frame
            }
            while (clock.longValue < end) {
                withFrameMillis { frame -> clock.longValue = minOf(end, epoch + frame) }
            }
        }
    }
    return clock
}

@Composable
internal fun Modifier.lapFill(row: LiveRow, clock: LongState?, now: Long): Modifier {
    if (clock == null) return this
    val progress = row.lapFraction(now) ?: return this
    val accent = MaterialTheme.colorScheme.primary
    return progressSemantics(progress).drawWithCache {
        val top = size.height - minOf(14.dp.toPx(), size.height * .175f)
        // Ease in from transparent without a visible change of slope mid-fade.
        val stops = List(17) { index ->
            val t = index / 16f
            accent.copy(alpha = .66f * t * t * (1.5f - .5f * t))
        }
        val paint = Paint().apply {
            isAntiAlias = true
            nativePaint.isDither = true
            Brush.verticalGradient(stops, top, size.height).applyTo(size, this, 1f)
        }
        onDrawBehind {
            val fraction = row.lapFraction(clock.longValue) ?: return@onDrawBehind
            drawIntoCanvas { it.drawRect(0f, top, size.width * fraction, size.height, paint) }
        }
    }
}
