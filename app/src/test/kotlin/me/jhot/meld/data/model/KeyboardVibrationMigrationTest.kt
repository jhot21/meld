package me.jhot.meld.data.model

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyboardVibrationMigrationTest {
    private val converter = ModeSettingsConverter()

    @Test
    fun storedLegacyOn_becomesMedium() {
        val s = converter.fromJson("""{"keyboardVibration":true}""")
        assertEquals(KeyboardVibration.MEDIUM, s.keyboardVibrationIntensity)
        assertNull(s.keyboardVibration)
    }

    @Test
    fun storedLegacyOff_becomesOff() {
        val s = converter.fromJson("""{"keyboardVibration":false}""")
        assertEquals(KeyboardVibration.OFF, s.keyboardVibrationIntensity)
    }

    @Test
    fun explicitIntensity_winsOverLegacy() {
        val s = ModeSettings(keyboardVibration = true, keyboardVibrationIntensity = KeyboardVibration.HIGH).normalized()
        assertEquals(KeyboardVibration.HIGH, s.keyboardVibrationIntensity)
    }

    @Test
    fun unset_staysUnset() {
        assertNull(converter.fromJson("{}").keyboardVibrationIntensity)
    }

    @Test
    fun roundTrip_keepsIntensityAndWritesNoLegacyField() {
        val json = converter.toJson(ModeSettings(keyboardVibrationIntensity = KeyboardVibration.LOW))!!
        assertEquals(KeyboardVibration.LOW, converter.fromJson(json).keyboardVibrationIntensity)
        assertNull(Gson().fromJson(json, ModeSettings::class.java).keyboardVibration)
    }
}
