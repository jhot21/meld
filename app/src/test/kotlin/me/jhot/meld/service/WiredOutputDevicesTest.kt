package me.jhot.meld.service

import org.junit.Assert.assertEquals
import org.junit.Test

class WiredOutputDevicesTest {

    // AudioSystem.DEVICE_OUT_*: wired headset, wired headphone, USB device, USB headset.
    @Test
    fun coversWiredAndUsb_andNeverTheSpeakerOrBluetooth() {
        assertEquals(listOf(0x4, 0x8, 0x4000, 0x4000000), WIRED_OUTPUT_DEVICES.toList())
    }
}
