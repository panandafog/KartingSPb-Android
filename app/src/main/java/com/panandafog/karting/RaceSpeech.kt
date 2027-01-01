package com.panandafog.karting

import android.content.*
import android.media.*
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.*
import java.util.Locale
import kotlinx.coroutines.*

// A sample must demonstrate the selected voice. Only race announcements may
// switch between a recording and the phone's offline speech engine.
internal fun engineerVoiceCandidates(language: String, selected: String, sample: Boolean): List<String> {
    val recording = EngineerVoices.recording(language, selected)
    val primary = recording ?: selected
    if (sample) return listOf(primary)
    return listOf(primary, if (recording == null) EngineerVoices.defaultId(language) else "system")
}

internal class RaceSpeech(private val context: android.app.Application) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener({ change ->
            engineerAudio { "Focus changed code=$change" }
            if (change < 0) stop("focus lost")
        }, main).build()
    private val output = EngineerOutput(audio, attributes)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false
    private var tts: TextToSpeech? = null
    private var connection: CompletableDeferred<Boolean>? = null
    private var headphones = true
    private var preview = false
    private var trusted: String? = null
    private var current by mutableStateOf<String?>(null)
    private var serial = 0L
    private var locale = Locale.US
    private var settings = VoiceOptions()
    private var playback: Job? = null
    private var catalog: Job? = null
    private var recording: Deferred<EngineerBank?>? = null
    private var loadedId: String? = null
    private var hasFocus = false
    private var playbackStart: Long? = null
    var voices by mutableStateOf(emptyList<Pair<String, String>>())
        private set
    var bluetooth by mutableStateOf<EngineerHeadset?>(null)
        private set
    var fallback by mutableStateOf(false)
        private set
    val busy get() = current != null
    var status by mutableIntStateOf(R.string.radio_starting)
        private set

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) {
            if (started && addedDevices.any { it.isSink }) engineerAudio { "Output added" }
            refresh()
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            if (started) engineerAudio { "Device removed output=${removedDevices.any { it.isSink }}" }
            if (headphones) stop("device removed")
            refresh()
        }
    }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            engineerAudio { "Output becoming noisy" }
            if (headphones) stop("noisy")
        }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String) {
            main.post {
                if (id != current) return@post
                if (!allowed()) return@post stop("route changed")
                if (EngineerLog.sink != null) playbackStart = SystemClock.elapsedRealtime()
                engineerAudio { "TTS started sample=$preview fallback=$fallback" }
            }
        }
        override fun onDone(id: String) = complete(id, "done")
        @Deprecated("Android TTS callback")
        override fun onError(id: String) = complete(id, "error", true)
        override fun onError(id: String, errorCode: Int) = complete(id, "error code=$errorCode", true)
        override fun onStop(id: String, interrupted: Boolean) = complete(id, "stop interrupted=$interrupted")
    }

    private fun duration() = playbackStart?.let { "${SystemClock.elapsedRealtime() - it}ms" } ?: "not-started"

    private fun complete(id: String, result: String, error: Boolean = false) {
        main.post {
            if (current == id) {
                engineerAudio { "TTS $result elapsed=${duration()}" }
                release()
                if (error) status = R.string.radio_error
            }
        }
    }

    private fun allowed() = !headphones || headphonesConnected(trusted)

    fun headphonesConnected(binding: String? = trusted) = output.headphonesConnected(binding)

    fun prepareSample(voice: VoiceOptions) {
        prepare(false, voice, sample = true)
    }

    fun prepare(onlyHeadphones: Boolean, voice: VoiceOptions = VoiceOptions(), binding: String? = null,
                sample: Boolean = false) {
        val requested = voice.locale(context.resources.configuration.locales[0])
        val id = EngineerVoices.recording(requested.language, voice.voice)
        val changed = !started || voice != settings || locale != requested || preview != sample
        if (headphones != onlyHeadphones || trusted != binding || changed) {
            stop("settings")
            engineerAudio {
                val type = if (id == null) "tts" else "recording"
                "Prepare $type language=${requested.language} sample=$sample speed=${voice.speed} headphones=$onlyHeadphones pinned=${binding != null}"
            }
        }
        headphones = onlyHeadphones
        preview = sample
        trusted = binding
        settings = voice
        locale = requested
        // Device registration may report the initial route immediately. Do not overwrite that status.
        if (changed) {
            fallback = false
            status = R.string.radio_ready
            voices = emptyList()
            catalog?.cancel()
            if (loadedId != id) clearRecording()
        }
        if (!started) {
            started = true
            audio.registerAudioDeviceCallback(devices, main)
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(noisy, filter, Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(noisy, filter)
        }
        // Load the small index in advance. Audio is decoded only for the spoken words.
        if (id != null && !sample) recording(id)
        if (sample || id == null && changed) {
            catalog?.cancel()
            catalog = scope.launch {
                val engine = systemEngine()
                val available = engine?.let { installed(it) }.orEmpty()
                voices = available.map { it.name to (it.locale.displayName + " · " + it.name) }
                if (id == null) fallback = when (voice.voice) {
                    "system" -> available.isEmpty()
                    else -> available.none { it.name == voice.voice }
                }
            }
        }
        refresh()
    }

    private fun recording(id: String): Deferred<EngineerBank?> {
        if (id == loadedId) recording?.let { return it }
        clearRecording()
        loadedId = id
        return scope.async {
            try {
                EngineerBank.load(context, id).also { engineerAudio { "Recording index ready" } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                engineerAudio { "Recording index unavailable" }
                null // The system engine is still usable if this device cannot decode AAC.
            }
        }.also { recording = it }
    }

    private fun clearRecording() {
        recording?.cancel()
        recording = null
        loadedId = null
    }

    private suspend fun systemEngine(): TextToSpeech? {
        val ready = connection ?: CompletableDeferred<Boolean>().also { result ->
            connection = result
            engineerAudio { "TTS loading" }
            try {
                tts = TextToSpeech(context) { code ->
                    main.post {
                        if (connection !== result) return@post
                        val engine = tts
                        val initialized = code == TextToSpeech.SUCCESS && engine != null && runCatching {
                            engine.setAudioAttributes(attributes) == TextToSpeech.SUCCESS &&
                                engine.setOnUtteranceProgressListener(listener) == TextToSpeech.SUCCESS
                        }.getOrDefault(false)
                        engineerAudio { "TTS initialized=$initialized code=$code" }
                        result.complete(initialized)
                    }
                }
            } catch (_: RuntimeException) {
                engineerAudio { "TTS initialization failed" }
                result.complete(false)
            }
        }
        if (withTimeoutOrNull(4000) { ready.await() } == true) return tts
        // A failed initialization must not disable the system voices until the
        // settings sheet (or an entire race) is closed.
        if (connection === ready) {
            if (!ready.isCompleted) engineerAudio { "TTS initialization timed out" }
            connection = null
            tts?.shutdown()
            tts = null
        }
        return null
    }

    private suspend fun installed(engine: TextToSpeech) = withContext(Dispatchers.IO) {
        EngineerVoices.installed(runCatching { engine.voices }.getOrNull().orEmpty(), locale)
    }

    private suspend fun systemVoice(selected: String): TextToSpeech? {
        val engine = systemEngine() ?: return null
        val available = installed(engine)
        val choice = if (selected == "system") {
            val default = runCatching { engine.defaultVoice?.name }.getOrNull()
            available.firstOrNull { it.name == default } ?: available.firstOrNull()
        } else available.firstOrNull { it.name == selected }
        if (choice == null) {
            engineerAudio { "TTS voice missing offlineCount=${available.size}" }
            return null
        }
        return engine.takeIf {
            runCatching {
                engine.setVoice(choice) == TextToSpeech.SUCCESS &&
                    (!preview || selected == "system" || engine.voice?.name == choice.name) &&
                    engine.setSpeechRate(settings.speed / 100f) == TextToSpeech.SUCCESS
            }.getOrDefault(false)
        }.also { if (it == null) engineerAudio { "TTS voice or speed rejected" } }
    }

    fun refresh() {
        if (!started) return
        bluetooth = output.currentBluetooth()
        if (!allowed()) {
            stop("route changed")
            blocked()
        } else if (status == R.string.radio_headset) {
            engineerAudio { "Headphones ready" }
            status = R.string.radio_ready
        }
    }

    // Called on every refresh while disconnected. Keep the start of the outage.
    private fun blocked() {
        if (status != R.string.radio_headset) {
            engineerAudio { "Headphones required pinned=${trusted != null}" }
            status = R.string.radio_headset
        }
    }

    fun speak(text: String) {
        if (!started || text.isBlank()) return
        stop("replaced")
        if (!allowed()) return blocked()
        val id = (++serial).toString()
        current = id
        status = R.string.radio_starting
        playback = scope.launch {
            var handedToSystem = false
            try {
                var engine: TextToSpeech? = null
                var pcm: ShortArray? = null
                val candidates = engineerVoiceCandidates(locale.language, settings.voice, preview)
                for (candidate in candidates) {
                    val bankId = EngineerVoices.recording(locale.language, candidate)
                    if (bankId == null) {
                        engine = systemVoice(candidate)
                    } else {
                        val bank = recording(bankId).await()
                        pcm = try {
                            bank?.assemble(text)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            engineerAudio { "Recording decode failed" }
                            null
                        }
                    }
                    if (engine != null || pcm != null) {
                        fallback = candidate != candidates.first()
                        if (fallback) engineerAudio { "Using fallback voice tts=${engine != null}" }
                        break
                    }
                    if (bankId != null) engineerAudio { "Recording unavailable for phrase" }
                }
                if (engine == null && pcm == null) {
                    engineerAudio { "Speech unavailable sample=$preview" }
                    status = R.string.radio_unavailable
                    return@launch
                }
                if (!allowed()) return@launch blocked()
                hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (!hasFocus) {
                    engineerAudio { "Focus denied" }
                    status = R.string.radio_error
                    return@launch
                }
                status = R.string.radio_ready
                if (pcm != null) {
                    if (EngineerLog.sink != null) playbackStart = SystemClock.elapsedRealtime()
                    if (playRecording(attributes, pcm, settings.speed, ::allowed)) {
                        engineerAudio { "Recording done elapsed=${duration()}" }
                    } else {
                        status = if (allowed()) R.string.radio_error else R.string.radio_headset
                    }
                } else {
                    handedToSystem = engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
                    engineerAudio { "TTS queued=$handedToSystem" }
                    if (!handedToSystem) status = R.string.radio_error
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                engineerAudio { "Playback failed focus=$hasFocus elapsed=${duration()}" }
                if (current == id) status = R.string.radio_error
            } finally {
                if (!handedToSystem && current == id) release()
            }
        }
    }

    private fun release() {
        playbackStart = null
        current = null
        if (hasFocus) audio.abandonAudioFocusRequest(focus)
        hasFocus = false
    }

    fun stop() = stop("requested")

    private fun stop(reason: String) {
        if (busy) engineerAudio { "Speech stopped reason=$reason elapsed=${duration()}" }
        playback?.cancel()
        playback = null
        if (current != null) tts?.stop()
        release()
        if (status == R.string.radio_starting) status = R.string.radio_ready
    }

    fun close() {
        stop("closed")
        catalog?.cancel()
        catalog = null
        clearRecording()
        if (started) {
            started = false
            audio.unregisterAudioDeviceCallback(devices)
            context.unregisterReceiver(noisy)
        }
        connection?.cancel()
        connection = null
        tts?.shutdown()
        tts = null
        voices = emptyList()
        fallback = false
        bluetooth = null
    }
}
