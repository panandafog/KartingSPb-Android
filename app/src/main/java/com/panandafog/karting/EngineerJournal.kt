package com.panandafog.karting

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.edit
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Opt-in, local and bounded. Suppress repeated decisions, not repeated laps. */
internal class EngineerJournal(context: Context) : EngineerLogSink {
    private val prefs = context.getSharedPreferences(
        if (BuildConfig.DEBUG) "engineer-diagnostics" else "release-engineer-diagnostics", Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val entries = MutableStateFlow(prefs.getString("events", null)?.lineSequence()
        ?.filter(String::isNotBlank)?.toList()?.takeLast(CAPACITY).orEmpty())
    val events = entries.asStateFlow()
    private val decisions = mutableMapOf<String, String>()
    private var lastPacket = prefs.getLong("packet", 0)
    private var storedAt: Long? = null
    private var lastTick: Long? = null
    private var nextSample = 0L

    @Synchronized override fun resetMonitor() {
        lastTick = null
        nextSample = 0L
        decisions.clear()
    }

    @Synchronized override fun tick() {
        val now = SystemClock.elapsedRealtime()
        lastTick?.let { previous ->
            if (now - previous >= 10_000) event("Monitor gap=${now - previous}ms")
        }
        lastTick = now
        if (now >= nextSample) {
            nextSample = now + 15_000L
            decision("environment", "Device " + environment())
        }
    }

    @Synchronized override fun packet(received: Long, phase: BoxPhase?, rows: Int, disconnected: Boolean) {
        if (!disconnected) lastPacket = received
        val now = SystemClock.elapsedRealtime()
        if (!disconnected && (storedAt == null || now - checkNotNull(storedAt) >= 15_000)) {
            prefs.edit { putLong("packet", received) }
            storedAt = now
        }
        decision("feed", if (disconnected) "Timing disconnected" else "Timing phase=${phase ?: "unknown"} rows=$rows")
    }

    @Synchronized override fun decision(key: String, message: String) {
        if (decisions.put(key, message) != message) event(message)
    }

    @Synchronized override fun event(message: String) {
        val stamp = time.format(Instant.now())
        val line = "$stamp " + message.take(240).replace('\n', ' ').replace('\r', ' ')
        val next = (entries.value + line).takeLast(CAPACITY)
        entries.value = next
        prefs.edit {
            putString("events", next.joinToString("\n"))
            putLong("packet", lastPacket)
        }
    }

    private fun audioState(): String {
        // Older devices report all available outputs, including inactive ones.
        return try {
            val devices = if (Build.VERSION.SDK_INT >= 33) audio.getAudioDevicesForAttributes(attributes)
                else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).asList()
            val types = devices.map { output(it.type) }.distinct().joinToString(",").ifEmpty { "none" }
            val volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val route = if (Build.VERSION.SDK_INT >= 33) "route" else "available"
            "$route=$types volume=$volume/$max muted=${audio.isStreamMute(AudioManager.STREAM_MUSIC)} mode=${audio.mode}"
        } catch (_: RuntimeException) { "route=unknown" }
    }

    override fun audio(message: String) {
        event("Audio $message ${if (RaceAssistant.visible) "foreground" else "background"} ${audioState()}")
    }

    // No audio focus request or sound is needed to diagnose output and idle restrictions.
    fun environment(): String {
        val state = try {
            "screen=${power.isInteractive} save=${power.isPowerSaveMode} idle=${power.isDeviceIdleMode}"
        } catch (_: RuntimeException) { "power=unknown" }
        return "${audioState()} $state"
    }

    @Synchronized fun clear() {
        resetMonitor()
        entries.value = emptyList()
        storedAt = null
        lastPacket = 0
        prefs.edit { clear() }
    }

    @Synchronized fun report(): String = buildString {
        appendLine("Race engineer · UTC · Android ${Build.VERSION.SDK_INT} · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Last timing packet: " + if (lastPacket > 0) time.format(Instant.ofEpochMilli(lastPacket)) else "none")
        appendLine("Current: " + environment())
        append(entries.value.joinToString("\n"))
    }

    companion object {
        const val CAPACITY = 400
        private val time = DateTimeFormatterBuilder().appendInstant(3).toFormatter()

        @Suppress("InlinedApi")
        private fun output(type: Int) = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "A2DP"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "SCO"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE"
            else -> "type-$type"
        }
    }
}
