package com.panandafog.karting

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal object EngineerVoices {
    private val russian = listOf("GigaEdge-ru-2", "GigaEdge-ru-1")
    private val english = listOf("Kokoro-en-1", "Kokoro-en-2")
    private fun ids(language: String) = if (language == "ru") russian else english
    fun defaultId(language: String) = ids(language).first()

    fun recording(language: String, selected: String): String? =
        selected.ifEmpty { defaultId(language) }.takeIf { it in ids(language) }

    fun installed(voices: Collection<Voice>, locale: Locale): List<Voice> = voices.filter {
        it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
    }.sortedWith(compareByDescending<Voice> { it.locale == locale }
        .thenByDescending { it.quality }.thenBy { it.name }).distinctBy { it.name }
}

// Use the same media route as Android speech. Never block the UI thread writing
// buffers. Cancelling an utterance immediately discards any unplayed samples.
internal suspend fun playRecording(
    attributes: AudioAttributes, samples: ShortArray, speed: Int, allowed: () -> Boolean
): Boolean {
    val rate = EngineerBank.SAMPLE_RATE
    val mono = AudioFormat.CHANNEL_OUT_MONO
    val encoding = AudioFormat.ENCODING_PCM_16BIT
    val minimum = AudioTrack.getMinBufferSize(rate, mono, encoding)
    if (minimum <= 0 || !allowed()) {
        engineerAudio { if (minimum <= 0) "PCM buffer error=$minimum" else "PCM route blocked" }
        return false
    }
    val track = AudioTrack.Builder().setAudioAttributes(attributes)
        .setAudioFormat(AudioFormat.Builder().setEncoding(encoding).setSampleRate(rate).setChannelMask(mono).build())
        .setBufferSizeInBytes(maxOf(minimum * 2, rate / 2))
        .setTransferMode(AudioTrack.MODE_STREAM).build()
    try {
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            engineerAudio { "PCM track initialization failed" }
            return false
        }
        if (speed != 100) {
            track.playbackParams = PlaybackParams().setSpeed(speed / 100f).setPitch(1f)
        }
        track.play()
        val expected = samples.size * 100_000L / rate / speed
        engineerAudio {
            val routeType = runCatching { track.routedDevice?.type }.getOrNull()
            "PCM started expected=${expected}ms routeType=${routeType ?: "unknown"}"
        }
        val completed = withTimeoutOrNull(2500L + expected) {
            var written = 0
            var tick = 0
            while (track.playbackHeadPosition < samples.size) {
                if (tick++ % 5 == 0 && !allowed()) {
                    engineerAudio { "PCM route changed" }
                    return@withTimeoutOrNull false
                }
                if (written < samples.size) {
                    val count = track.write(samples, written, samples.size - written, AudioTrack.WRITE_NON_BLOCKING)
                    if (count < 0) {
                        engineerAudio { "PCM write error=$count" }
                        return@withTimeoutOrNull false
                    }
                    written += count
                }
                delay(40)
            }
            true
        }
        if (completed == null) engineerAudio { "PCM playback timed out" }
        return completed == true
    } finally {
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
            track.flush()
        } finally {
            track.release()
        }
    }
}
