package me.jhot.meld.shortcut

import me.jhot.meld.service.ToggleResult
import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutToggleTest {

    @Test
    fun toggleMessage_activated_namesTheMode() {
        assertEquals("Focus activated", toggleMessage(ToggleResult("Focus", active = true)))
    }

    @Test
    fun toggleMessage_deactivated_namesTheMode() {
        assertEquals("Focus deactivated", toggleMessage(ToggleResult("Focus", active = false)))
    }

    @Test
    fun toggleMessage_missingMode_explainsItIsGone() {
        assertEquals("Mode no longer exists", toggleMessage(null))
    }
}
