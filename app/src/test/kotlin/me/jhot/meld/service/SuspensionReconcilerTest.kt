package me.jhot.meld.service

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SuspensionReconcilerTest {

    /** Real [SuspendedPackagesStore] over an in-memory SharedPreferences that can fail commits. */
    private class FakePrefs {
        val stored = mutableMapOf<String, MutableSet<String>>()
        var failCommit = false
        private val pending = mutableMapOf<String, MutableSet<String>>()
        private val editor: SharedPreferences.Editor = mockk()
        val prefs: SharedPreferences = mockk()

        init {
            every { prefs.getStringSet(any(), any()) } answers {
                stored[firstArg<String>()]?.toMutableSet()
                    ?: secondArg<Set<String>?>()?.toMutableSet()
            }
            every { prefs.edit() } answers {
                pending.clear()
                editor
            }
            every { editor.putStringSet(any(), any()) } answers {
                pending[firstArg<String>()] = secondArg<Set<String>>().toMutableSet()
                editor
            }
            every { editor.commit() } answers {
                if (failCommit) {
                    false
                } else {
                    stored.putAll(pending)
                    pending.clear()
                    true
                }
            }
        }

        fun seed(vararg packages: String) {
            stored[KEY] = packages.toMutableSet()
        }

        companion object {
            const val KEY = "suspended_packages"
        }
    }

    private class FakePackageState : PackageState {
        val installed = mutableSetOf<String>()
        val suspended = mutableSetOf<String>()

        override fun isInstalled(pkg: String): Boolean = pkg in installed
        override fun isSuspended(pkg: String): Boolean = pkg in suspended
    }

    private class FakeSuspender(private val state: FakePackageState) : PackageSuspender {
        val suspendCalls = mutableListOf<List<String>>()
        val unsuspendCalls = mutableListOf<List<String>>()
        var beforeSuspend: (List<String>) -> Unit = {}
        var suspendBehavior: (List<String>) -> Set<String>? = { packages ->
            state.suspended.addAll(packages)
            packages.toSet()
        }
        var unsuspendBehavior: (List<String>) -> Set<String>? = { packages ->
            state.suspended.removeAll(packages.toSet())
            packages.toSet()
        }

        override suspend fun suspend(packages: List<String>): Set<String>? {
            suspendCalls += packages
            beforeSuspend(packages)
            return suspendBehavior(packages)
        }

        override suspend fun unsuspend(packages: List<String>): Set<String>? {
            unsuspendCalls += packages
            return unsuspendBehavior(packages)
        }
    }

    private lateinit var prefs: FakePrefs
    private lateinit var store: SuspendedPackagesStore
    private lateinit var state: FakePackageState
    private lateinit var suspender: FakeSuspender
    private var protected: Set<String>? = emptySet()
    private var now = 0L

    @Before
    fun setUp() {
        prefs = FakePrefs()
        store = SuspendedPackagesStore(prefs.prefs)
        state = FakePackageState()
        suspender = FakeSuspender(state)
        protected = emptySet()
        now = 0L
    }

    private fun reconciler(
        chunkSize: Int = 50,
        budgetMs: Long = 30_000,
    ): SuspensionReconciler = SuspensionReconciler(
        store = store,
        suspender = suspender,
        state = state,
        denyList = BlockDenyList(
            object : DenySource {
                override fun protectedPackages(): Set<String>? = protected
            },
        ),
        chunkSize = chunkSize,
        budgetMs = budgetMs,
        clock = { now },
    )

    @Test
    fun suspendsTargetAndRecordsIt() = runTest {
        state.installed += setOf("com.example.one", "com.example.two")
        val target = setOf("com.example.one", "com.example.two")

        val outcome = reconciler().reconcile(target)

        assertEquals(ReconcileOutcome.Done(target), outcome)
        assertEquals(target, store.all())
        assertTrue(state.isSuspended("com.example.one"))
        assertTrue(state.isSuspended("com.example.two"))
    }

    @Test
    fun unsuspendsRecordedWhenNoLongerWanted() = runTest {
        prefs.seed("com.example.one")
        state.installed += "com.example.one"
        state.suspended += "com.example.one"

        val outcome = reconciler().reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), outcome)
        assertTrue(store.all().isEmpty())
        assertFalse(state.isSuspended("com.example.one"))
        assertEquals(listOf(listOf("com.example.one")), suspender.unsuspendCalls)
    }

    @Test
    fun neverUnsuspendsPackageSuspendedByAnotherTool() = runTest {
        state.installed += "com.example.other"
        state.suspended += "com.example.other"
        val reconciler = reconciler()

        val first = reconciler.reconcile(setOf("com.example.other"))
        val second = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), first)
        assertEquals(ReconcileOutcome.Done(emptySet()), second)
        assertTrue(suspender.suspendCalls.isEmpty())
        assertTrue(suspender.unsuspendCalls.isEmpty())
        assertTrue(store.all().isEmpty())
        assertTrue(state.isSuspended("com.example.other"))
    }

    @Test
    fun resuspendsRecordedPackageUnsuspendedExternally() = runTest {
        prefs.seed("com.example.one")
        state.installed += "com.example.one"

        val outcome = reconciler().reconcile(setOf("com.example.one"))

        assertEquals(ReconcileOutcome.Done(setOf("com.example.one")), outcome)
        assertEquals(listOf(listOf("com.example.one")), suspender.suspendCalls)
        assertTrue(state.isSuspended("com.example.one"))
        assertEquals(setOf("com.example.one"), store.all())
    }

    @Test
    fun dropsRecordedPackageThatIsNoLongerSuspended() = runTest {
        prefs.seed("com.example.gone")
        state.installed += "com.example.gone"
        val reconciler = reconciler()

        // A fresh instance keeps the record for the grace window: a late suspend may still land.
        reconciler.reconcile(emptySet())
        now = 15_001L
        val outcome = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), outcome)
        assertTrue(store.all().isEmpty())
        assertTrue(suspender.unsuspendCalls.isEmpty())
    }

    @Test
    fun skipsUninstalledPackages() = runTest {
        prefs.seed("com.example.gone")
        state.installed += "com.example.present"
        val reconciler = reconciler()
        val target = setOf("com.example.gone", "com.example.present")

        val first = reconciler.reconcile(target)

        // The still-recorded but uninstalled package is owned, not actually suspended.
        assertEquals(ReconcileOutcome.Done(setOf("com.example.present")), first)
        assertEquals(setOf("com.example.gone", "com.example.present"), store.all())

        val second = reconciler.reconcile(target)

        assertEquals(ReconcileOutcome.Done(setOf("com.example.present")), second)
        assertEquals(setOf("com.example.present"), store.all())
        assertEquals(listOf(listOf("com.example.present")), suspender.suspendCalls)
        assertTrue(suspender.unsuspendCalls.isEmpty())
    }

    @Test
    fun denyListUnresolvable_suspendsNothing_butStillUnsuspends() = runTest {
        protected = null
        prefs.seed("com.example.recorded")
        state.installed += setOf("com.example.recorded", "com.example.new")
        state.suspended += "com.example.recorded"

        val outcome = reconciler().reconcile(setOf("com.example.new"))

        assertEquals(ReconcileOutcome.Done(emptySet(), suspensionSkipped = true), outcome)
        assertTrue(suspender.suspendCalls.isEmpty())
        assertEquals(listOf(listOf("com.example.recorded")), suspender.unsuspendCalls)
        assertFalse(state.isSuspended("com.example.recorded"))
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun deniedPackagesAreNeverSuspended() = runTest {
        protected = setOf("com.example.protected")
        state.installed += setOf("com.example.protected", "com.example.free")

        val outcome = reconciler().reconcile(setOf("com.example.protected", "com.example.free"))

        assertEquals(ReconcileOutcome.Done(setOf("com.example.free")), outcome)
        assertEquals(setOf("com.example.free"), store.all())
        assertFalse(state.isSuspended("com.example.protected"))
        assertEquals(listOf(listOf("com.example.free")), suspender.suspendCalls)
    }

    @Test
    fun invalidNamesAreNeverSentToTheSuspender() = runTest {
        state.installed += setOf("-rf", "a b", "com.example.valid")

        val outcome = reconciler().reconcile(setOf("-rf", "a b", "com.example.valid"))

        assertEquals(ReconcileOutcome.Done(setOf("com.example.valid")), outcome)
        assertEquals(listOf(listOf("com.example.valid")), suspender.suspendCalls)
        assertEquals(setOf("com.example.valid"), store.all())
    }

    @Test
    fun writeAheadBeforeSuspending() = runTest {
        state.installed += "com.example.one"
        var sawRecorded = false
        suspender.beforeSuspend = { packages ->
            assertTrue(store.all().containsAll(packages))
            sawRecorded = true
        }

        reconciler().reconcile(setOf("com.example.one"))

        assertTrue(sawRecorded)
        assertEquals(setOf("com.example.one"), store.all())
    }

    @Test
    fun nullResult_isUncertain_keepsEntry() = runTest {
        state.installed += "com.example.one"
        suspender.suspendBehavior = { null }

        val outcome = reconciler().reconcile(setOf("com.example.one"))

        assertEquals(ReconcileOutcome.Done(emptySet(), uncertain = true), outcome)
        assertEquals(setOf("com.example.one"), store.all())
        assertFalse(state.isSuspended("com.example.one"))
    }

    @Test
    fun blocked_excludesRecordedPackagesThatAreNotActuallySuspended() = runTest {
        state.installed += "com.example.one"
        suspender.suspendBehavior = { null }

        val outcome = reconciler().reconcile(setOf("com.example.one")) as ReconcileOutcome.Done

        assertEquals(emptySet<String>(), outcome.blocked)
        assertEquals(setOf("com.example.one"), store.all())
        assertFalse(state.isSuspended("com.example.one"))
    }

    @Test
    fun nullResult_setsUncertain() = runTest {
        state.installed += "com.example.one"
        suspender.suspendBehavior = { null }

        val outcome = reconciler().reconcile(setOf("com.example.one")) as ReconcileOutcome.Done

        assertTrue(outcome.uncertain)
    }

    @Test
    fun delayedSuccessAfterTimeout_isStillOwned() = runTest {
        state.installed += "com.example.one"
        suspender.suspendBehavior = { packages ->
            state.suspended.addAll(packages)
            null
        }
        val reconciler = reconciler()

        val first = reconciler.reconcile(setOf("com.example.one"))
        val second = reconciler.reconcile(setOf("com.example.one"))
        val third = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(setOf("com.example.one"), uncertain = true), first)
        assertEquals(ReconcileOutcome.Done(setOf("com.example.one")), second)
        assertEquals(ReconcileOutcome.Done(emptySet()), third)
        assertEquals(1, suspender.suspendCalls.size)
        assertEquals(1, suspender.unsuspendCalls.size)
        assertTrue(store.all().isEmpty())
        assertFalse(state.isSuspended("com.example.one"))
    }

    @Test
    fun confirmedEmptyResult_removesEntry() = runTest {
        state.installed += "com.example.one"
        suspender.suspendBehavior = { emptySet() }

        val outcome = reconciler().reconcile(setOf("com.example.one"))

        assertEquals(ReconcileOutcome.Done(emptySet()), outcome)
        assertTrue(store.all().isEmpty())
        assertFalse(state.isSuspended("com.example.one"))
    }

    @Test
    fun writeAheadCommitFailure_doesNotSuspend() = runTest {
        state.installed += "com.example.one"
        prefs.failCommit = true

        val outcome = reconciler().reconcile(setOf("com.example.one"))

        assertEquals(ReconcileOutcome.Aborted("record write failed"), outcome)
        assertTrue(suspender.suspendCalls.isEmpty())
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun removalCommitFailure_doesNotThrow() = runTest {
        state.installed += "com.example.one"
        val reconciler = reconciler()
        reconciler.reconcile(setOf("com.example.one"))
        prefs.failCommit = true

        val first = reconciler.reconcile(emptySet())

        // Still recorded because the removal failed, but not actually suspended.
        assertEquals(ReconcileOutcome.Done(emptySet()), first)
        assertEquals(setOf("com.example.one"), store.all())
        assertEquals(1, suspender.unsuspendCalls.size)

        prefs.failCommit = false
        val second = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), second)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun budgetExceeded_stopsNewSuspensions_butFinishesUnsuspensions() = runTest {
        prefs.seed("com.example.old")
        state.installed += setOf("com.example.old", "com.example.a", "com.example.b")
        state.suspended += "com.example.old"
        suspender.suspendBehavior = { packages ->
            state.suspended.addAll(packages)
            now = 30_001
            packages.toSet()
        }

        val outcome = reconciler(chunkSize = 1, budgetMs = 30_000)
            .reconcile(setOf("com.example.a", "com.example.b"))

        assertEquals(ReconcileOutcome.Done(setOf("com.example.a")), outcome)
        assertEquals(listOf(listOf("com.example.old")), suspender.unsuspendCalls)
        assertFalse(state.isSuspended("com.example.old"))
        assertEquals(listOf(listOf("com.example.a")), suspender.suspendCalls)
        assertEquals(setOf("com.example.a"), store.all())
        assertFalse(state.isSuspended("com.example.b"))
    }

    @Test
    fun unsuspendStillRuns_whenBudgetAlreadyExhausted() = runTest {
        prefs.seed("com.example.old")
        state.installed += setOf("com.example.old", "com.example.new")
        state.suspended += "com.example.old"

        val outcome = reconciler(budgetMs = 0).reconcile(setOf("com.example.new"))

        assertEquals(ReconcileOutcome.Done(emptySet()), outcome)
        assertEquals(listOf(listOf("com.example.old")), suspender.unsuspendCalls)
        assertTrue(suspender.suspendCalls.isEmpty())
        assertFalse(state.isSuspended("com.example.old"))
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun briefUninstallDuringUpdate_keepsOwnership() = runTest {
        prefs.seed("com.example.one")
        state.suspended += "com.example.one"
        val reconciler = reconciler()

        val missing = reconciler.reconcile(setOf("com.example.one"))

        state.installed += "com.example.one"
        val reinstalled = reconciler.reconcile(setOf("com.example.one"))
        state.installed -= "com.example.one"
        val missingAgain = reconciler.reconcile(setOf("com.example.one"))

        assertEquals(ReconcileOutcome.Done(setOf("com.example.one")), missing)
        assertEquals(ReconcileOutcome.Done(setOf("com.example.one")), reinstalled)
        // The second absence must count from scratch: the counter resets while installed.
        assertEquals(ReconcileOutcome.Done(setOf("com.example.one")), missingAgain)
        assertEquals(setOf("com.example.one"), store.all())
        assertTrue(suspender.unsuspendCalls.isEmpty())
        assertTrue(state.isSuspended("com.example.one"))
    }

    @Test
    fun partialBatch_recordsOnlyConfirmed() = runTest {
        state.installed += setOf("com.example.confirmed", "com.example.failed")
        suspender.suspendBehavior = { packages ->
            val confirmed = packages.filter { it == "com.example.confirmed" }.toSet()
            state.suspended.addAll(confirmed)
            confirmed
        }

        val outcome = reconciler()
            .reconcile(setOf("com.example.confirmed", "com.example.failed"))

        assertEquals(ReconcileOutcome.Done(setOf("com.example.confirmed")), outcome)
        assertEquals(setOf("com.example.confirmed"), store.all())
        assertTrue(state.isSuspended("com.example.confirmed"))
        assertFalse(state.isSuspended("com.example.failed"))
    }

    @Test
    fun chunksAtFifty() = runTest {
        val target = (1..120).map { "com.example.app$it" }.toSet()
        state.installed += target

        val outcome = reconciler().reconcile(target)

        assertEquals(ReconcileOutcome.Done(target), outcome)
        assertEquals(listOf(50, 50, 20), suspender.suspendCalls.map { it.size })
        assertEquals(target, store.all())
    }

    @Test
    fun shizukuDownDuringUnsuspend_keepsRecord() = runTest {
        prefs.seed("com.example.one")
        state.installed += "com.example.one"
        state.suspended += "com.example.one"
        suspender.unsuspendBehavior = { null }

        val outcome = reconciler().reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(setOf("com.example.one"), uncertain = true), outcome)
        assertEquals(setOf("com.example.one"), store.all())
        assertTrue(state.isSuspended("com.example.one"))
    }

    @Test
    fun lateSuspendAfterTimeout_isNotOrphaned() = runTest {
        state.installed += "com.example.one"
        suspender.suspendBehavior = { null }
        val reconciler = reconciler()

        val timedOut = reconciler.reconcile(setOf("com.example.one"))
        assertEquals(ReconcileOutcome.Done(emptySet(), uncertain = true), timedOut)
        assertEquals(setOf("com.example.one"), store.all())

        // Still inside the grace window, the app looks unsuspended because the late
        // pm suspend has not landed yet. Dropping the record here would orphan it.
        now = 14_000L
        val withinGrace = reconciler.reconcile(emptySet()) as ReconcileOutcome.Done
        assertTrue(withinGrace.uncertain)
        assertEquals(setOf("com.example.one"), store.all())
        assertFalse(state.isSuspended("com.example.one"))

        // The late pm suspend lands; the next pass releases it and clears the record.
        state.suspended += "com.example.one"
        val afterLateSuspend = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), afterLateSuspend)
        assertTrue(store.all().isEmpty())
        assertFalse(state.isSuspended("com.example.one"))
        assertEquals(1, suspender.unsuspendCalls.size)
    }

    @Test
    fun freshReconciler_keepsSeededRecordInsideGrace() = runTest {
        prefs.seed("com.example.one")
        state.installed += "com.example.one"
        val reconciler = reconciler()

        val first = reconciler.reconcile(emptySet()) as ReconcileOutcome.Done

        assertTrue(first.uncertain)
        assertEquals(setOf("com.example.one"), store.all())

        now = 15_001L
        val second = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), second)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun freshReconciler_stillUnsuspendsSuspendedRecordImmediately() = runTest {
        prefs.seed("com.example.one")
        state.installed += "com.example.one"
        state.suspended += "com.example.one"

        val outcome = reconciler().reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), outcome)
        assertEquals(listOf(listOf("com.example.one")), suspender.unsuspendCalls)
        assertFalse(state.isSuspended("com.example.one"))
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun unsuspendNotConfirmed_setsUncertain() = runTest {
        state.installed += "com.example.one"
        val reconciler = reconciler()
        // Own the package with a confirmed suspend first, so no grace masks the failed unsuspend.
        reconciler.reconcile(setOf("com.example.one"))
        suspender.unsuspendBehavior = { emptySet() }

        val outcome = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(setOf("com.example.one"), uncertain = true), outcome)
        assertEquals(setOf("com.example.one"), store.all())
        assertTrue(state.isSuspended("com.example.one"))
    }

    @Test
    fun graceExpiry_dropsRecordWhenNeverSuspended() = runTest {
        state.installed += "com.example.one"
        suspender.suspendBehavior = { null }
        val reconciler = reconciler()

        val failed = reconciler.reconcile(setOf("com.example.one"))
        assertEquals(ReconcileOutcome.Done(emptySet(), uncertain = true), failed)

        now = 15_001L
        val expired = reconciler.reconcile(emptySet())

        assertEquals(ReconcileOutcome.Done(emptySet()), expired)
        assertTrue(store.all().isEmpty())
        assertTrue(suspender.unsuspendCalls.isEmpty())
    }
}
