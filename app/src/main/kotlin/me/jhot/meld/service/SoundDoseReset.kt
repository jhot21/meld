package me.jhot.meld.service

private const val DOSE_POLLS = 10
private const val DOSE_POLL_MS = 100L

// Playback can add dose between the reset and the read, in steps of about 0.01.
private const val RESET_THRESHOLD = 0.01f

/**
 * Resets the sound dose and confirms it took effect. `setCsd` is a oneway binder call, so it
 * returns before the server acts and never reports a failure; only reading back can.
 */
internal fun resetAndVerifyDose(
    isCsdEnabled: () -> Boolean,
    setCsdZero: () -> Unit,
    getCsd: () -> Float,
    sleep: (Long) -> Unit,
): Boolean = try {
    if (!isCsdEnabled()) {
        true
    } else {
        setCsdZero()
        (1..DOSE_POLLS).any { poll ->
            val reset = getCsd() < RESET_THRESHOLD
            if (!reset && poll < DOSE_POLLS) sleep(DOSE_POLL_MS)
            reset
        }
    }
} catch (e: Exception) {
    false
}
