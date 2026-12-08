package me.jhot.meld.service

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BroadcastBlockedAppsNotifierInstrumentedTest {

    @Test
    fun onChanged_sendsActionWithSortedPackagesExtra() {
        var sent: Intent? = null
        val notifier = BroadcastBlockedAppsNotifier(
            isSharingEnabled = { true },
            send = { intent, _ -> sent = intent },
        )

        notifier.onChanged(setOf("com.example.zebra", "com.example.alpha"))

        val intent = sent!!
        assertEquals("meld.intent.BLOCKED_APPS_CHANGED", intent.action)
        assertArrayEquals(
            arrayOf("com.example.alpha", "com.example.zebra"),
            intent.getStringArrayExtra("packages"),
        )
    }
}
