package me.jhot.meld.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

// Measured on a Pixel 9a: a max-volume click adds at most 19% dose in 30 minutes.
internal const val SOUND_DOSE_INTERVAL_MS = 30 * 60_000L
internal const val SOUND_DOSE_RETRY_MS = 60_000L

/**
 * While wanted, resets Android's sound dose now and then periodically, so it never reaches the
 * level at which Android lowers the media volume.
 */
class SoundDoseKeeper(
    private val scope: CoroutineScope,
    private val reset: suspend () -> Boolean,
) {
    private val _failing = MutableStateFlow(false)

    /** True while protection is wanted and the last attempt did not take effect. */
    val failing: StateFlow<Boolean> = _failing.asStateFlow()

    // Outlives any one loop, so a new loop waits for a cancelled attempt that is still running.
    private val attemptLock = Mutex()

    private var job: Job? = null
    private var wake: Channel<Unit>? = null

    @Synchronized
    fun setWanted(wanted: Boolean) {
        if (!wanted) {
            job?.cancel()
            job = null
            wake = null
            _failing.value = false
            return
        }
        if (job?.isActive == true) return
        val signal = Channel<Unit>(Channel.CONFLATED)
        val loop = scope.launch(start = CoroutineStart.LAZY) { run(signal) }
        wake = signal
        job = loop
        loop.start()
    }

    /** Shizuku came or went: attempt now instead of waiting out the interval. */
    @Synchronized
    fun onShizukuChanged() {
        wake?.trySend(Unit)
    }

    private suspend fun run(signal: Channel<Unit>) {
        while (true) {
            val ok = attemptLock.withLock { attempt() }
            publish(currentCoroutineContext().job, ok)
            withTimeoutOrNull(if (ok) SOUND_DOSE_INTERVAL_MS else SOUND_DOSE_RETRY_MS) { signal.receive() }
        }
    }

    private suspend fun attempt(): Boolean {
        val ok = try {
            reset()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Anything, including an Error from reflection, must not end the loop silently.
            false
        }
        // The Shizuku call swallows cancellation, so check before acting on its result.
        currentCoroutineContext().ensureActive()
        return ok
    }

    @Synchronized
    private fun publish(loop: Job, ok: Boolean) {
        if (job === loop) _failing.value = !ok
    }
}
