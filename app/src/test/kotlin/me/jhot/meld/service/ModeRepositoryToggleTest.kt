package me.jhot.meld.service

import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.jhot.meld.data.db.dao.ActiveModeDao
import me.jhot.meld.data.model.ActiveMode
import me.jhot.meld.data.model.Mode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModeRepositoryToggleTest {

    private val scope = TestScope(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun repo(
        store: FakeStore,
        activeModeDao: ActiveModeDao = store.activeDao,
        notifier: ModesChangedNotifier = ModesChangedNotifier.None,
    ) = ModeRepository(store.modeDao, activeModeDao, store.groupDao, mockk(relaxed = true), scope, notifier)

    @Test
    fun toggleMode_activatesThenDeactivates() = runTest {
        val store = FakeStore()
        val mode = store.addMode("Focus", 10)

        val repo = repo(store)

        assertEquals(ToggleResult("Focus", active = true), repo.toggleMode(mode.id))
        assertEquals(ToggleResult("Focus", active = false), repo.toggleMode(mode.id))
    }

    @Test
    fun toggleMode_matchesSetModeActive() = runTest {
        val toggled = FakeStore()
        val baseline = FakeStore()
        val toggledMode = toggled.addMode("Focus", 10)
        val baselineMode = baseline.addMode("Focus", 10)
        val toggledNotified = mutableListOf<List<String>>()
        val baselineNotified = mutableListOf<List<String>>()
        val toggledRepo = repo(toggled, notifier = ModesChangedNotifier { toggledNotified += it })
        val baselineRepo = repo(baseline, notifier = ModesChangedNotifier { baselineNotified += it })

        toggledRepo.toggleMode(toggledMode.id)
        toggledRepo.toggleMode(toggledMode.id)
        baselineRepo.setModeActive(baselineMode.id, active = true)
        baselineRepo.setModeActive(baselineMode.id, active = false)

        assertEquals(baseline.active.value, toggled.active.value)
        assertEquals(baselineNotified, toggledNotified)
    }

    @Test
    fun toggleMode_unknownOrDefault_returnsNullAndChangesNothing() = runTest {
        val store = FakeStore()
        val default = Mode(id = 1, name = "Base", isDefault = true, priority = 0)
        store.modes.value = listOf(default)
        val notified = mutableListOf<List<String>>()

        val repo = repo(store, notifier = ModesChangedNotifier { notified += it })

        assertNull(repo.toggleMode(999L))
        assertNull(repo.toggleMode(default.id))
        assertEquals(emptyList<Long>(), store.active.value)
        assertEquals(listOf(default), store.modes.value)
        assertEquals(emptyList<List<String>>(), notified)
    }

    @Test
    fun toggleMode_concurrentCalls_bothCount() = runTest {
        val store = FakeStore()
        val mode = store.addMode("Focus", 10)
        val repo = repo(store, activeModeDao = DelayingActiveModeDao(store.activeDao))
        val results = mutableListOf<ToggleResult?>()

        coroutineScope {
            launch { results += repo.toggleMode(mode.id) }
            launch { results += repo.toggleMode(mode.id) }
        }

        assertEquals(setOf(ToggleResult("Focus", true), ToggleResult("Focus", false)), results.toSet())
        assertEquals(emptyList<Long>(), store.active.value)
    }

    /** Makes the read-modify-write window in [ModeRepository.toggleMode] wide enough to overlap. */
    private class DelayingActiveModeDao(private val delegate: ActiveModeDao) : ActiveModeDao by delegate {
        override suspend fun insert(activeMode: ActiveMode) {
            delay(50)
            delegate.insert(activeMode)
        }

        override suspend fun deleteByModeId(modeId: Long) {
            delay(50)
            delegate.deleteByModeId(modeId)
        }
    }
}
