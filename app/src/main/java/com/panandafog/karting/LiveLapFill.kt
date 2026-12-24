package com.panandafog.karting

import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

internal fun LiveRow.lapFraction(now: Long): Float? {
    val start = lapStart ?: return null
    val length = duration?.takeIf { it > 0 } ?: return null
    return ((now - start).toFloat() / length).coerceIn(0f, 1f)
}

// All visible cards read one clock during drawing, without recomposing the list on every frame.
@Composable
internal fun rememberLapClock(rows: List<LiveRow>): LongState? {
    val end = remember(rows) {
        rows.maxOfOrNull { row ->
            val start = row.lapStart
            val length = row.duration
            if (start != null && length != null && length > 0) start + length else 0L
        }
    }?.takeIf { it > 0 } ?: return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clock = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycle, end) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            clock.longValue = System.currentTimeMillis()
            while (clock.longValue < end) {
                withFrameMillis { clock.longValue = System.currentTimeMillis() }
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
        val top = size.height - minOf(28.dp.toPx(), size.height * .35f)
        val fill = Brush.verticalGradient(
            0f to accent.copy(alpha = 0f),
            .55f to accent.copy(alpha = .14f),
            1f to accent.copy(alpha = .66f),
            startY = top, endY = size.height
        )
        onDrawBehind {
            val fraction = row.lapFraction(clock.longValue) ?: return@onDrawBehind
            clipRect(top = top, right = size.width * fraction) { drawRect(fill) }
        }
    }
}
