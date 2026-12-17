package me.jhot.meld.service

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "HeadphoneVolumeWatcher"

private val WIRED_TYPES = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_LINE_DIGITAL,
)

data class OutputDevice(val id: Int, val type: Int)

fun AudioDeviceInfo.toOutputDevice() = OutputDevice(id, type)

/**
 * Calls [reapply] shortly after wired headphones connect, and once more in case Android restores
 * the output's saved volume late. The callbacks must all arrive on one thread.
 */
class HeadphoneVolumeWatcher(
    private val scope: CoroutineScope,
    private val reapply: suspend (stillConnected: () -> Boolean) -> Unit,
    private val currentOutputs: () -> List<OutputDevice>,
    private val delayMs: Long = 500,
    private val recheckMs: Long = 1000,
) {
    // Registering a device callback replays what is already connected; those are not new.
    private val known = currentOutputs().mapTo(mutableSetOf()) { it.id }
    private var job: Job? = null
    // The connections behind the pending job; read off the callback thread.
    private val triggers: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    fun onAdded(devices: List<OutputDevice>) {
        val new = devices.filter { known.add(it.id) }
        val wired = new.filter { it.type in WIRED_TYPES }
        if (wired.isEmpty()) return
        job?.cancel()
        triggers.clear()
        triggers.addAll(wired.map { it.id })
        job = scope.launch {
            delay(delayMs)
            reapplyIfStillConnected()
            delay(recheckMs)
            reapplyIfStillConnected()
        }
    }

    fun onRemoved(devices: List<OutputDevice>) {
        devices.forEach {
            known.remove(it.id)
            if (triggers.remove(it.id) && triggers.isEmpty()) job?.cancel()
        }
    }

    /** Registers the device callback on the main thread. Untested Android glue. */
    fun start(context: Context) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        am.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) =
                    onAdded(addedDevices.filter { it.isSink }.map { it.toOutputDevice() })

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) =
                    onRemoved(removedDevices.filter { it.isSink }.map { it.toOutputDevice() })
            },
            null,
        )
    }

    private fun triggerStillConnected(): Boolean = currentOutputs().any { it.id in triggers }

    /** The removal callback may not have arrived yet, and the speaker must not get this volume. */
    private suspend fun reapplyIfStillConnected() {
        if (!triggerStillConnected()) return
        try {
            reapply(::triggerStillConnected)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Re-applying the volume failed", e)
        }
    }
}
