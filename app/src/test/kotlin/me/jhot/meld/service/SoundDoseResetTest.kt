package me.jhot.meld.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundDoseResetTest {

    private var sets = 0
    private var reads = 0
    private val sleeps = mutableListOf<Long>()

    private fun reset(
        enabled: Boolean = true,
        set: () -> Unit = { sets++ },
        dose: (read: Int) -> Float,
    ) = resetAndVerifyDose({ enabled }, set, { dose(++reads) }, { sleeps += it })

    @Test
    fun csdDisabled_succeedsWithoutSetting() {
        assertTrue(reset(enabled = false) { 0.5f })
        assertEquals(0, sets)
    }

    @Test
    fun dropsAfterAPoll_succeeds() {
        assertTrue(reset { if (it == 1) 0.17f else 0f })
        assertEquals(1, sets)
    }

    @Test
    fun smallResidualDose_succeeds() {
        assertTrue(reset { 0.005f })
    }

    @Test
    fun onePlaybackStepSinceReset_succeeds() {
        // The size of one recorded step on a Pixel 9a.
        assertTrue(reset { 0.010124716f })
    }

    @Test
    fun neverDrops_fails() {
        assertFalse(reset { 0.17f })
        assertEquals(10, reads)
        assertTrue(sleeps.all { it == 100L })
    }

    @Test
    fun throwingCall_fails() {
        assertFalse(reset(set = { throw SecurityException("denied") }) { 0f })
    }
}
