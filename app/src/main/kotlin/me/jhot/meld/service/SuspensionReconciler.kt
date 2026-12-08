package me.jhot.meld.service

/** Suspends and unsuspends packages as shell; a null result means the outcome is uncertain. */
interface PackageSuspender {
    /** Returns the packages confirmed suspended, or null when the result cannot be trusted. */
    suspend fun suspend(packages: List<String>): Set<String>?

    /** Returns the packages confirmed unsuspended, or null when the result cannot be trusted. */
    suspend fun unsuspend(packages: List<String>): Set<String>?
}

interface PackageState {
    fun isInstalled(pkg: String): Boolean
    fun isSuspended(pkg: String): Boolean
}

sealed interface ReconcileOutcome {
    /**
     * [uncertain] is true when a suspender call returned null, when a result is still inside
     * the grace window, or when an unsuspend was not confirmed.
     */
    data class Done(
        val blocked: Set<String>,
        val suspensionSkipped: Boolean = false,
        val uncertain: Boolean = false,
    ) : ReconcileOutcome

    /** Only returned when the ownership record could not be written; that chunk is not handed to the suspender. */
    data class Aborted(val reason: String) : ReconcileOutcome
}

/**
 * Drives the suspended-package record towards the deny-filtered target.
 *
 * Ownership matters more than the diff: a package is recorded before Meld suspends it and is
 * normally forgotten only when it is confirmed not suspended, so an app is never left suspended
 * with no way back. Two paths skip that confirmation: a record whose removal could not be written
 * is retried on the next pass, and a package that has been uninstalled for two consecutive passes
 * is dropped without asking the suspender, since there is nothing left to unsuspend. The latter is
 * a residual risk: the package could still be suspended at the platform level and reappear later.
 * A desired package already suspended by another tool is never adopted.
 *
 * [missingPasses] and [uncertainUntil] are only touched from [reconcile], which a single
 * consumer drives.
 */
