package com.panandafog.karting

import kotlin.math.abs

internal enum class RussianStyle { DECIMAL, CONCISE, TIME_FIRST, TEAM, DETAILED }
internal enum class TimePrecision(val milliseconds: Int) { SECONDS(1000), TENTHS(100), HUNDREDTHS(10), THOUSANDTHS(1) }
internal enum class TimeRounding { NEAREST, DOWN, UP }

// Round the raw duration once. A difference smaller than one spoken unit may disappear.
private data class SpokenTime(val seconds: Int, val fraction: Int, val scale: Int) {
    fun english(): String {
        if (scale == 1) return seconds.toString()
        val digits = (scale + fraction).toString().drop(1).toList().joinToString(" ")
        return "$seconds point $digits"
    }
}

private fun VoiceOptions.rounded(milliseconds: Int): SpokenTime? {
    if (milliseconds <= 0) return null
    val step = precision.milliseconds
    val remainder = milliseconds % step
    val increase = when (rounding) {
        TimeRounding.NEAREST -> remainder * 2 >= step
        TimeRounding.DOWN -> false
        TimeRounding.UP -> remainder > 0
    }
    val units = milliseconds / step + if (increase) 1 else 0
    if (units == 0) return null
    val scale = 1000 / step
    return SpokenTime(units / scale, units % scale, scale)
}

// These words are also the clip keys for both Russian voice banks. They follow
// the engineer's language, even when the app UI uses a different locale.
internal class EngineerPhrases(val options: RadioOptions, val russian: Boolean) {
    private val speech = options.speech
    private val ru = if (russian) RussianSpeech(speech.style) else null
    private val team = russian && speech.style == RussianStyle.TEAM

    val waiting get() = if (team) "Ждём старта" else phrase("Жду ваш заезд", "Waiting for your race")
    val listening get() = phrase("Жду появления на табло", "Waiting for you to appear on the timing board")
    val disconnected get() = phrase("Нет связи с табло", "Timing board disconnected")
    val introduction get() = phrase("Гоночный инженер на связи", "Race engineer online")
    val yellow get() = phrase("На круге был жёлтый флаг", "Yellow flag on a completed lap")

    val sample: String get() {
        // Match the iOS example and use the exact same formatter as a live lap.
        val driver = LiveRow("sample", position = 3, last = 32_845, best = 32_610)
        val cue = RadioCue(false, false, 33_070, null)
        return message(driver, cue).ifEmpty { message(driver, cue.copy(finish = true)) }
    }

    private fun phrase(russianText: String, english: String) = if (russian) russianText else english

    private fun lap(milliseconds: Int?, best: Boolean = false): String? {
        val time = milliseconds?.let(speech::rounded) ?: return null
        return ru?.lap(time, best) ?: time.english()
    }

    private fun interval(milliseconds: Int?): String? {
        val time = milliseconds?.let(speech::rounded) ?: return null
        return ru?.duration(time) ?: time.english()
    }

    private fun comparison(change: Int): String? {
        val time = speech.rounded(abs(change)) ?: return null
        val faster = change < 0
        return ru?.comparison(time, faster) ?: (if (faster) "Faster by " else "Slower by ") + time.english()
    }

