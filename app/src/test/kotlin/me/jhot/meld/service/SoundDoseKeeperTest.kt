package me.jhot.meld.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SoundDoseKeeperTest {

    private val minute = 60_000L

    private var calls = 0
    private var running = 0
    private var maxRunning = 0
    private var result: suspend (Int) -> Boolean = { true }

    private fun TestScope.keeper() = SoundDoseKeeper(backgroundScope) {
        val call = ++calls
        maxRunning = maxOf(maxRunning, ++running)
        try {
            result(call)
        } finally {
            running--
        }
    }

    private fun TestScope.elapse(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    /** A call that ignores cancellation, like a Shizuku call already under way. */
    private suspend fun awaitUncancellably(gate: CompletableDeferred<Boolean>) =
        withContext(NonCancellable) { gate.await() }

    @Test
    fun wanted_attemptsImmediately() = runTest {
        keeper().setWanted(true)
        runCurrent()
        assertEquals(1, calls)
    }

    @Test
    fun repeatedWanted_doesNotRestartOrDuplicate() = runTest {
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        elapse(10 * minute)
        keeper.setWanted(true)
        runCurrent()
        assertEquals(1, calls)
        elapse(20 * minute)
        assertEquals(2, calls)
    }

    @Test
    fun success_waits30Minutes() = runTest {
        keeper().setWanted(true)
        runCurrent()
        elapse(30 * minute - 1)
        assertEquals(1, calls)
        elapse(1)
        assertEquals(2, calls)
    }

    @Test
    fun failure_retriesAfterOneMinute_andSetsFailing() = runTest {
        result = { it > 1 }
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        assertTrue(keeper.failing.value)
        elapse(minute)
        assertEquals(2, calls)
        assertFalse(keeper.failing.value)
    }

    @Test
    fun throwable_countsAsFailure_andLoopContinues() = runTest {
        result = { if (it == 1) throw IllegalStateException("boom") else throw AssertionError("worse") }
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        assertTrue(keeper.failing.value)
        elapse(minute)
        assertEquals(2, calls)
        elapse(minute)
        assertEquals(3, calls)
    }

    @Test
    fun notWanted_cancelsAndClearsFailing() = runTest {
        result = { false }
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        keeper.setWanted(false)
        assertFalse(keeper.failing.value)
        elapse(120 * minute)
        assertEquals(1, calls)
    }

    @Test
    fun shizukuChange_attemptsAtOnce() = runTest {
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        keeper.onShizukuChanged()
        runCurrent()
        assertEquals(2, calls)
    }

    @Test
    fun shizukuChange_whenNotWanted_doesNothing() = runTest {
        keeper().onShizukuChanged()
        runCurrent()
        assertEquals(0, calls)
    }

    @Test
    fun lateResultAfterOff_isIgnored() = runTest {
        val gate = CompletableDeferred<Boolean>()
        result = { awaitUncancellably(gate) }
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        keeper.setWanted(false)
        gate.complete(false)
        runCurrent()
        assertFalse(keeper.failing.value)
    }

    @Test
    fun offThenOnDuringAttempt_leavesOneLoop() = runTest {
        val gate = CompletableDeferred<Boolean>()
        result = { if (it == 1) awaitUncancellably(gate) else true }
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        keeper.setWanted(false)
        keeper.setWanted(true)
        runCurrent()
        assertEquals(1, calls)
        gate.complete(false)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(1, maxRunning)
        assertFalse(keeper.failing.value)
        elapse(30 * minute)
        assertEquals(3, calls)
    }

    @Test
    fun manyShizukuChangesDuringAttempt_noOverlap() = runTest {
        val gate = CompletableDeferred<Boolean>()
        result = { if (it == 1) gate.await() else true }
        val keeper = keeper()
        keeper.setWanted(true)
        runCurrent()
        repeat(5) { keeper.onShizukuChanged() }
        runCurrent()
        assertEquals(1, calls)
        gate.complete(true)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(1, maxRunning)
    }
}
