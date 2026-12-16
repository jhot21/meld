package me.jhot.meld.service

import android.content.Context
import android.content.SharedPreferences
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.jhot.meld.data.model.ModeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsApplierSuspensionTest {

    /** Real [SuspendedPackagesStore] over an in-memory SharedPreferences. */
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
        override suspend fun suspend(packages: List<String>): Set<String>? {
            state.suspended.addAll(packages)
            return packages.toSet()
        }

        override suspend fun unsuspend(packages: List<String>): Set<String>? {
            state.suspended.removeAll(packages.toSet())
            return packages.toSet()
        }
    }

    private val prefs = FakePrefs()
    private val store = SuspendedPackagesStore(prefs.prefs)
    private val state = FakePackageState()
    private val suspender = FakeSuspender(state)
    private var protected: Set<String>? = emptySet()

    private fun realReconciler() = SuspensionReconciler(
        store = store,
        suspender = suspender,
        state = state,
        denyList = BlockDenyList(
            object : DenySource {
                override fun protectedPackages(): Set<String>? = protected
            },
        ),
        clock = { 0L },
    )

    private fun TestScope.applier(
        reconciler: SuspensionReconciler,
        hasShizuku: () -> Boolean = { true },
        recordedPackages: () -> Set<String> = { emptySet() },
        onBlockedChanged: (Set<String>) -> Unit = {},
        scheduleRetry: (Long) -> Unit = {},
        soundDoseKeeper: SoundDoseKeeper = mockk(relaxed = true),
        permissionChecker: PermissionChecker = mockk(relaxed = true),
    ) = SettingsApplier(
        context = mockk<Context>(relaxed = true),
        permissionChecker = permissionChecker,
        overrideSessionStore = mockk(relaxed = true),
        applicationScope = backgroundScope,
        reconciler = reconciler,
        hasShizuku = hasShizuku,
        recordedPackages = recordedPackages,
        onBlockedChanged = onBlockedChanged,
        scheduleRetry = scheduleRetry,
        soundDoseKeeper = soundDoseKeeper,
    )

    @Test
    fun apply_tellsKeeperWhetherProtectionIsWanted() = runTest {
        val keeper = mockk<SoundDoseKeeper>(relaxed = true)
        val applier = applier(mockk(relaxed = true), soundDoseKeeper = keeper)

        applier.apply(ModeSettings(preventVolumeDrop = true))
        applier.apply(ModeSettings())
        applier.apply(ModeSettings(preventVolumeDrop = false))

        verifyOrder {
            keeper.setWanted(true)
            keeper.setWanted(false)
            keeper.setWanted(false)
        }
    }

    @Test
    fun apply_tellsKeeperBeforeOtherSettingsCanThrow() = runTest {
        val keeper = mockk<SoundDoseKeeper>(relaxed = true)
        val checker = mockk<PermissionChecker>(relaxed = true)
        every { checker.canWriteSettings() } throws SecurityException("boom")
        val applier = applier(mockk(relaxed = true), soundDoseKeeper = keeper, permissionChecker = checker)

        runCatching { applier.apply(ModeSettings(preventVolumeDrop = true)) }

        verify { keeper.setWanted(true) }
    }

    @Test
    fun apply_sendsAbsoluteTarget() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returns ReconcileOutcome.Done(emptySet())
        val applier = applier(reconciler)

        applier.apply(ModeSettings(suspendedApps = listOf("com.example.one", "com.example.two")))
        runCurrent()
        coVerify(exactly = 1) { reconciler.reconcile(setOf("com.example.one", "com.example.two")) }

        // A null suspendedApps list means the absolute target is empty, not "no change".
        applier.apply(ModeSettings())
        runCurrent()
        coVerify(exactly = 1) { reconciler.reconcile(emptySet()) }
    }

    @Test
    fun rapidApplies_reconcileLatestTargetLast() = runTest {
        val targets = mutableListOf<Set<String>>()
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } answers {
            targets += firstArg<Set<String>>()
            ReconcileOutcome.Done(emptySet())
        }
        val applier = applier(reconciler)

        applier.apply(ModeSettings(suspendedApps = listOf("com.example.one")))
        applier.apply(ModeSettings(suspendedApps = listOf("com.example.two")))
        runCurrent()

        // The conflated channel drops the superseded target, not just reorders them.
        assertEquals(listOf(setOf("com.example.two")), targets)
    }

    @Test
    fun noShizuku_doesNotReconcile_andSetsUnavailableWhenWantedOrRecorded() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returns ReconcileOutcome.Done(emptySet())
        var recorded = emptySet<String>()
        val applier = applier(reconciler, hasShizuku = { false }, recordedPackages = { recorded })

        applier.apply(ModeSettings(suspendedApps = listOf("com.example.one")))
        assertTrue(applier.blockingUnavailable.value)

        applier.apply(ModeSettings())
        assertFalse(applier.blockingUnavailable.value)

        recorded = setOf("com.example.one")
        applier.apply(ModeSettings())
        assertTrue(applier.blockingUnavailable.value)

        runCurrent()
        coVerify(exactly = 0) { reconciler.reconcile(any()) }
    }

    @Test
    fun noShizuku_andNothingWantedOrRecorded_isNotUnavailable() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returns ReconcileOutcome.Done(emptySet())
        val applier = applier(reconciler, hasShizuku = { false })

        applier.apply(ModeSettings())

        assertFalse(applier.blockingUnavailable.value)
        runCurrent()
        coVerify(exactly = 0) { reconciler.reconcile(any()) }
    }

    @Test
    fun doneOutcome_callsOnBlockedChangedOnlyWhenSetChanged() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returnsMany listOf(
            ReconcileOutcome.Done(setOf("com.example.one")),
            ReconcileOutcome.Done(setOf("com.example.one")),
            ReconcileOutcome.Done(setOf("com.example.two")),
        )
        val notifications = mutableListOf<Set<String>>()
        val applier = applier(reconciler, onBlockedChanged = { notifications += it })

        repeat(3) {
            applier.apply(ModeSettings())
            runCurrent()
        }

        assertEquals(listOf(setOf("com.example.one"), setOf("com.example.two")), notifications)
    }

    @Test
    fun abortedOutcome_doesNotNotify() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returns ReconcileOutcome.Aborted("record write failed")
        val notifications = mutableListOf<Set<String>>()
        val applier = applier(reconciler, onBlockedChanged = { notifications += it })

        applier.apply(ModeSettings())
        runCurrent()

        assertTrue(notifications.isEmpty())
    }

    @Test
    fun abortedOutcome_schedulesRetry() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returns ReconcileOutcome.Aborted("record write failed")
        val retries = mutableListOf<Long>()
        val applier = applier(reconciler, scheduleRetry = { retries += it })

        applier.apply(ModeSettings())
        runCurrent()

        assertEquals(listOf(10_000L), retries)
    }

    @Test
    fun firstPass_doesNotNotify_whenRecordUnchanged() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returns ReconcileOutcome.Done(setOf("com.example.one"))
        val notifications = mutableListOf<Set<String>>()
        val applier = applier(
            reconciler,
            recordedPackages = { setOf("com.example.one") },
            onBlockedChanged = { notifications += it },
        )

        applier.apply(ModeSettings())
        runCurrent()

        assertTrue(notifications.isEmpty())
    }

    @Test
    fun skippedSuspension_stillNotifiesWhenRecordShrinks() = runTest {
        prefs.seed("com.example.one")
        state.installed += "com.example.one"
        state.suspended += "com.example.one"
        protected = null
        val notifications = mutableListOf<Set<String>>()
        val applier = applier(
            realReconciler(),
            recordedPackages = { store.all() },
            onBlockedChanged = { notifications += it },
        )

        applier.apply(ModeSettings())
        runCurrent()

        assertEquals(listOf(emptySet<String>()), notifications)
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun nullShizukuResult_schedulesRetry() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returnsMany listOf(
            ReconcileOutcome.Done(emptySet(), uncertain = true),
            ReconcileOutcome.Done(emptySet()),
        )
        val retries = mutableListOf<Long>()
        val applier = applier(reconciler, scheduleRetry = { retries += it })

        applier.apply(ModeSettings())
        runCurrent()
        assertEquals(listOf(10_000L), retries)

        applier.apply(ModeSettings())
        runCurrent()
        assertEquals(listOf(10_000L), retries)
    }

    @Test
    fun consumerException_schedulesRetry() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        var calls = 0
        coEvery { reconciler.reconcile(any()) } answers {
            calls++
            if (calls == 1) throw IllegalStateException("boom")
            ReconcileOutcome.Done(emptySet())
        }
        val retries = mutableListOf<Long>()
        val applier = applier(reconciler, scheduleRetry = { retries += it })

        applier.apply(ModeSettings())
        runCurrent()
        assertEquals(listOf(10_000L), retries)

        applier.apply(ModeSettings())
        runCurrent()
        assertEquals(listOf(10_000L), retries)
    }

    @Test
    fun retryDelay_growsAndResetsAfterSuccess() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returnsMany listOf(
            ReconcileOutcome.Done(emptySet(), uncertain = true),
            ReconcileOutcome.Done(emptySet(), uncertain = true),
            ReconcileOutcome.Done(emptySet(), uncertain = true),
            ReconcileOutcome.Done(emptySet()),
            ReconcileOutcome.Done(emptySet(), uncertain = true),
        )
        val retries = mutableListOf<Long>()
        val applier = applier(reconciler, scheduleRetry = { retries += it })

        repeat(3) {
            applier.apply(ModeSettings())
            runCurrent()
        }
        assertEquals(listOf(10_000L, 20_000L, 40_000L), retries)

        applier.apply(ModeSettings())
        runCurrent()
        assertEquals(listOf(10_000L, 20_000L, 40_000L), retries)

        applier.apply(ModeSettings())
        runCurrent()
        assertEquals(listOf(10_000L, 20_000L, 40_000L, 10_000L), retries)
    }

    @Test
    fun retryDelay_isCappedAtFiveMinutes() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        coEvery { reconciler.reconcile(any()) } returns ReconcileOutcome.Done(emptySet(), uncertain = true)
        val retries = mutableListOf<Long>()
        val applier = applier(reconciler, scheduleRetry = { retries += it })

        repeat(8) {
            applier.apply(ModeSettings())
            runCurrent()
        }

        assertEquals(
            listOf(10_000L, 20_000L, 40_000L, 80_000L, 160_000L, 300_000L, 300_000L, 300_000L),
            retries,
        )
    }

    @Test
    fun initialState_isUnavailable_whenRecordNonEmptyAndNoShizuku() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        val applier = applier(
            reconciler,
            hasShizuku = { false },
            recordedPackages = { setOf("com.example.one") },
        )

        assertTrue(applier.blockingUnavailable.value)
    }

    @Test
    fun initialState_isAvailable_whenRecordEmpty() = runTest {
        val reconciler = mockk<SuspensionReconciler>(relaxed = true)
        val applier = applier(
            reconciler,
            hasShizuku = { false },
            recordedPackages = { emptySet() },
        )

        assertFalse(applier.blockingUnavailable.value)
    }
}