    fun message(driver: LiveRow, cue: RadioCue): String {
        val place = driver.position?.takeIf { it > 0 }
        val position = if (options.position && place != null) {
            ru?.position(place, cue.finish) ?: "Position $place"
        } else null
        val parts = mutableListOf<String>()
        if (cue.finish) {
            parts += phrase("Финиш", "Finish")
            if (position != null) parts += position
            if (options.time) lap(driver.best, best = true)?.let {
                parts += phrase("Лучший круг", "Best lap") + " " + it
            }
        } else {
            val placement = mutableListOf<String>()
            if (position != null) placement += position
            val previousPlace = cue.oldPosition
            if (options.positionChange && previousPlace != null && previousPlace > 0 && place != null && previousPlace != place) {
                val change = previousPlace - place
                placement += ru?.movement(change) ?: (if (change > 0) "Plus " else "Minus ") + abs(change)
            }
            val timeFirst = russian && speech.style == RussianStyle.TIME_FIRST
            val record = if (team) "Наш лучший круг в заезде" else phrase("Личный рекорд заезда", "Personal best this session")
            if (!timeFirst) {
                parts += placement
                if (cue.record) parts += record
            }
            val last = driver.last
            if (last != null && last > 0) {
                if (options.time) lap(last)?.let { parts += it }
                val previous = cue.previous
                if (options.delta && previous != null && previous > 0) {
                    comparison(last - previous)?.let { parts += it }
                }
                val best = driver.best
                if (options.bestDelta && best != null && best > 0) {
                    interval(last - best)?.let { parts += phrase("До своего лучшего круга", "Off your best by") + " " + it }
                }
            }
            if (timeFirst) {
                if (cue.record) parts += record
                parts += placement
            }
            if (options.ahead) interval(cue.ahead)?.let { parts += phrase("До пилота впереди", "Gap ahead") + " " + it }
            if (options.behind) interval(cue.behind)?.let {
                parts += (if (team) "Наш отрыв" else phrase("Отрыв от следующего", "Gap behind")) + " " + it
            }
            when (cue.remaining) {
                1 -> parts += if (team) "Уходим на последний круг" else phrase("Последний круг", "Last lap")
                2 -> parts += phrase("Осталось два круга", "Two laps remaining")
            }
        }
        return parts.joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) + "." }
    }
}

private class RussianSpeech(private val style: RussianStyle) {
    private enum class Form { NUMBER, FEMININE, ACCUSATIVE }

    private companion object {
        val small = listOf(
            "ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять",
            "десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать",
            "шестнадцать", "семнадцать", "восемнадцать", "девятнадцать"
        )
        val tens = listOf("двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят", "семьдесят", "восемьдесят", "девяносто")
        val hundreds = listOf("сто", "двести", "триста", "четыреста", "пятьсот", "шестьсот", "семьсот", "восемьсот", "девятьсот")
        val places = listOf(
            "первое", "второе", "третье", "четвёртое", "пятое", "шестое", "седьмое", "восьмое", "девятое", "десятое",
            "одиннадцатое", "двенадцатое", "тринадцатое", "четырнадцатое", "пятнадцатое", "шестнадцатое",
            "семнадцатое", "восемнадцатое", "девятнадцатое", "двадцатое"
        )
    }

    private fun number(value: Int, form: Form = Form.NUMBER): String = when {
        value > 999 -> value.toString().toList().joinToString(" ") { small[it.digitToInt()] }
        value >= 100 -> hundreds[value / 100 - 1] + if (value % 100 == 0) "" else " " + number(value % 100, form)
        value >= 20 -> tens[value / 10 - 2] + if (value % 10 == 0) "" else " " + number(value % 10, form)
        value == 1 && form != Form.NUMBER -> if (form == Form.FEMININE) "одна" else "одну"
        value == 2 && form != Form.NUMBER -> "две"
        else -> small[value]
    }

    private fun noun(value: Int, one: String, few: String, many: String) = when {
        value % 100 in 11..14 -> many
        value % 10 == 1 -> one
        value % 10 in 2..4 -> few
        else -> many
    }

    private fun seconds(value: Int, form: Form, omitOne: Boolean = false): String {
        val unit = noun(value, if (form == Form.ACCUSATIVE) "секунду" else "секунда", "секунды", "секунд")
        return if (omitOne && value == 1) unit else number(value, form) + " " + unit
    }

    private fun fraction(value: Int, scale: Int, form: Form): String {
        val root = when (scale) {
            10 -> "десят"
            100 -> "сот"
            else -> "тысячн"
        }
        val suffix = noun(value, if (form == Form.ACCUSATIVE) "ую" else "ая", "ых", "ых")
        return number(value, form) + " " + root + suffix
    }

