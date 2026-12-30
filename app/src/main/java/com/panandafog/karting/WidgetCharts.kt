package com.panandafog.karting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import kotlin.math.sqrt

// Match the space left by club_pace / club_overview before fitXY stretches the image.
// Draw in dp and cap each bitmap at 512 KiB, even on large launchers.
private inline fun chart(
    context: Context, width: Int, height: Int, overviewRows: Int = 0,
    draw: Canvas.(Float, Float) -> Unit
): Bitmap {
    val overview = overviewRows > 0
    val panelWidth = width.takeIf { it > 0 } ?: 329
    val panelHeight = height.takeIf { it > 0 } ?: if (overview) 345 else 155
    val w = (if (overview) panelWidth - 28f else (panelWidth - 38f) / 2f).coerceAtLeast(16f)
    val h = (if (overview) (panelHeight - 77f - 22f * overviewRows) / 2f else panelHeight - 64f).coerceAtLeast(16f)
    val scale = minOf(context.resources.displayMetrics.density, 768f / maxOf(w, h), sqrt(128f * 1024f / (w * h)))
    val bitmap = createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
    val canvas = Canvas(bitmap)
    canvas.scale(bitmap.width / w, bitmap.height / h)
    canvas.draw(w, h)
    return bitmap
}

internal fun paceChart(
    context: Context, samples: List<WidgetSample>, width: Int, height: Int, overview: Boolean
): Bitmap = chart(context, width, height, if (overview) minOf(3, samples.size) else 0) { w, h ->
    val slowest = samples.maxOfOrNull { it.ms } ?: return@chart
    val span = slowest - samples.minOf { it.ms }
    val line = Path()
    val end = w - 6f
    var y = 0f
    samples.forEachIndexed { index, sample ->
        val x = if (samples.size == 1) end else 6f + (end - 6f) * index / samples.lastIndex
        val ratio = if (span == 0) 0.5f else (slowest - sample.ms).toFloat() / span
        y = 6f + (1f - ratio) * (h - 12f)
        if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
    }
    val accent = context.getColor(R.color.karting_accent)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(0f, 0f, 0f, h, ColorUtils.setAlphaComponent(accent, 98),
        ColorUtils.setAlphaComponent(accent, 0), Shader.TileMode.CLAMP)
    if (samples.size > 1) drawPath(Path(line).apply { lineTo(end, h); lineTo(6f, h); close() }, paint)
    paint.shader = null
    paint.color = context.getColor(R.color.widget_accent_ink)
    paint.style = Paint.Style.STROKE
    paint.strokeJoin = Paint.Join.ROUND
    paint.strokeCap = Paint.Cap.ROUND
    paint.strokeWidth = 2.5f
    drawPath(line, paint)
    paint.style = Paint.Style.FILL
    drawCircle(end, y, 4f, paint)
}

internal fun spreadChart(
    context: Context, samples: List<WidgetSample>, width: Int, height: Int
): Bitmap = chart(context, width, height) { w, h ->
    val low = samples.minOfOrNull { it.ms } ?: return@chart
    val high = samples.maxOf { it.ms }
    val span = high - low
    val gap = minOf(4f, w / (samples.size * 3f))
    val bar = minOf(18f, h, (w + gap) / samples.size - gap)
    val start = (w + gap - samples.size * (bar + gap)) / 2f
    val shortest = maxOf(h * 0.18f, bar)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    samples.forEachIndexed { index, sample ->
        val ratio = if (span == 0) 1f else (high - sample.ms).toFloat() / span
        val left = start + (bar + gap) * index
        paint.color = context.getColor(when (sample.ms) {
            low -> R.color.widget_faster
            high -> R.color.widget_slower
            else -> R.color.karting_accent
        })
        drawRoundRect(left, (1f - ratio) * (h - shortest), left + bar, h, bar / 2f, bar / 2f, paint)
    }
}
