package me.jhot.meld.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReconcileTriggersTest {

    // advanceUntilIdle deliberately skips backgroundScope work; advanceTimeBy does not.
    private fun TestScope.advancePastDebounce() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    @Test
    fun onTrigger_burstsCollapseIntoFewCalls() = runTest {
        var calls = 0
        val triggers = ReconcileTriggers(
            reconcile = { calls++ },
            scope = backgroundScope,
            isUnlocked = { true },
        )

        repeat(10) { triggers.onTrigger() }
        advancePastDebounce()

        assertTrue("expected at least one reconcile call, got $calls", calls >= 1)
        assertTrue("expected the burst to collapse, got $calls calls", calls <= 2)
    }

    @Test
    fun reconcileFailure_doesNotKillTriggers() = runTest {
        var calls = 0
        val triggers = ReconcileTriggers(
            reconcile = {
                calls++
                if (calls == 1) throw IllegalStateException("reconcile failed")
            },
            scope = backgroundScope,
            isUnlocked = { true },
            maxRetries = 0,
        )

        triggers.onTrigger()
        advancePastDebounce()
        assertEquals(1, calls)

        triggers.onTrigger()
        advancePastDebounce()
        assertEquals(2, calls)
    }

    @Test
    fun failedPass_isRetriedAfterDelay() = runTest {
        var calls = 0
        val triggers = ReconcileTriggers(
            reconcile = {
                calls++
                if (calls == 1) throw IllegalStateException("reconcile failed")
            },
            scope = backgroundScope,
            isUnlocked = { true },
            debounceMs = 100,
            retryDelayMs = 1_000,
        )

        triggers.onTrigger()
        advanceTimeBy(101)
        runCurrent()
        assertEquals(1, calls)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, calls)

        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, calls)
    }

    @Test
    fun failedPass_retriesAreCapped() = runTest {
        var calls = 0
        val triggers = ReconcileTriggers(
            reconcile = {
                calls++
                throw IllegalStateException("reconcile failed")
            },
            scope = backgroundScope,
            isUnlocked = { true },
            debounceMs = 100,
            retryDelayMs = 1_000,
            maxRetries = 3,
        )

        triggers.onTrigger()
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(4, calls)
    }

    @Test
    fun debounce_collapsesTriggersWithinInterval() = runTest {
        var calls = 0
        val triggers = ReconcileTriggers(
            reconcile = { calls++ },
            scope = backgroundScope,
            isUnlocked = { true },
            debounceMs = 100,
        )

        triggers.onTrigger()
        advanceTimeBy(50)
        triggers.onTrigger()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(1, calls)
    }

    @Test
    fun debounce_doesNotReconcileBeforeInterval() = runTest {
        var calls = 0
        val triggers = ReconcileTriggers(
            reconcile = { calls++ },
            scope = backgroundScope,
            isUnlocked = { true },
            debounceMs = 100,
        )

        triggers.onTrigger()
        advanceTimeBy(99)
        runCurrent()
        assertEquals(0, calls)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, calls)
    }

    @Test
    fun triggerBeforeUnlock_isHeldUntilUnlock() = runTest {
        var unlocked = false
        var calls = 0
        val triggers = ReconcileTriggers(
            reconcile = { calls++ },
            scope = backgroundScope,
            isUnlocked = { unlocked },
        )

        triggers.onTrigger()
        advancePastDebounce()
        assertEquals(0, calls)

        unlocked = true
        triggers.onUnlocked()
        advancePastDebounce()
        assertEquals(1, calls)
    }

    @Test
    fun bootCleanupThenTrigger_finalPassSeesClearedState() = runTest {
        val active = mutableSetOf("one", "two")
        var seenByTrigger: Set<String>? = null

        clearThenTrigger(
            clear = {
                delay(1_000)
                active.clear()
            },
            trigger = { seenByTrigger = active.toSet() },
        )

        assertEquals(emptySet<String>(), seenByTrigger)

        var triggeredAfterFailure = false
        val result = runCatching {
            clearThenTrigger(
                clear = { throw IllegalStateException("clear failed") },
                trigger = { triggeredAfterFailure = true },
            )
        }
        assertTrue(result.isFailure)
        assertTrue(triggeredAfterFailure)
    }

    @Test
    fun replacingRemoval_isIgnored() {
        assertFalse(shouldReconcileFor("android.intent.action.PACKAGE_REMOVED", replacing = true))
        assertTrue(shouldReconcileFor("android.intent.action.PACKAGE_REMOVED", replacing = false))
        assertTrue(shouldReconcileFor("android.intent.action.PACKAGE_ADDED", replacing = false))
        assertTrue(shouldReconcileFor("android.intent.action.PACKAGE_CHANGED", replacing = false))
        assertTrue(shouldReconcileFor("android.intent.action.INPUT_METHOD_CHANGED", replacing = false))
        assertTrue(shouldReconcileFor("android.telecom.action.DEFAULT_DIALER_CHANGED", replacing = false))
        assertTrue(shouldReconcileFor("android.intent.action.USER_PRESENT", replacing = false))
        assertFalse(shouldReconcileFor("android.intent.action.SOMETHING_ELSE", replacing = false))
    }
}
