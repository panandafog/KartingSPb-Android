package com.panandafog.karting

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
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
    context: Context, width: Int, height: Int, overviewRows: Int = -1,
    draw: Canvas.(Float, Float) -> Unit
): Bitmap {
    val overview = overviewRows >= 0
    val panelWidth = width.takeIf { it > 0 } ?: 329
    val panelHeight = height.takeIf { it > 0 } ?: if (overview) 345 else 155
    val w = (if (overview) panelWidth - 28f else (panelWidth - 38f) / 2f).coerceAtLeast(16f)
    val h = (if (overview) (panelHeight - 77f - 22f * overviewRows) / 2f else panelHeight - 64f).coerceAtLeast(16f)
    val metrics = context.resources.displayMetrics
    // Two orientations with two themes must fit in the host's shared image budget.
    val pixels = (metrics.widthPixels.toFloat() * metrics.heightPixels / 4).coerceIn(4096f, 128f * 1024f)
    val scale = minOf(metrics.density, 768f / maxOf(w, h), sqrt(pixels / (w * h)))
    val bitmap = createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
    val canvas = Canvas(bitmap)
    canvas.scale(bitmap.width / w, bitmap.height / h)
    canvas.draw(w, h)
    return bitmap
}

internal fun paceChart(
    context: Context, samples: List<WidgetSample>, width: Int, height: Int, overview: Boolean,
    rows: Int = minOf(recentWidgetRows(height), samples.size)
): Bitmap = chart(context, width, height, if (overview) rows else -1) { w, h ->
    val slowest = samples.maxOfOrNull { it.ms } ?: return@chart
    val fastest = samples.minOf { it.ms }
    val span = slowest - fastest
    val accent = context.getColor(R.color.karting_accent)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val labels = w >= 177f && h >= 38f && span != 0
    val fast = lapTime(fastest)
    val slow = lapTime(slowest)
    paint.textSize = 11f
    paint.isFakeBoldText = true
    val end = w - 6f - if (labels) maxOf(paint.measureText(fast), paint.measureText(slow)) + 9f else 0f
    fun x(index: Int) = if (samples.size == 1) end else 6f + (end - 6f) * index / samples.lastIndex
    fun y(ms: Double) = if (span == 0) h * 0.5f else 6f + (ms - fastest).toFloat() / span * (h - 12f)
    val line = Path()
    samples.forEachIndexed { index, sample ->
        val heightAt = y(sample.ms.toDouble())
        if (index == 0) line.moveTo(x(index), heightAt) else line.lineTo(x(index), heightAt)
    }
    paint.shader = LinearGradient(0f, 0f, 0f, h, ColorUtils.setAlphaComponent(accent, 98),
        ColorUtils.setAlphaComponent(accent, 0), Shader.TileMode.CLAMP)
    if (samples.size > 1) drawPath(Path(line).apply { lineTo(end, h); lineTo(6f, h); close() }, paint)
    paint.shader = null
    paint.style = Paint.Style.STROKE
    val ink = context.getColor(R.color.widget_accent_ink)
    if (samples.size > 1 && span > 0 && h >= 26f) {
        paint.color = ColorUtils.setAlphaComponent(context.getColor(R.color.widget_secondary), 165)
        paint.pathEffect = DashPathEffect(floatArrayOf(3f, 3f), 0f)
        paint.strokeWidth = 1.1f
        val meanY = y(samples.map { it.ms }.average())
        drawLine(4f, meanY, end + 2, meanY, paint)
        paint.pathEffect = null
    }
    paint.color = ink
    paint.strokeJoin = Paint.Join.ROUND
    paint.strokeCap = Paint.Cap.ROUND
    paint.strokeWidth = if (h < 28f) 1.75f else 2.5f
    drawPath(line, paint)
    paint.style = Paint.Style.FILL
    val green = context.getColor(R.color.widget_faster)
    val red = context.getColor(R.color.widget_slower)
    val lastFast = samples.indexOfLast { it.ms == fastest }
    val lastSlow = samples.indexOfLast { it.ms == slowest }
    for (index in setOf(lastSlow, lastFast, samples.lastIndex)) {
        val r = if (index == samples.lastIndex) 4f else 3.2f
        val rowY = y(samples[index].ms.toDouble())
        paint.color = context.getColor(R.color.widget_surface)
        drawCircle(x(index), rowY, r + 1.25f, paint)
        paint.color = when (index) {
            lastFast -> green
            lastSlow -> red
            else -> ink
        }
        drawCircle(x(index), rowY, r, paint)
    }
    if (labels) {
        paint.textAlign = Paint.Align.RIGHT
        paint.color = green
        drawText(fast, w - 1f, 11f, paint)
        paint.color = red
        drawText(slow, w - 1f, h - 2f, paint)
    }
}

internal fun spreadChart(
    context: Context, samples: List<WidgetSample>, width: Int, height: Int, fullWidth: Boolean = false
): Bitmap = chart(context, width, height, if (fullWidth) 0 else -1) { w, h ->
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
