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
    /** [uncertain] is true when a suspender call returned null during the pass. */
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
 * [missingPasses] is only touched from [reconcile], which a single consumer drives.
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

    init {
        require(chunkSize > 0) { "chunkSize must be positive" }
        require(budgetMs >= 0) { "budgetMs must not be negative" }
    }

    suspend fun reconcile(target: Set<String>): ReconcileOutcome {
        val start = clock()
        val filtered = denyList.filter(target)
        val suspensionSkipped = filtered == null
        // Fail open: when the deny-list cannot be resolved, block nothing but still release
        // everything Meld owns. Never leave a package stuck behind an unresolvable policy.
        val desired = filtered.orEmpty().filter(PackageNames::isValid).toSet()

        val recorded = store.all()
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
                uncertain = true
                continue
            }
            val removable = chunk.filter { it !in confirmed && !state.isSuspended(it) }
            if (removable.isNotEmpty()) {
                store.removeAll(removable)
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

    /** Returns true when an unsuspend call returned null (an uncertain result). */
    private suspend fun unsuspend(recorded: Set<String>, desired: Set<String>, missing: Set<String>): Boolean {
        val candidates = (recorded - desired)
            .filter { it !in missing && state.isInstalled(it) }
            .sorted()

        // Not suspended any more: nobody needs an unsuspend call, just drop the record.
        val noLongerSuspended = candidates.filterNot { state.isSuspended(it) }
        if (noLongerSuspended.isNotEmpty()) {
            store.removeAll(noLongerSuspended)
        }

        val toUnsuspend = candidates.filter { state.isSuspended(it) }
        var uncertain = false
        for (chunk in toUnsuspend.chunked(chunkSize)) {
            val confirmed = suspender.unsuspend(chunk)
            if (confirmed == null) {
                uncertain = true
                continue
            }
            val removable = chunk.filter { it in confirmed || !state.isSuspended(it) }
            if (removable.isNotEmpty()) {
                store.removeAll(removable)
            }
        }
        return uncertain
    }

    private companion object {
        const val MISSING_PASSES_BEFORE_DROP = 2
        const val WRITE_FAILED = "record write failed"
    }
}
