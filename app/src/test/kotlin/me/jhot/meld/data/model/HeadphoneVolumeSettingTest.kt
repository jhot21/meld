package me.jhot.meld.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeadphoneVolumeSettingTest {

    private val converter = ModeSettingsConverter()

    @Test
    fun onSurvivesEmptyHigherMode() {
        val merged = ModeSettings(reapplyVolumeOnHeadphones = true).mergeWith(ModeSettings())
        assertEquals(true, merged.reapplyVolumeOnHeadphones)
    }

    @Test
    fun offInHigherMode_overridesOn() {
        val merged = ModeSettings(reapplyVolumeOnHeadphones = true)
            .mergeWith(ModeSettings(reapplyVolumeOnHeadphones = false))
        assertEquals(false, merged.reapplyVolumeOnHeadphones)
    }

    @Test
    fun survivesConverterRoundTrip() {
        val json = converter.toJson(ModeSettings(reapplyVolumeOnHeadphones = true))
        assertEquals(true, converter.fromJson(json).reapplyVolumeOnHeadphones)
        assertNull(converter.fromJson("{}").reapplyVolumeOnHeadphones)
    }
}