    fun position(place: Int, finish: Boolean): String {
        val ordinal = places.getOrNull(place - 1) ?: return "позиция " + number(place)
        if (style != RussianStyle.TEAM || finish) return "$ordinal место"
        return when (place) {
            1 -> "лидируем"
            3 -> "идём третьими"
            else -> "идём " + ordinal.dropLast(2) + "ыми"
        }
    }

    fun movement(change: Int): String {
        val count = abs(change)
        val action = when (style) {
            RussianStyle.TEAM -> if (change > 0) "отыграли" else "уступили"
            RussianStyle.DETAILED -> if (change > 0) "поднялись на" else "опустились на"
            else -> if (change > 0) "плюс" else "минус"
        }
        val signed = style != RussianStyle.TEAM && style != RussianStyle.DETAILED
        val amount = number(count, if (signed) Form.FEMININE else Form.ACCUSATIVE)
        return "$action $amount " + noun(count, if (signed) "позиция" else "позицию", "позиции", "позиций")
    }

    fun lap(time: SpokenTime, best: Boolean): String {
        val (whole, part, scale) = time
        val detailed = style == RussianStyle.DETAILED
        val form = if (detailed && !best) Form.ACCUSATIVE else Form.FEMININE
        val prefix = if (detailed && !best) "круг за " else ""
        if (scale == 1) return prefix + seconds(whole, form)
        if (style == RussianStyle.DECIMAL) {
            return number(whole, Form.FEMININE) + " " + noun(whole, "целая", "целых", "целых") +
                " " + fraction(part, scale, Form.FEMININE)
        }
        val short = if (style == RussianStyle.TEAM) Form.NUMBER else Form.FEMININE
        if (part == 0) {
            return if (detailed) prefix + "ровно " + seconds(whole, form) else number(whole, short) + " ровно"
        }
        if (style == RussianStyle.CONCISE && scale == 10) {
            return number(whole, Form.FEMININE) + " и " + number(part, Form.FEMININE)
        }
        // Keep 32.085 distinct from 32.85, even when the speaker omits units.
        if (detailed || scale == 10 || (scale == 1000 && part < 100) || whole == 0) {
            val tail = fraction(part, scale, form)
            if (whole == 0) return prefix + tail
            val head = if (scale == 10 && !detailed) number(whole, form) else seconds(whole, form)
            return prefix + head + " и " + tail
        }
        val tail = (if (part < 10) "ноль " else "") + number(part)
        return number(whole, short) + (if (style == RussianStyle.TEAM) " и " else ", ") + tail
    }

    fun duration(time: SpokenTime): String = duration(time, Form.FEMININE)

    private fun duration(time: SpokenTime, form: Form): String {
        var amount = time.fraction
        var scale = time.scale
        if (amount == 0) return seconds(time.seconds, form, omitOne = true)
        while (amount % 10 == 0) {
            amount /= 10
            scale /= 10
        }
        if (scale == 10 && amount == 5) {
            if (time.seconds == 0) return "полсекунды"
            if (time.seconds == 1) return "полторы секунды"
        }
        val tail = fraction(amount, scale, form)
        return if (time.seconds == 0) tail else seconds(time.seconds, form, omitOne = true) + " и " + tail
    }

    fun comparison(time: SpokenTime, faster: Boolean): String {
        val difference = duration(time, if (style == RussianStyle.TIME_FIRST) Form.FEMININE else Form.ACCUSATIVE)
        return when (style) {
            RussianStyle.DECIMAL, RussianStyle.CONCISE -> "на " + difference + if (faster) " быстрее" else " медленнее"
            RussianStyle.TIME_FIRST -> (if (faster) "минус " else "плюс ") + difference
            RussianStyle.TEAM -> (if (faster) "сняли " else "потеряли ") + difference
            RussianStyle.DETAILED -> (if (faster) "быстрее на " else "медленнее на ") + difference
        }
    }
}
