package com.panandafog.karting

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class EngineerPhrasesTest {
    private val driver = LiveRow("test", position = 3, last = 32_850, best = 32_610)
    private val lap = RadioCue(false, false, 33_060, null)
    private val finish = lap.copy(finish = true)

    @Test fun previewUsesTheSamePrecisionAndStyleAsLiveCalls() {
        val defaults = EngineerPhrases(RadioOptions(), russian = true)
        assertEquals("Третье место. Тридцать две и восемь.", defaults.sample)
        assertEquals("Третье место. Тридцать две и девять.", defaults.message(driver, lap))
        val hundredths = VoiceOptions(precision = TimePrecision.HUNDREDTHS)
        val precise = EngineerPhrases(RadioOptions(speech = hundredths), russian = true)
        assertEquals("Третье место. Тридцать две, восемьдесят пять.", precise.sample)
        assertEquals(precise.sample, precise.message(driver, lap))
        assertEquals("Финиш. Третье место. Лучший круг тридцать одна, двадцать два.",
            precise.message(driver.copy(best = 31_220), finish))
    }

    @Test fun fiveRussianStylesAndEnglishMatchTheIosExamples() {
        val expected = mapOf(
            RussianStyle.DECIMAL to "Третье место. Тридцать две целых восемьдесят пять сотых. На двадцать одну сотую быстрее.",
            RussianStyle.CONCISE to "Третье место. Тридцать две, восемьдесят пять. На двадцать одну сотую быстрее.",
            RussianStyle.TIME_FIRST to "Тридцать две, восемьдесят пять. Минус двадцать одна сотая. Третье место.",
            RussianStyle.TEAM to "Идём третьими. Тридцать два и восемьдесят пять. Сняли двадцать одну сотую.",
            RussianStyle.DETAILED to "Третье место. Круг за тридцать две секунды и восемьдесят пять сотых. Быстрее на двадцать одну сотую."
        )
        for (style in RussianStyle.entries) {
            val options = RadioOptions(delta = true, speech = VoiceOptions(style = style, precision = TimePrecision.HUNDREDTHS))
            assertEquals(expected.getValue(style), EngineerPhrases(options, russian = true).message(driver, lap))
            val english = EngineerPhrases(options, russian = false)
            assertEquals("Position 3. 32 point 8 5. Faster by 0 point 2 1.", english.message(driver, lap))
            assertEquals("Finish. Position 3. Best lap 32 point 6 1.", english.message(driver, finish))
        }
    }

    @Test fun roundingIsAppliedOnceToEachRawTimeAndDifference() {
        fun speak(ms: Int, rounding: TimeRounding, previous: Int? = null): String {
            val options = RadioOptions(position = false, delta = true,
                speech = VoiceOptions(precision = TimePrecision.HUNDREDTHS, rounding = rounding))
            return EngineerPhrases(options, russian = false).message(driver.copy(last = ms), lap.copy(previous = previous))
        }
        assertEquals("32 point 8 4.", speak(32_845, TimeRounding.DOWN))
        assertEquals("32 point 8 5.", speak(32_845, TimeRounding.NEAREST, 32_844))
        assertEquals("32 point 8 5. Faster by 0 point 0 1.", speak(32_845, TimeRounding.NEAREST, 32_850))
        assertEquals("32 point 8 5.", speak(32_850, TimeRounding.UP))
        assertEquals("32 point 8 5. Slower by 0 point 0 1.", speak(32_841, TimeRounding.UP, 32_840))
        assertEquals("60 point 0 0.", speak(59_999, TimeRounding.NEAREST))
    }

    @Test fun differencesRoundedToZeroRemainSilentInBothLanguages() {
        val options = RadioOptions(time = false, position = false, delta = true, bestDelta = true, ahead = true, behind = true)
        for (russian in listOf(true, false)) for (precision in TimePrecision.entries) for (rounding in TimeRounding.entries) {
            val phrases = EngineerPhrases(options.copy(speech = VoiceOptions(precision = precision, rounding = rounding)), russian)
            // Go as close as possible to the first non-zero announcement at this precision.
            val threshold = when (rounding) {
                TimeRounding.NEAREST -> (precision.milliseconds + 1) / 2
                TimeRounding.DOWN -> precision.milliseconds
                TimeRounding.UP -> 1
            }
            val small = threshold - 1
            val row = driver.copy(last = 32_000, best = 32_000 - small)
            val cue = lap.copy(previous = 32_000 + small, ahead = small, behind = small)
            assertEquals("", phrases.message(row, cue))
            assertEquals("", phrases.message(row, cue.copy(previous = 32_000 - small)))
            check(phrases.message(row, cue.copy(previous = 32_000 + threshold)).isNotEmpty())
        }
    }

    @Test fun russianCasesAndLeadingZeroesAreUnambiguous() {
        val options = RadioOptions(position = false, speech = VoiceOptions(precision = TimePrecision.THOUSANDTHS))
        val brief = EngineerPhrases(options, russian = true)
        assertEquals("Тридцать две секунды и восемьдесят пять тысячных.", brief.message(driver.copy(last = 32_085), lap))
        assertEquals("Тридцать две, восемьсот пять.", brief.message(driver.copy(last = 32_805), lap))
        val detailed = EngineerPhrases(options.copy(speech = VoiceOptions(style = RussianStyle.DETAILED,
            precision = TimePrecision.HUNDREDTHS)), russian = true)
        val row = driver.copy(last = 21_010, best = 21_010)
        assertEquals("Круг за двадцать одну секунду и одну сотую.", detailed.message(row, lap))
        assertEquals("Финиш. Лучший круг двадцать одна секунда и одна сотая.", detailed.message(row, finish))
    }

    @Test fun missingOrInvalidValuesDoNotInventRaceFacts() {
        val options = RadioOptions(delta = true, positionChange = true, bestDelta = true, ahead = true, behind = true)
        val calls = EngineerPhrases(options, russian = true)
        val bad = driver.copy(last = 0, position = -1, best = null)
        assertEquals("", calls.message(bad, lap.copy(ahead = 0, behind = -1, oldPosition = 3)))
        assertEquals("Финиш.", calls.message(bad, finish))
        val cue = lap.copy(oldPosition = 4, ahead = 500, behind = 1500, remaining = 1, previous = null)
        val team = EngineerPhrases(options.copy(time = false, speech = VoiceOptions(style = RussianStyle.TEAM)), russian = true)
        assertEquals("Идём третьими. Отыграли одну позицию. До своего лучшего круга две десятых. " +
            "До пилота впереди полсекунды. Наш отрыв полторы секунды. Уходим на последний круг.", team.message(driver, cue))
        assertEquals("Финиш. Третье место.", team.message(driver, cue.copy(finish = true)))
    }

    @Test fun russianBanksCoverRaceCalls() = verifyBanks("GigaEdge-ru", russian = true)

    @Test fun englishBanksCoverRaceCalls() = verifyBanks("Kokoro-en", russian = false)

    private fun verifyBanks(bank: String, russian: Boolean) {
        val messages = buildSet {
            val team = EngineerPhrases(RadioOptions(speech = VoiceOptions(style = RussianStyle.TEAM)), russian)
            for (place in 1..21) {
                add(team.message(driver.copy(position = place), lap))
                add(team.message(driver.copy(position = place), finish))
            }
            for (style in RussianStyle.entries) for (precision in TimePrecision.entries) for (rounding in TimeRounding.entries) {
                val options = RadioOptions(delta = true, records = true, positionChange = true, ahead = true,
                    behind = true, bestDelta = true, yellow = true,
                    speech = VoiceOptions(style = style, precision = precision, rounding = rounding))
                val phrases = EngineerPhrases(options, russian)
                addAll(listOf(phrases.introduction, phrases.listening, phrases.waiting, phrases.disconnected, phrases.yellow, phrases.sample))
                val cue = lap.copy(previous = 32_005, remaining = 1, oldPosition = 12, ahead = 1_200, behind = 14_055)
                for ((place, ms) in listOf(1 to 21_001, 3 to 32_010, 11 to 42_100, 21 to 59_999, 24 to 101_905)) {
                    val row = driver.copy(position = place, last = ms, best = ms - 1500)
                    add(phrases.message(row, cue))
                    val record = phrases.message(row.copy(best = ms), lap.copy(record = true, previous = null, remaining = 2))
                    if (russian && style == RussianStyle.TIME_FIRST) check(!record.startsWith("Личный рекорд"))
                    add(record)
                    add(phrases.message(row, finish))
                }
            }
        }
        for (voice in 1..2) {
            val file = File("src/main/assets/engineer/$bank-$voice.json")
            check(File(file.parentFile, "$bank-$voice.m4a").length() > 0)
            val words = EngineerBank.parseIndex(file.readText()).keys
            for (text in messages) checkNotNull(EngineerBank.fragments(text, words)) { "$file cannot speak $text" }
        }
    }
}
