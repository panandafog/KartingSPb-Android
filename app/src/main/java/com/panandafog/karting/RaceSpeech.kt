package com.panandafog.karting

import android.content.*
import android.media.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.*
import java.util.Locale

internal class RaceSpeech(private val context: android.app.Application) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener({ if (it < 0) stop() }, main).build()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var headphones = true
    private var current: String? = null
    private var serial = 0L
    private var locale: Locale? = null
    private var pending: String? = null
    var status by mutableIntStateOf(R.string.radio_starting)
        private set

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            if (headphones) stop()
            refresh()
        }
    }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (headphones) stop()
        }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String) { main.post { if (id == current && !allowed()) stop() } }
        override fun onDone(id: String) = complete(id, false)
        @Deprecated("Android TTS callback")
        override fun onError(id: String) = complete(id, true)
        override fun onStop(id: String, interrupted: Boolean) = complete(id, false)
    }

    private fun complete(id: String, error: Boolean) {
        main.post {
            if (current == id) {
                release()
                if (error) status = R.string.radio_error
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun allowed(): Boolean {
        if (!headphones) return true
        fun supported(device: AudioDeviceInfo) = when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET -> true
            else -> false
        }
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                val outputs = audio.getAudioDevicesForAttributes(attributes)
                outputs.isNotEmpty() && outputs.all(::supported)
            } else {
                audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                    supported(it) && (it.type != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || audio.isBluetoothA2dpOn)
                }
            }
        } catch (_: SecurityException) { false }
    }

    fun prepare(onlyHeadphones: Boolean) {
        if (headphones != onlyHeadphones) stop()
        headphones = onlyHeadphones
        val language = context.resources.configuration.locales[0].language
        val requested = if (language == "ru") Locale.forLanguageTag("ru-RU") else Locale.US
        if (tts != null && locale == requested) {
            refresh()
            return
        }
        close()
        locale = requested
        status = R.string.radio_starting
        audio.registerAudioDeviceCallback(devices, main)
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(noisy, filter, Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(noisy, filter)
        val generation = ++serial
        tts = TextToSpeech(context) { result ->
            main.post {
                val engine = tts ?: return@post
                if (generation != serial) return@post
                ready = result == TextToSpeech.SUCCESS && engine.setLanguage(requested) >= 0 &&
                    engine.setAudioAttributes(attributes) == TextToSpeech.SUCCESS
                if (ready) {
                    engine.setOnUtteranceProgressListener(listener)
                    refresh()
                    pending?.let { speak(it) }
                } else status = R.string.radio_unavailable
                pending = null
            }
        }
    }

    fun refresh() {
        if (tts == null || !ready) return
        if (!allowed()) {
            stop()
            status = R.string.radio_headset
        } else if (status != R.string.radio_error) status = R.string.radio_ready
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        if (!ready) {
            if (status == R.string.radio_starting) pending = text
            return
        }
        stop()
        if (!allowed()) { status = R.string.radio_headset; return }
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status = R.string.radio_error
            return
        }
        status = R.string.radio_ready
        val id = (++serial).toString()
        current = id
        if (!allowed() || tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            release()
            status = R.string.radio_error
        }
    }

    private fun release() {
        if (current == null) return
        current = null
        audio.abandonAudioFocusRequest(focus)
    }

    fun stop() {
        pending = null
        if (current != null) tts?.stop()
        release()
    }

    fun close() {
        stop()
        if (tts != null) {
            audio.unregisterAudioDeviceCallback(devices)
            context.unregisterReceiver(noisy)
            tts?.shutdown()
        }
        serial++
        ready = false
        tts = null
    }
}
