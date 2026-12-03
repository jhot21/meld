package me.jhot.meld.ui.modeList

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import me.jhot.meld.data.model.ExclusivityGroup
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeSettings
import me.jhot.meld.service.ModeRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModeListViewModelEditTest {

    private val mode = Mode(id = 1L, name = "Work", priority = 50, updatedAt = 0L)

    private val repository = mockk<ModeRepository>(relaxUnitFun = true) {
        every { modesWithActiveState } returns MutableStateFlow(listOf(mode to true))
        every { getAllGroups() } returns flowOf(emptyList())
        every { getGroupIdsPerMode() } returns flowOf(emptyMap())
        every { getModeByIdNow(1L) } returns mode
    }

    @Before
    fun setup() { Dispatchers.setMain(UnconfinedTestDispatcher()) }

    @After
    fun teardown() { Dispatchers.resetMain() }

    private fun viewModel() = ModeListViewModel(repository, mockk(relaxed = true))

    @Test
    fun confirmPriority_savesOnlyPriorityOnCurrentMode() {
        // Settings changed underneath the open dialog; they must survive.
        val current = mode.copy(settings = ModeSettings(volumeMedia = 3))
        assertNotEquals(mode.settings, current.settings)
        every { repository.getModeByIdNow(1L) } returns current
        val saved = mutableListOf<Mode>()
        coEvery { repository.updateMode(capture(saved)) } returns Unit
        val vm = viewModel()

        vm.requestPriorityChange(mode)
        vm.setDraftPriority(80)
        vm.confirmPriority()

        assertEquals(1, saved.size)
        assertEquals(current.settings, saved[0].settings)
        assertEquals(80, saved[0].priority)
        assertTrue(saved[0].updatedAt > 0L)
        assertNull(vm.priorityEdit.value)
    }

    @Test
    fun setDraftPriority_clampsTo0And100() {
        val vm = viewModel()
        vm.requestPriorityChange(mode)

        vm.setDraftPriority(150)
        assertEquals(100, vm.priorityEdit.value?.priority)
        vm.setDraftPriority(-5)
        assertEquals(0, vm.priorityEdit.value?.priority)
    }

    @Test
    fun cancelPriority_savesNothing() {
        val vm = viewModel()
        vm.requestPriorityChange(mode)
        vm.setDraftPriority(80)

        vm.cancelPriority()

        assertNull(vm.priorityEdit.value)
        coVerify(exactly = 0) { repository.updateMode(any()) }
    }

    @Test
    fun confirmPriority_modeGone_savesNothing() {
        every { repository.getModeByIdNow(1L) } returns null
        val vm = viewModel()
        vm.requestPriorityChange(mode)
        vm.setDraftPriority(80)

        vm.confirmPriority()

        assertNull(vm.priorityEdit.value)
        coVerify(exactly = 0) { repository.updateMode(any()) }
    }

    @Test
    fun confirmPriority_unchanged_savesNothing() {
        val vm = viewModel()
        vm.requestPriorityChange(mode)

        vm.confirmPriority()

        coVerify(exactly = 0) { repository.updateMode(any()) }
    }

    private val groupItem = ModeListItem(mode, true, listOf(ExclusivityGroup(id = 100L, name = "Context")))

    @Test
    fun requestGroups_startsWithModesCurrentGroups() {
        val vm = viewModel()
        vm.requestGroups(groupItem)

        assertEquals(setOf(100L), vm.groupsEdit.value?.selected)
        assertEquals(setOf(100L), vm.groupsEdit.value?.original)
    }

    @Test
    fun applyGroups_savesNewSelection() {
        val vm = viewModel()
        vm.requestGroups(groupItem)
        vm.toggleDraftGroup(100L)
        vm.toggleDraftGroup(200L)
        coVerify(exactly = 0) { repository.updateModeGroups(any(), any()) }

        vm.applyGroups()

        coVerify(exactly = 1) { repository.updateModeGroups(1L, listOf(200L)) }
        assertNull(vm.groupsEdit.value)
    }

    @Test
    fun applyGroups_unchanged_savesNothing() {
        val vm = viewModel()
        vm.requestGroups(groupItem)

        vm.applyGroups()

        coVerify(exactly = 0) { repository.updateModeGroups(any(), any()) }
    }

    @Test
    fun cancelGroups_savesNothing() {
        val vm = viewModel()
        vm.requestGroups(groupItem)
        vm.toggleDraftGroup(200L)

        vm.cancelGroups()

        assertNull(vm.groupsEdit.value)
        coVerify(exactly = 0) { repository.updateModeGroups(any(), any()) }
    }

    @Test
    fun createDraftGroup_selectsNewGroupWithoutWriting() {
        val vm = viewModel()
        vm.requestGroups(groupItem)

        vm.createDraftGroup("New")

        val edit = vm.groupsEdit.value!!
        assertEquals(listOf("New"), edit.newGroups.map { it.name })
        assertEquals(setOf(100L, edit.newGroups[0].id), edit.selected)
        coVerify(exactly = 0) { repository.getOrCreateGroupByName(any()) }
    }

    @Test
    fun createDraftGroup_existingName_selectsThatGroup() {
        every { repository.getAllGroups() } returns flowOf(listOf(ExclusivityGroup(id = 200L, name = "Place")))
        val vm = viewModel()
        vm.requestGroups(groupItem)

        vm.createDraftGroup("place")

        assertEquals(setOf(100L, 200L), vm.groupsEdit.value?.selected)
        assertEquals(emptyList<ExclusivityGroup>(), vm.groupsEdit.value?.newGroups)
    }

    @Test
    fun applyGroups_createsNewGroupThenSaves() {
        coEvery { repository.getOrCreateGroupByName("New") } returns 300L
        val vm = viewModel()
        vm.requestGroups(groupItem)
        vm.createDraftGroup("New")

        vm.applyGroups()

        coVerifyOrder {
            repository.getOrCreateGroupByName("New")
            repository.updateModeGroups(1L, listOf(100L, 300L))
        }
    }

    @Test
    fun applyGroups_newGroupUnticked_isNeverCreated() {
        val vm = viewModel()
        vm.requestGroups(groupItem)
        vm.createDraftGroup("New")
        vm.toggleDraftGroup(vm.groupsEdit.value!!.newGroups[0].id)

        vm.applyGroups()

        coVerify(exactly = 0) { repository.getOrCreateGroupByName(any()) }
        coVerify(exactly = 0) { repository.updateModeGroups(any(), any()) }
    }

    @Test
    fun cancelGroups_afterCreate_writesNothing() {
        val vm = viewModel()
        vm.requestGroups(groupItem)
        vm.createDraftGroup("New")

        vm.cancelGroups()

        coVerify(exactly = 0) { repository.getOrCreateGroupByName(any()) }
        coVerify(exactly = 0) { repository.updateModeGroups(any(), any()) }
    }

    @Test
    fun applyGroups_modeGone_savesNothing() {
        every { repository.getModeByIdNow(1L) } returns null
        val vm = viewModel()
        vm.requestGroups(groupItem)
        vm.toggleDraftGroup(200L)

        vm.applyGroups()

        coVerify(exactly = 0) { repository.updateModeGroups(any(), any()) }
    }
}
