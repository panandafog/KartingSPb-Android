package com.panandafog.karting

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun LoadingRows(count: Int = 5, chart: Boolean = false, inset: Boolean = false) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(180); visible = true }
    val height = if (chart) 236.dp else (count * 82 - 6).dp
    val modifier = Modifier.fillMaxWidth().padding(if (inset) 16.dp else 0.dp).height(height)
    if (!visible) {
        Spacer(modifier)
        return
    }
    val debug = diagnostics()
    if (debug?.enabled == true) debug.Loading(count, chart, modifier)
    else LoadingSkeleton(count, chart, modifier)
}

@Composable
internal fun LoadingSkeleton(count: Int, chart: Boolean, modifier: Modifier, pulse: Boolean = false) {
    val animation = rememberInfiniteTransition(label = "loading")
    val phase = animation.animateFloat(0f, 1f, if (pulse)
        infiniteRepeatable(tween(740, easing = FastOutSlowInEasing), RepeatMode.Reverse)
        else infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "highlight")
    val base = MaterialTheme.colorScheme.onSurface.copy(alpha = .065f)
    val shine = base.copy(alpha = .17f)
    val label = stringResource(R.string.loading)
    Canvas(modifier.semantics {
        contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    }) {
        val x = (1.8f * phase.value - .4f) * size.width
        val brush = if (pulse) SolidColor(base.copy(alpha = base.alpha + (shine.alpha - base.alpha) * phase.value))
            else Brush.horizontalGradient(listOf(base, shine, base), x - size.width * .38f, x + size.width * .38f)
        fun block(left: Float, y: Float, width: Float, h: Float) {
            drawRoundRect(brush, Offset(size.width * left, y.dp.toPx()), Size(size.width * width, h.dp.toPx()),
                CornerRadius(8.dp.toPx()))
        }
        if (chart) {
            block(0f, 10f, .45f, 20f)
            block(0f, 46f, 1f, 138f)
            block(0f, 202f, .68f, 16f)
        } else repeat(count) { index ->
            val y = 82f * index
            drawRoundRect(base.copy(alpha = .04f), Offset(0f, y.dp.toPx()), Size(size.width, 76.dp.toPx()),
                CornerRadius(18.dp.toPx()))
            block(.05f, y + 17, if (index % 2 == 0) .52f else .38f, 16f)
            block(.05f, y + 45, .29f, 11f)
            block(.77f, y + 28, .18f, 17f)
        }
    }
}

@Composable
internal fun CachedNotice(retry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.cached_results), Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(retry) { Text(stringResource(R.string.retry)) }
    }
}
