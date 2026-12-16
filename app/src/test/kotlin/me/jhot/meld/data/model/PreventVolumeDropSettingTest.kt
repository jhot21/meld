package me.jhot.meld.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreventVolumeDropSettingTest {

    private val converter = ModeSettingsConverter()

    @Test
    fun unsetHigherMode_keepsLowerValue() {
        val merged = ModeSettings(preventVolumeDrop = true).mergeWith(ModeSettings())
        assertEquals(true, merged.preventVolumeDrop)
    }

    @Test
    fun offInHigherMode_overridesOn() {
        val merged = ModeSettings(preventVolumeDrop = true)
            .mergeWith(ModeSettings(preventVolumeDrop = false))
        assertEquals(false, merged.preventVolumeDrop)
    }

    @Test
    fun survivesConverterRoundTrip() {
        val json = converter.toJson(ModeSettings(preventVolumeDrop = true))
        assertEquals(true, converter.fromJson(json).preventVolumeDrop)
        assertNull(converter.fromJson("{}").preventVolumeDrop)
    }
}
