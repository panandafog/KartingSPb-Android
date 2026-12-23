package com.panandafog.karting

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

// Display strings use either s.SSS or m:ss.SSS. Keep absent/invalid results neutral.
internal fun displayedLap(value: String?): Int? {
    val text = value?.replace(',', '.') ?: return null
    val minutes = text.substringBefore(':', "0").toIntOrNull()?.takeIf { it in 0..999 } ?: return null
    val part = text.substringAfter(':')
    val seconds = part.substringBefore('.').toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    val fraction = part.substringAfter('.', "")
    if (fraction.length !in 1..3 || !fraction.all(Char::isDigit)) return null
    return ((minutes * 60 + seconds) * 1000 + fraction.padEnd(3, '0').toInt()).takeIf { it > 0 }
}

internal class PaceColors(times: List<Int>) {
    private val fast = times.minOrNull() ?: 0
    private val slow = times.maxOrNull() ?: 0

    operator fun get(time: Int?): Color {
        if (time == null || fast == slow || time !in fast..slow) return Color.Unspecified
        val ratio = (time - fast).toFloat() / (slow - fast)
        val middle = Color(0xFFFFDB7A)
        return if (ratio < .5f) lerp(Color(0xFF75E3AA), middle, ratio * 2)
            else lerp(middle, Color(0xFFFF8886), ratio * 2 - 1)
    }

    operator fun get(time: String?) = get(displayedLap(time))
}
