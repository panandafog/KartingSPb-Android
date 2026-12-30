package com.panandafog.karting

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

internal data class EngineerHeadset(val key: String, val name: String) {
    companion object {
        private val addressFormat = Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}")
        private val addressInName = Regex("(?i)[0-9a-f]{2}([:-]?[0-9a-f]{2}){5}")

        fun from(address: String?, productName: CharSequence?): EngineerHeadset? {
            val id = address?.trim()?.uppercase(Locale.ROOT) ?: return null
            // Some Android builds return a masked address or the same placeholder for every device.
            if (!addressFormat.matches(id) || id == "02:00:00:00:00:00" ||
                id.startsWith("00:00:00:") || id.split(':').distinct().size == 1) return null
            val digest = MessageDigest.getInstance("SHA-256").digest("KartingSPb/engineer/$id".toByteArray())
            val label = productName?.toString()?.trim().orEmpty()
            return EngineerHeadset(
                Base64.getUrlEncoder().withoutPadding().encodeToString(digest),
                label.takeUnless { it.isBlank() || addressInName.containsMatchIn(it) } ?: "Bluetooth"
            )
        }
    }
}

internal class EngineerOutput(private val audio: AudioManager, private val attributes: AudioAttributes) {
    fun headphonesConnected(trusted: String?): Boolean = route(trusted != null)?.permits(trusted) == true
    fun currentBluetooth(): EngineerHeadset? = route(true)?.bluetooth

    @Suppress("DEPRECATION")
    private fun route(identify: Boolean): EngineerRoute? = try {
        val routed = Build.VERSION.SDK_INT >= 33
        val outputs = if (Build.VERSION.SDK_INT >= 33) audio.getAudioDevicesForAttributes(attributes)
            else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).asList()
        val types = outputs.map { it.type }
        val a2dpOn = routed || AudioDeviceInfo.TYPE_BLUETOOTH_A2DP !in types || audio.isBluetoothA2dpOn
        EngineerRoute(types, routed, a2dpOn) { index ->
            if (!identify) null else outputs[index].let { EngineerHeadset.from(it.address, it.productName) }
        }
    } catch (_: RuntimeException) {
        // A missing audio service or device information must not allow playback on the speaker.
        null
    }
}

internal class EngineerRoute(
    types: List<Int>,
    routed: Boolean,
    a2dpOn: Boolean,
    identify: (Int) -> EngineerHeadset?
) {
    private val wired = types.count {
        it == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it == AudioDeviceInfo.TYPE_USB_HEADSET
    }
    // BLE_HEADSET is an inlined device type that older audio services never return.
    @Suppress("InlinedApi")
    private val wireless = types.indices.filter {
        types[it] == AudioDeviceInfo.TYPE_BLE_HEADSET ||
            (types[it] == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && (routed || a2dpOn))
    }
    // On 33+ this list describes the actual media route. Earlier releases include idle devices
    // such as the built-in speaker, and cannot confirm Bluetooth when a cable is also connected.
    private val supported = wired + wireless.size
    private val connected = supported > 0 && (!routed || supported == types.size)
    val bluetooth: EngineerHeadset? = if (connected && (routed || wired == 0)) {
        wireless.singleOrNull()?.let(identify)
    } else null

    fun permits(trusted: String?): Boolean =
        connected && (trusted == null || wireless.isEmpty() || trusted == bluetooth?.key)
}
