package com.panandafog.karting

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class EngineerAudioJournalTest {
    @Test fun blockedHeadsetIsLoggedOnceWithoutSpeechOrIdentifiers() {
        val app = RuntimeEnvironment.getApplication()
        val speech = RaceSpeech(app)
        val journal = EngineerJournal(app)
        EngineerLog.sink = journal
        try {
            speech.prepare(true, VoiceOptions("ru", "private-voice"), "private-headset")
            repeat(30) {
                speech.refresh()
                speech.speak("private-message")
            }
            app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()
            val report = journal.report()
            check(speech.status == R.string.radio_headset && !speech.busy)
            check(report.lineSequence().count { "Headphones required" in it } == 1)
            check("Prepare tts" in report && "pinned=true" in report)
            check("Output becoming noisy" in report)
            check("volume=" in report && "muted=" in report && "screen=" in report && "idle=" in report)
            check("private-" !in report)
        } finally {
            EngineerLog.sink = null
            speech.close()
        }
    }
}
