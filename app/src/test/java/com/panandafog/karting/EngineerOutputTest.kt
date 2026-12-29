package com.panandafog.karting

import android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
import android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
import android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
import android.media.AudioDeviceInfo.TYPE_USB_HEADSET
import android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
import android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
import org.junit.Assert.*
import org.junit.Test

class EngineerOutputTest {
    private val address = "A2:31:D4:C9:17:EF"
    private val trusted = checkNotNull(EngineerHeadset.from(address, "Buds"))
    private val other = checkNotNull(EngineerHeadset.from("C2:31:D4:C9:17:EF", "Buds"))

    private fun route(vararg types: Int, routed: Boolean = true, a2dpOn: Boolean = true) =
        EngineerRoute(types.toList(), routed, a2dpOn) { trusted }

    @Test fun identityDoesNotStoreTheAddressOrRelyOnTheDeviceName() {
        assertEquals(trusted.key, EngineerHeadset.from(address.lowercase(), "Renamed")?.key)
        assertNotEquals(trusted.key, other.key)
        assertFalse(trusted.toString().contains(address))
        assertEquals("Buds", trusted.name)
        assertEquals("Bluetooth", EngineerHeadset.from(address, "Buds $address")?.name)
        assertEquals("Bluetooth", EngineerHeadset.from(address, null)?.name)
    }

    @Test fun missingMaskedAndPlaceholderAddressesCannotBePinned() {
        for (invalid in listOf(null, "", "XX:XX:XX:XX:17:EF", "00:00:00:00:17:EF", "02:00:00:00:00:00",
            "00:00:00:00:00:00", "FF:FF:FF:FF:FF:FF", "anonymous", "12:34:56")) {
            assertNull(EngineerHeadset.from(invalid, "Buds"))
        }
        val hidden = EngineerRoute(listOf(TYPE_BLUETOOTH_A2DP), true, true) { null }
        assertNull(hidden.bluetooth)
        assertTrue(hidden.permits(null))
        assertFalse(hidden.permits(trusted.key))
    }

    @Test fun activeMediaRouteRejectsSpeakersEvenWhenDuplicatingToHeadphones() {
        for (route in listOf(route(), route(TYPE_BUILTIN_SPEAKER),
            route(TYPE_BLUETOOTH_A2DP, TYPE_BUILTIN_SPEAKER), route(TYPE_BUILTIN_SPEAKER, TYPE_USB_HEADSET))) {
            assertFalse(route.permits(null))
            assertFalse(route.permits(trusted.key))
            assertNull(route.bluetooth)
        }
    }

    @Test fun pinOnlyAppliesToBluetoothAndRequiresASingleIdentifiedDevice() {
        for (type in listOf(TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES, TYPE_USB_HEADSET)) {
            assertTrue(route(type).permits(trusted.key))
            assertNull(route(type).bluetooth)
        }
        for (type in listOf(TYPE_BLUETOOTH_A2DP, TYPE_BLE_HEADSET)) {
            val active = route(type, a2dpOn = false)
            assertEquals(trusted, active.bluetooth)
            assertTrue(active.permits(trusted.key))
            assertFalse(active.permits(other.key))
        }
        val duplicate = route(TYPE_BLE_HEADSET, TYPE_BLUETOOTH_A2DP)
        assertTrue(duplicate.permits(null))
        assertNull(duplicate.bluetooth)
        assertFalse(duplicate.permits(trusted.key))
    }

    @Test fun legacyConnectionListIgnoresIdleSpeakerAndRequiresA2dp() {
        val devices = intArrayOf(TYPE_BUILTIN_SPEAKER, TYPE_BLUETOOTH_A2DP)
        val idle = route(*devices, routed = false, a2dpOn = false)
        assertFalse(idle.permits(null))
        assertNull(idle.bluetooth)
        val active = route(*devices, routed = false)
        assertTrue(active.permits(null))
        assertTrue(active.permits(trusted.key))
        assertFalse(active.permits(other.key))
        assertEquals(trusted, active.bluetooth)
        val ambiguous = route(*devices, TYPE_WIRED_HEADSET, routed = false)
        assertTrue(ambiguous.permits(null))
        assertFalse(ambiguous.permits(trusted.key))
        assertNull(ambiguous.bluetooth)
        assertTrue(route(*devices, TYPE_WIRED_HEADSET, routed = false, a2dpOn = false).permits(trusted.key))
    }
}
