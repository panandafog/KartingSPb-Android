package com.panandafog.karting

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class EngineerBankDecodeTest {
    // Exercise the device's real AAC decoder and packaged assets without playing any audio.
    private fun decode(id: String, sample: String) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bank = EngineerBank.load(context, id)
        val pcm = checkNotNull(bank.assemble(sample))
        check(pcm.size > EngineerBank.SAMPLE_RATE / 2)
        check(pcm.count { abs(it.toInt()) > 100 } > 1000)
    }

    @Test fun russianFemale() = decode("GigaEdge-ru-1", "Третье место. Тридцать две и восемь.")
    @Test fun russianMale() = decode("GigaEdge-ru-2", "Третье место. Тридцать две и восемь.")
    @Test fun englishFirst() = decode("Kokoro-en-1", "Waiting for you to appear on the timing board.")
    @Test fun englishSecond() = decode("Kokoro-en-2", "Waiting for you to appear on the timing board.")
}
