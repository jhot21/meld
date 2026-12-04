package me.jhot.meld.ui.modeList

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeSettings
import me.jhot.meld.service.ModeRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModeListViewModelShortcutTest {

    private val modesFlow = MutableStateFlow<List<Pair<Mode, Boolean>>>(emptyList())

    private val repository = mockk<ModeRepository>(relaxUnitFun = true) {
        every { modesWithActiveState } returns modesFlow
        every { getAllGroups() } returns flowOf(emptyList())
        every { getGroupIdsPerMode() } returns flowOf(emptyMap())
    }

    @Before
    fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @After
    fun teardown() { Dispatchers.resetMain() }

    private fun viewModel(maxShortcuts: Int = 10) =
        ModeListViewModel(repository, mockk(relaxed = true), maxShortcuts)

    private fun mode(
        id: Long,
        showAsShortcut: Boolean = false,
        isDefault: Boolean = false,
    ) = Mode(
        id = id,
        name = "Mode $id",
        priority = 50,
        isDefault = isDefault,
        updatedAt = 0L,
        showAsShortcut = showAsShortcut,
    )

    @Test
    fun shortcutSlotsFull_isFalseBelowCapAndTrueAtCap() {
        modesFlow.value = listOf(mode(1, showAsShortcut = true) to true, mode(2) to false)
        val vm = viewModel(maxShortcuts = 2)

        assertFalse(vm.shortcutSlotsFull.value)

        modesFlow.value = listOf(mode(1, showAsShortcut = true) to true, mode(2, showAsShortcut = true) to false)
        assertTrue(vm.shortcutSlotsFull.value)
    }

    @Test
    fun shortcutSlotsFull_ignoresDefaultModeOptIn() {
        modesFlow.value = listOf(
            mode(1, showAsShortcut = true, isDefault = true) to true,
            mode(2) to false,
        )
        val vm = viewModel(maxShortcuts = 1)

        assertFalse(vm.shortcutSlotsFull.value)
    }

    @Test
    fun shortcutSlotsFull_ignoresBlankNamedModeThatIsNeverPublished() {
        modesFlow.value = listOf(mode(1, showAsShortcut = true).copy(name = " ") to false)
        val vm = viewModel(maxShortcuts = 1)

        assertFalse(vm.shortcutSlotsFull.value)
    }

    @Test
    fun setShowAsShortcut_selectWhileFull_savesNothing() {
        val selected = mode(1, showAsShortcut = true)
        val unselected = mode(2)
        modesFlow.value = listOf(selected to true, unselected to false)
        every { repository.getModeByIdNow(2L) } returns unselected
        val vm = viewModel(maxShortcuts = 1)

        vm.setShowAsShortcut(2L, true)

        coVerify(exactly = 0) { repository.updateMode(any()) }
    }

    @Test
    fun setShowAsShortcut_deselectWhileFull_savesFalse() {
        val selected = mode(1, showAsShortcut = true).copy(settings = ModeSettings(volumeMedia = 3))
        modesFlow.value = listOf(selected to true)
        every { repository.getModeByIdNow(1L) } returns selected
        val saved = mutableListOf<Mode>()
        coEvery { repository.updateMode(capture(saved)) } returns Unit
        val vm = viewModel(maxShortcuts = 1)

        vm.setShowAsShortcut(1L, false)

        assertEquals(1, saved.size)
        assertFalse(saved[0].showAsShortcut)
        assertEquals(selected.settings, saved[0].settings)
        assertTrue(saved[0].updatedAt > selected.updatedAt)
    }

    @Test
    fun setShowAsShortcut_select_keepsCurrentSettingsAndBumpsUpdatedAt() {
        val stale = mode(1).copy(settings = ModeSettings(volumeMedia = 1))
        val current = stale.copy(settings = ModeSettings(volumeMedia = 7), updatedAt = 4242L)
        modesFlow.value = listOf(stale to true)
        every { repository.getModeByIdNow(1L) } returns current
        val saved = mutableListOf<Mode>()
        coEvery { repository.updateMode(capture(saved)) } returns Unit
        val vm = viewModel(maxShortcuts = 2)

        vm.setShowAsShortcut(1L, true)

        assertEquals(1, saved.size)
        assertEquals(current.settings, saved[0].settings)
        assertTrue(saved[0].showAsShortcut)
        assertTrue(saved[0].updatedAt > current.updatedAt)
    }
}
