package me.jhot.meld.service

private const val DOSE_POLLS = 10
private const val DOSE_POLL_MS = 100L

// Playback can add a step of just over 0.01 between the reset and the read, so allow for one.
private const val RESET_THRESHOLD = 0.02f

/**
 * Resets the sound dose and confirms it took effect. `setCsd` is a oneway binder call, so it
 * returns before the server acts and never reports a failure; only reading back can.
 *
 * `isCsdEnabled` is deliberately not consulted: it returned false on an API 35 emulator that was
 * tracking dose. Where tracking really is off, [getCsd] returns -1 and passes.
 */
internal fun resetAndVerifyDose(
    setCsdZero: () -> Unit,
    getCsd: () -> Float,
    sleep: (Long) -> Unit,
): Boolean = try {
    setCsdZero()
    (1..DOSE_POLLS).any { poll ->
        val reset = getCsd() < RESET_THRESHOLD
        if (!reset && poll < DOSE_POLLS) sleep(DOSE_POLL_MS)
        reset
    }
} catch (e: Exception) {
    false
}
