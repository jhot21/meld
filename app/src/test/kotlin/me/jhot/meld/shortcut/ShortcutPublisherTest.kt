package me.jhot.meld.shortcut

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShortcutPublisherTest {

    private class FakeShortcutGateway(
        override val cap: Int = 15,
    ) : ShortcutGateway {
        var ids: Set<String> = emptySet()
        var throwOnNextSetDynamic = false
        var setDynamicResult = true
        var updateResult = true
        val setDynamicCalls = mutableListOf<List<Mode>>()
        val updateCalls = mutableListOf<List<Mode>>()
        val disableCalls = mutableListOf<Pair<List<String>, String>>()

        override fun existingIds(): Set<String> = ids

        override fun setDynamic(modes: List<Mode>): Boolean {
            setDynamicCalls += modes
            if (throwOnNextSetDynamic) {
                throwOnNextSetDynamic = false
                throw IllegalStateException("ShortcutManager is rate limited")
            }
            return setDynamicResult
        }

        override fun update(modes: List<Mode>): Boolean {
            updateCalls += modes
            return updateResult
        }

        override fun disable(ids: List<String>, message: String) {
            disableCalls += ids to message
        }
    }

    private fun mode(
        id: Long,
        name: String,
        priority: Int = 0,
        isDefault: Boolean = false,
        showAsShortcut: Boolean = true,
        settings: ModeSettings = ModeSettings(),
    ) = Mode(
        id = id,
        name = name,
        isDefault = isDefault,
        priority = priority,
        settings = settings,
        showAsShortcut = showAsShortcut,
    )

    private fun TestScope.publisher(
        modes: Flow<List<Mode>>,
        gateway: ShortcutGateway,
    ) = ShortcutPublisher(
        modes = modes,
        gateway = { gateway },
        scope = backgroundScope,
        dispatcher = UnconfinedTestDispatcher(testScheduler),
    )

    @Test
    fun settingsChange_doesNotRepublish() = runTest {
        val gateway = FakeShortcutGateway()
        val modes = MutableStateFlow(listOf(mode(1, "Focus", settings = ModeSettings(volumeMedia = 3))))
        val publisher = publisher(modes, gateway)

        publisher.start()
        advanceUntilIdle()
        assertEquals(1, gateway.setDynamicCalls.size)

        modes.value = listOf(mode(1, "Focus", settings = ModeSettings(volumeMedia = 8)))
        advanceUntilIdle()

        assertEquals(1, gateway.setDynamicCalls.size)
    }

    @Test
    fun rename_republishesWithNewLabel() = runTest {
        val gateway = FakeShortcutGateway()
        val modes = MutableStateFlow(listOf(mode(1, "Focus")))
        val publisher = publisher(modes, gateway)

        publisher.start()
        advanceUntilIdle()
        modes.value = listOf(mode(1, "Deep Work"))
        advanceUntilIdle()

        assertEquals(listOf("Focus"), gateway.setDynamicCalls[0].map { it.name })
        assertEquals(listOf("Deep Work"), gateway.setDynamicCalls[1].map { it.name })
    }

    @Test
    fun refresh_republishes() = runTest {
        val gateway = FakeShortcutGateway()
        val publisher = publisher(MutableStateFlow(listOf(mode(1, "Focus"))), gateway)

        publisher.start()
        advanceUntilIdle()
        assertEquals(1, gateway.setDynamicCalls.size)

        publisher.refresh()
        advanceUntilIdle()

        assertEquals(2, gateway.setDynamicCalls.size)
    }

    @Test
    fun refreshBeforeStart_doesNothing() = runTest {
        val gateway = FakeShortcutGateway()
        val publisher = publisher(MutableStateFlow(listOf(mode(1, "Focus"))), gateway)

        publisher.refresh()
        advanceUntilIdle()

        assertTrue(gateway.setDynamicCalls.isEmpty())

        publisher.start()
        advanceUntilIdle()
        assertEquals(1, gateway.setDynamicCalls.size)
    }

    @Test
    fun startTwice_publishesOnce() = runTest {
        val gateway = FakeShortcutGateway()
        val publisher = publisher(MutableStateFlow(listOf(mode(1, "Focus"))), gateway)

        publisher.start()
        publisher.start()
        advanceUntilIdle()

        assertEquals(1, gateway.setDynamicCalls.size)
    }

    @Test
    fun gatewayThrowingOnce_doesNotStopNextEmission() = runTest {
        val gateway = FakeShortcutGateway().apply { throwOnNextSetDynamic = true }
        val modes = MutableStateFlow(listOf(mode(1, "Focus")))
        val publisher = publisher(modes, gateway)

        publisher.start()
        advanceUntilIdle()
        assertEquals(1, gateway.setDynamicCalls.size)

        modes.value = listOf(mode(1, "Renamed"))
        advanceUntilIdle()

        assertEquals(2, gateway.setDynamicCalls.size)
        assertEquals("Renamed", gateway.setDynamicCalls.last().single().name)
    }

    @Test
    fun deletedMode_disablesWithMessage() = runTest {
        val gateway = FakeShortcutGateway().apply { ids = setOf("mode-9") }
        val publisher = publisher(MutableStateFlow(listOf(mode(1, "Focus"))), gateway)

        publisher.start()
        advanceUntilIdle()

        assertEquals(listOf(listOf("mode-9") to "Mode deleted"), gateway.disableCalls)
    }

    @Test
    fun noStaleIds_doesNotCallDisable() = runTest {
        val gateway = FakeShortcutGateway()
        val publisher = publisher(MutableStateFlow(listOf(mode(1, "Focus"))), gateway)

        publisher.start()
        advanceUntilIdle()

        assertTrue(gateway.disableCalls.isEmpty())
    }

    @Test
    fun falseResults_stillReconcileRemainingShortcuts() = runTest {
        val gateway = FakeShortcutGateway().apply {
            setDynamicResult = false
            updateResult = false
            ids = setOf("mode-2")
        }
        val modes = MutableStateFlow(
            listOf(mode(1, "Focus"), mode(2, "Deselected", showAsShortcut = false)),
        )
        val publisher = publisher(modes, gateway)

        publisher.start()
        advanceUntilIdle()

        assertEquals(listOf(2L), gateway.updateCalls.single().map { it.id })
    }

    @Test
    fun modeFlowFailure_isContainedAndRefreshRetries() = runTest {
        val gateway = FakeShortcutGateway()
        var collections = 0
        val modes = flow {
            if (collections++ == 0) throw IllegalStateException("database failed to open")
            emit(listOf(mode(1, "Focus")))
        }
        val publisher = publisher(modes, gateway)

        publisher.start()
        advanceUntilIdle()
        assertTrue(gateway.setDynamicCalls.isEmpty())

        publisher.refresh()
        advanceUntilIdle()

        assertEquals(1, gateway.setDynamicCalls.size)
    }
}