class SuspensionReconciler(
    private val store: SuspendedPackagesStore,
    private val suspender: PackageSuspender,
    private val state: PackageState,
    private val denyList: BlockDenyList,
    private val chunkSize: Int = 50,
    private val budgetMs: Long = 30_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** Consecutive passes a recorded package has been missing; a brief uninstall keeps ownership. */
    private val missingPasses = mutableMapOf<String, Int>()

    /**
     * Packages whose last suspender call returned null, mapped to the end of their grace
     * period. A late `pm suspend` can land after its timeout, so a record must not be dropped
     * merely because the package does not look suspended yet. The record is seeded into this
     * map on the first pass of a new instance, since a suspend may have landed just before
     * process death.
     */
    private val uncertainUntil = mutableMapOf<String, Long>()

    /** Whether the record has been seeded into [uncertainUntil] on this instance's first pass. */
    private var seeded = false

    init {
        require(chunkSize > 0) { "chunkSize must be positive" }
        require(budgetMs >= 0) { "budgetMs must not be negative" }
    }

    suspend fun reconcile(target: Set<String>): ReconcileOutcome {
        val start = clock()
        uncertainUntil.entries.removeAll { it.value <= start }
        val recorded = store.all()
        if (!seeded) {
            seeded = true
            // A suspend that landed just before process death is in the record but may not be
            // visible in the package state yet; give it the same grace as a timed-out call.
            val until = start + UNCERTAIN_GRACE_MS
            recorded.forEach { pkg -> if (pkg !in uncertainUntil) uncertainUntil[pkg] = until }
        }
        val filtered = denyList.filter(target)
        val suspensionSkipped = filtered == null
        // Fail open: when the deny-list cannot be resolved, block nothing but still release
        // everything Meld owns. Never leave a package stuck behind an unresolvable policy.
        val desired = filtered.orEmpty().filter(PackageNames::isValid).toSet()

        val missing = confirmMissing(recorded)
        if (missing.isNotEmpty()) {
            store.removeAll(missing)
        }

        var uncertain = unsuspend(recorded, desired, missing)

        val toSuspend = desired
            .filter { state.isInstalled(it) && !state.isSuspended(it) }
            .sorted()
        for (chunk in toSuspend.chunked(chunkSize)) {
            if (clock() - start >= budgetMs) break
            // Write ahead: if Meld dies or the call times out mid-suspend, the record already
            // claims the package so a later pass can unsuspend it.
            if (!store.addAll(chunk)) {
                return ReconcileOutcome.Aborted(WRITE_FAILED)
            }
            // Re-added, so any earlier absence no longer counts towards dropping the record.
            chunk.forEach(missingPasses::remove)
            val confirmed = suspender.suspend(chunk)
            if (confirmed == null) {
                val until = clock() + UNCERTAIN_GRACE_MS
                chunk.forEach { uncertainUntil[it] = until }
                uncertain = true
                continue
            }
            val unconfirmed = chunk.filterNot { it in confirmed }
            // Packages this call confirmed are no longer uncertain.
            confirmed.forEach(uncertainUntil::remove)
            val stillMaybeLanding = unconfirmed.filter { inUncertainGrace(it) }
            if (stillMaybeLanding.isNotEmpty()) uncertain = true
            val removable = unconfirmed
                .filter { it !in stillMaybeLanding && !state.isSuspended(it) }
            if (removable.isNotEmpty()) {
                store.removeAll(removable)
                removable.forEach(uncertainUntil::remove)
            }
        }

        // A write-ahead entry from an uncertain call is owned but not necessarily blocked.
        val blocked = store.all().filter { state.isSuspended(it) }.toSet()
        return ReconcileOutcome.Done(blocked, suspensionSkipped, uncertain)
    }

    /** Returns recorded packages absent on two consecutive passes, resetting on any sighting. */
    private fun confirmMissing(recorded: Set<String>): Set<String> {
        val missing = mutableSetOf<String>()
        for (pkg in recorded) {
            if (state.isInstalled(pkg)) {
                missingPasses.remove(pkg)
            } else {
                val passes = (missingPasses[pkg] ?: 0) + 1
                missingPasses[pkg] = passes
                if (passes >= MISSING_PASSES_BEFORE_DROP) {
                    missing += pkg
                }
            }
        }
        // Forget counters for packages no longer recorded, so a later record starts fresh.
        missingPasses.keys.retainAll(recorded)
        return missing
    }

    /** Returns true when an unsuspend result is uncertain (null, or not confirmed by the state). */
    private suspend fun unsuspend(recorded: Set<String>, desired: Set<String>, missing: Set<String>): Boolean {
        val candidates = (recorded - desired)
            .filter { it !in missing && state.isInstalled(it) }
            .sorted()

        // Not suspended any more: nobody needs an unsuspend call, just drop the record.
        // A recent null result is the exception: a late suspend may still land, so keep
        // the record until the grace period has passed.
        val noLongerSuspended = candidates.filterNot { state.isSuspended(it) }
        var uncertain = false
        val maybeStillLanding = noLongerSuspended.filter { inUncertainGrace(it) }
        if (maybeStillLanding.isNotEmpty()) uncertain = true
        val removableNoLonger = noLongerSuspended - maybeStillLanding.toSet()
        if (removableNoLonger.isNotEmpty()) {
            store.removeAll(removableNoLonger)
            removableNoLonger.forEach(uncertainUntil::remove)
        }

        val toUnsuspend = candidates.filter { state.isSuspended(it) }
        for (chunk in toUnsuspend.chunked(chunkSize)) {
            val confirmed = suspender.unsuspend(chunk)
            if (confirmed == null) {
                val until = clock() + UNCERTAIN_GRACE_MS
                chunk.forEach { uncertainUntil[it] = until }
                uncertain = true
                continue
            }
            val unconfirmed = chunk.filterNot { it in confirmed }
            confirmed.forEach(uncertainUntil::remove)
            val stillMaybeLanding = unconfirmed.filter { inUncertainGrace(it) }
            if (stillMaybeLanding.isNotEmpty()) uncertain = true
            val removable = chunk.filter { pkg ->
                pkg in confirmed || (pkg !in stillMaybeLanding && !state.isSuspended(pkg))
            }
            if (removable.isNotEmpty()) {
                store.removeAll(removable)
                removable.forEach(uncertainUntil::remove)
            }
        }
        // A non-null result that omitted a package (e.g. pm printed an error) leaves it
        // suspended with no confirmation; schedule another pass instead of giving up on it.
        if ((recorded - desired).any { state.isInstalled(it) && state.isSuspended(it) }) {
            uncertain = true
        }
        return uncertain
    }

    /** True while a package's last suspender result is too recent to trust a "not suspended" reading. */
    private fun inUncertainGrace(pkg: String): Boolean {
        val until = uncertainUntil[pkg] ?: return false
        if (clock() >= until) {
            uncertainUntil.remove(pkg)
            return false
        }
        return true
    }

    private companion object {
        const val MISSING_PASSES_BEFORE_DROP = 2
        const val UNCERTAIN_GRACE_MS = 15_000L
        const val WRITE_FAILED = "record write failed"
    }
}
