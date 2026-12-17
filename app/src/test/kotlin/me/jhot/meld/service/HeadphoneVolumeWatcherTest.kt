package me.jhot.meld.service

import android.media.AudioDeviceInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HeadphoneVolumeWatcherTest {

    private val present = mutableListOf<OutputDevice>()
    private val calls = mutableListOf<Long>()

    private val headphones = OutputDevice(7, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)

    private fun TestScope.watcher(reapply: suspend () -> Unit = { calls += testScheduler.currentTime }) =
        HeadphoneVolumeWatcher(backgroundScope, reapply, { present.toList() })

    private fun HeadphoneVolumeWatcher.plug(device: OutputDevice) {
        present += device
        onAdded(listOf(device))
    }

    private fun HeadphoneVolumeWatcher.unplug(device: OutputDevice) {
        present -= device
        onRemoved(listOf(device))
    }

    // advanceUntilIdle does not run backgroundScope delays, so move the clock explicitly.
    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    @Test
    fun eachWiredType_reappliesThenRechecks() = runTest {
        val types = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
        )
        val watcher = watcher()
        types.forEachIndexed { i, type ->
            calls.clear()
            val start = testScheduler.currentTime
            val device = OutputDevice(i + 1, type)

            watcher.plug(device)
            settle()

            assertEquals("type $type", listOf(start + 500, start + 1500), calls)
            watcher.unplug(device)
        }
    }

    @Test
    fun speakerAndBluetooth_doNothing() = runTest {
        val watcher = watcher()

        watcher.plug(OutputDevice(1, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        watcher.plug(OutputDevice(2, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        settle()

        assertEquals(emptyList<Long>(), calls)
    }

    @Test
    fun devicesPresentAtStart_areIgnored() = runTest {
        present += headphones
        val watcher = watcher()

        watcher.onAdded(listOf(headphones))
        settle()

        assertEquals(emptyList<Long>(), calls)
    }

    @Test
    fun removalAlone_doesNothing() = runTest {
        present += headphones
        val watcher = watcher()

        watcher.unplug(headphones)
        settle()

        assertEquals(emptyList<Long>(), calls)
    }

    @Test
    fun unplugDuringDelay_doesNothing() = runTest {
        val watcher = watcher()

        watcher.plug(headphones)
        advanceTimeBy(400)
        watcher.unplug(headphones)
        settle()

        assertEquals(emptyList<Long>(), calls)
    }

    @Test
    fun goneBeforeTheRemovalCallback_doesNothing() = runTest {
        val watcher = watcher()

        watcher.plug(headphones)
        present.clear()
        settle()

        assertEquals(emptyList<Long>(), calls)
    }

    @Test
    fun quickReplug_restartsInsteadOfStacking() = runTest {
        val watcher = watcher()

        watcher.plug(headphones)
        advanceTimeBy(400)
        watcher.unplug(headphones)
        watcher.plug(headphones.copy(id = 8))
        settle()

        assertEquals(listOf(900L, 1900L), calls)
    }

    @Test
    fun failingReapply_doesNotStopLaterConnects() = runTest {
        var attempts = 0
        val watcher = watcher { attempts++; error("boom") }

        watcher.plug(headphones)
        settle()
        watcher.plug(headphones.copy(id = 8))
        settle()

        assertEquals(4, attempts)
    }
}
