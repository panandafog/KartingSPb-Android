package com.panandafog.karting

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class EngineerPreviewTest {
    @Test fun samplesNeverSubstituteAnotherVoice() {
        for ((language, recording) in listOf(
            "ru" to "GigaEdge-ru-1", "ru" to "GigaEdge-ru-2",
            "en" to "Kokoro-en-1", "en" to "Kokoro-en-2"
        )) {
            assertEquals(listOf(recording), engineerVoiceCandidates(language, recording, sample = true))
            assertEquals(listOf(recording, "system"), engineerVoiceCandidates(language, recording, sample = false))
        }
        assertEquals(listOf("GigaEdge-ru-2"), engineerVoiceCandidates("ru", "", sample = true))
        for (voice in listOf("system", "missing-device-voice")) {
            assertEquals(listOf(voice), engineerVoiceCandidates("en", voice, sample = true))
            assertEquals(listOf(voice, "Kokoro-en-1"), engineerVoiceCandidates("en", voice, sample = false))
        }
    }

    @Test fun previewWorksWithoutHeadphonesAndDoesNotRelaxTheLiveRoute() {
        val app = RuntimeEnvironment.getApplication()
        val live = RaceSpeech(app)
        val preview = RaceSpeech(app)
        try {
            val voice = VoiceOptions("ru", "GigaEdge-ru-1")
            live.prepare(true, voice, "specific-headset")
            assertEquals(R.string.radio_headset, live.status)
            preview.prepareSample(voice)
            assertEquals(R.string.radio_ready, preview.status)
            live.refresh()
            assertEquals(R.string.radio_headset, live.status)
        } finally {
            preview.close()
            live.close()
        }
    }
}
