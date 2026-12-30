package com.panandafog.karting

import org.junit.Test
import kotlinx.coroutines.runBlocking
import java.io.File

class EngineerBankTest {
    @Test fun assemblesEachDistinctClipOnceAndPreservesPauses() = runBlocking {
        val index = EngineerBank.parseIndex("""{"третье место":[1,2],"тридцать две":[5,1],"и":[7,1],"восемь":[9,2]}""")
        val voice = EngineerBank(index) { regions ->
            check(regions == regions.distinct())
            regions.map { clip -> ShortArray(clip.length) { (clip.start + it).toShort() } }
        }
        val sound = checkNotNull(voice.assemble("Третье место. Тридцать две и восемь."))
        check(sound.filter { it.toInt() != 0 } == listOf<Short>(1, 2, 5, 7, 9, 10))
        check(sound.size == 6 + 3312 + 431 + 431)
        check(sound[2 + 3312].toInt() == 5)
        check(voice.assemble("Третье место. Пропущен фрагмент.") == null)
        check(voice.assemble("") == null)
        check(voice.assemble("Восемь восемь.")?.size == 435)
    }

    @Test fun fullDetailedCallFitsEveryRecordingWithoutSystemFallback() = runBlocking {
        val options = RadioOptions(delta = true, bestDelta = true, ahead = true, behind = true, positionChange = true,
            speech = VoiceOptions(style = RussianStyle.DETAILED, precision = TimePrecision.THOUSANDTHS))
        val driver = LiveRow("test", position = 12, last = 46_376, best = 33_122)
        val cue = RadioCue(false, false, 59_630, 2, oldPosition = 1, ahead = 13_254, behind = 13_254)
        for ((language, bank) in listOf("ru" to "GigaEdge-ru", "en" to "Kokoro-en")) {
            val text = EngineerPhrases(options, russian = language == "ru").message(driver, cue)
            for (voice in 1..2) {
                val file = File("src/main/assets/engineer/$bank-$voice.json")
                val index = EngineerBank.parseIndex(file.readText())
                // Use real clip lengths, without starting an Android AAC decoder on the host.
                val recording = EngineerBank(index) { clips -> clips.map { ShortArray(it.length) } }
                val pcm = checkNotNull(recording.assemble(text)) { "$file cannot assemble $text" }
                if (bank == "GigaEdge-ru" && voice == 1) check(pcm.size > 30 * EngineerBank.SAMPLE_RATE)
            }
        }
    }

    @Test fun rejectsOversizedCallsBeforeReadingAudio() = runBlocking {
        val voice = EngineerBank(mapOf("word" to EngineerBank.Region(0, 5 * EngineerBank.SAMPLE_RATE))) {
            error("Must check the buffer size before decoding")
        }
        // Twelve five-second clips plus the pauses between them exceed a minute.
        check(voice.assemble("word ".repeat(12)) == null)
    }

    @Test fun longestGroupsAndPunctuationMatchTheIosVoice() {
        val english = "Waiting for you to appear on the timing board"
        val words = setOf("третье", "третье место", "тридцать две", "восемьдесят", "восемьдесят пять", english, "2", "3")
        val russian = EngineerBank.fragments("Третье место. Тридцать две, восемьдесят пять.", words)
        check(russian == listOf(EngineerBank.Fragment("третье место", 0), EngineerBank.Fragment("тридцать две", 3312),
            EngineerBank.Fragment("восемьдесят пять", 1008)))
        check(EngineerBank.fragments("$english.", words) == listOf(EngineerBank.Fragment(english, 0)))
        check(EngineerBank.fragments("23", words) == listOf(EngineerBank.Fragment("2", 0), EngineerBank.Fragment("3", 1080)))
        check(EngineerBank.fragments("239", words) == null)
    }

    @Test fun rejectsOverlappingAndOutOfBoundsRegions() {
        for (bad in listOf("{}", """{"a":[1,2],"b":[2,1]}""", """{"a":[-1,2]}""", """{"a":[0,0]}""",
            """{"a":[2147483648,1]}""", """{"a":[0,120001]}""")) {
            check(runCatching { EngineerBank.parseIndex(bad) }.isFailure)
        }
    }

    @Test fun russianIndexesCoverBothBanksAndPreserveAudioFrameOffsets() {
        fun index(number: Int): Map<String, EngineerBank.Region> {
            val root = File("src/main/assets/engineer")
            check(root.resolve("GigaEdge-ru-$number.m4a").length() > 0)
            return EngineerBank.parseIndex(root.resolve("GigaEdge-ru-$number.json").readText())
        }
        val female = index(1)
        val male = index(2)
        check(female.keys == male.keys && female.size == 400)
        // Audio frames in each file's MP4 edit list, excluding priming and end padding.
        check(female.values.maxOf { it.start + it.length } + 3072 == 10_324_358)
        check(male.values.maxOf { it.start + it.length } + 3072 == 9_410_480)
    }
}
