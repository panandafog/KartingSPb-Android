package com.panandafog.karting

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.core.content.edit
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class EngineerVoicesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val ru = Locale.forLanguageTag("ru-RU")

    @Test fun defaultsAndExistingVoiceSurviveMigration() {
        val prefs = app.getSharedPreferences("radio", Context.MODE_PRIVATE)
        assertEquals(RadioOptions(), RadioOptions.read(app))
        prefs.edit {
            putString("voice", "installed-1")
            putString("language", "ru")
            putInt("speed", 115)
            putString("style", "unknown")
            putString("precision", "unknown")
            putString("rounding", "unknown")
            putBoolean("automaticStart", false)
        }
        val value = RadioOptions.read(app)
        assertEquals(RadioOptions(automaticStart = false, speech = VoiceOptions("ru", "installed-1", 115)), value)
        assertEquals("Третье место. Тридцать две и восемь.", value.phrases(app).sample)
    }

    @Test fun remembersEachLanguageAndNewPreferencesAcrossRestarts() {
        val initial = VoiceOptions("ru", "GigaEdge-ru-1", 115, RussianStyle.TEAM,
            TimePrecision.HUNDREDTHS, TimeRounding.UP)
        val english = initial.changeLanguage("en", ru).copy(voice = "installed-english")
        val settings = RadioOptions(speech = english, ahead = true, behind = true, positionChange = true,
            bestDelta = true, trustedBluetooth = "synthetic")
        settings.save(app)
        val read = RadioOptions.read(app)
        assertEquals(settings, read)
        assertEquals(initial.copy(otherVoice = "installed-english"), read.speech.changeLanguage("ru", ru))
        assertEquals(english, read.speech.changeLanguage("ru", ru).changeLanguage("en", ru))
        assertEquals(english.voice, read.speech.changeLanguage("", Locale.US).voice)
    }

    @Test fun whenFollowingSystemLanguageUseTheMatchingSavedVoice() {
        fun localized(locale: Locale) = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
            setLocale(locale)
        })
        val following = VoiceOptions(voice = "Kokoro-en-2", otherVoice = "GigaEdge-ru-1")
        RadioOptions(speech = following).save(localized(Locale.US))
        assertEquals("GigaEdge-ru-1", RadioOptions.read(localized(ru)).speech.voice)
        assertEquals(following, RadioOptions.read(localized(Locale.US)).speech)
    }

    @Test fun offlineCatalogKeepsInstalledVoicesForTheRightLanguageAndRegion() {
        fun voice(name: String, locale: Locale, network: Boolean = false, pending: Boolean = false) =
            Voice(name, locale, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, network,
                if (pending) setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) else emptySet())
        val catalog = listOf(voice("London", Locale.UK), voice("US", Locale.US), voice("RU", ru),
            voice("network", Locale.US, network = true), voice("pending", Locale.US, pending = true))
        assertEquals(listOf("US", "London"), EngineerVoices.installed(catalog, Locale.US).map { it.name })
        assertEquals(listOf("RU"), EngineerVoices.installed(catalog, ru).map { it.name })
        assertEquals("GigaEdge-ru-2", EngineerVoices.recording("ru", ""))
        assertEquals("Kokoro-en-1", EngineerVoices.recording("en", ""))
        check(EngineerVoices.recording("ru", "Kokoro-en-2") == null)
        check(EngineerVoices.recording("en", "system") == null)
    }
}
