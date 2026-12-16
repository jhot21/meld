package me.jhot.meld.service

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SoundDoseAlertTest {

    @Test
    fun postsOncePerFailureAndCancelsAfter() = runTest {
        val events = mutableListOf<String>()

        flowOf(false, true, true, false).driveAlert(
            post = { events += "post" },
            cancel = { events += "cancel" },
        )

        assertEquals(listOf("cancel", "post", "cancel"), events)
    }
}
