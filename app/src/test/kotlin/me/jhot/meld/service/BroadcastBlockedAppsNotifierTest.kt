package me.jhot.meld.service

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test

// Intent is a stub in JVM tests (isReturnDefaultValues), so extras and action cannot be asserted
// here; they are verified on the emulator. These tests pin gating and forwarding only.
class BroadcastBlockedAppsNotifierTest {

    private val sent = mutableListOf<Pair<Intent, String>>()

    private fun notifier(enabled: Boolean = true) =
        BroadcastBlockedAppsNotifier(isSharingEnabled = { enabled }, send = { intent, permission -> sent += intent to permission })

    @Test
    fun sendsOnceWithPermissionConstant() {
        notifier().onChanged(setOf("com.example.app"))
        assertEquals(1, sent.size)
        assertEquals("me.jhot.meld.permission.READ_MODES", sent.single().second)
    }

    @Test
    fun emptySetStillSends() {
        notifier().onChanged(emptySet())
        assertEquals(1, sent.size)
        assertEquals("me.jhot.meld.permission.READ_MODES", sent.single().second)
    }

    @Test
    fun sharingDisabledSendsNothing() {
        notifier(enabled = false).onChanged(setOf("com.example.app"))
        assertEquals(0, sent.size)
    }

    @Test
    fun constantsMatchTheDocumentedContract() {
        assertEquals("meld.intent.BLOCKED_APPS_CHANGED", BroadcastBlockedAppsNotifier.ACTION)
        assertEquals("packages", BroadcastBlockedAppsNotifier.EXTRA_PACKAGES)
        assertEquals("me.jhot.meld.permission.READ_MODES", BroadcastBlockedAppsNotifier.PERMISSION)
    }
}
