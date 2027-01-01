package com.panandafog.karting

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

internal enum class LoadingStyle(val label: Int) {
    SHIMMER(R.string.debug_shimmer), PULSE(R.string.debug_pulse), TRACK(R.string.debug_track), SYSTEM(R.string.debug_spinner)
}

@Composable
internal fun TrackIndicator() {
    val progress = rememberInfiniteTransition(label = "track").animateFloat(0f, 1f,
        infiniteRepeatable(tween(1250, easing = LinearEasing)), label = "lap")
    val accent = MaterialTheme.colorScheme.primary
    val rail = MaterialTheme.colorScheme.onSurface.copy(alpha = .2f)
    Box(Modifier.size(54.dp, 32.dp).progressSemantics().drawWithCache {
        val rect = Rect(Offset.Zero, size).deflate(3.dp.toPx())
        val track = Path().apply { addRoundRect(RoundRect(rect, CornerRadius(rect.height / 2))) }
        val measure = PathMeasure().apply { setPath(track, true) }
        val segment = Path()
        val background = Stroke(2.dp.toPx())
        val foreground = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
        onDrawBehind {
            val end = progress.value * measure.length
            val start = end - .24f * measure.length
            segment.rewind()
            if (start < 0) measure.getSegment(measure.length + start, measure.length, segment)
            measure.getSegment(start.coerceAtLeast(0f), end, segment)
            drawPath(track, rail, style = background)
            drawPath(segment, accent, style = foreground)
        }
    })
}
