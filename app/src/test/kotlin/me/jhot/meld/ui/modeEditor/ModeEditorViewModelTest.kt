package me.jhot.meld.ui.modeEditor

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeSettings
import me.jhot.meld.service.ModeRepository
import me.jhot.meld.service.PermissionChecker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModeEditorViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
    }

    private fun mode(id: Long, name: String) =
        Mode(id = id, name = name, priority = 50)

    private fun viewModel(modes: List<Mode> = emptyList()): ModeEditorViewModel {
        val repository = mockk<ModeRepository> {
            every { getAllModes() } returns flowOf(modes)
            every { getModeByIdNow(any()) } answers { modes.find { it.id == firstArg<Long>() } }
            every { getAllGroups() } returns flowOf(emptyList())
            coEvery { getGroupsForMode(any()) } returns emptyList()
        }
        val permissionChecker = mockk<PermissionChecker> {
            every { canWriteSecureSettings() } returns false
        }
        return ModeEditorViewModel(repository, permissionChecker, maxMediaVolume = 15, maxNotificationVolume = 7)
    }

    @Test
    fun nameConflict_isFalse_whenNameFieldIsBlank() {
        val vm = viewModel(modes = listOf(mode(1L, "Work")))
        assertFalse(vm.nameConflict.value)
    }

    @Test
    fun nameConflict_isFalse_whenNewModeNameIsUnique() {
        val vm = viewModel(modes = listOf(mode(1L, "Work")))
        vm.updateName("Home")
        assertFalse(vm.nameConflict.value)
    }

    @Test
    fun nameConflict_isTrue_whenNewModeNameMatchesExisting_exactCase() {
        val vm = viewModel(modes = listOf(mode(1L, "Work")))
        vm.updateName("Work")
        assertTrue(vm.nameConflict.value)
    }

    @Test
    fun nameConflict_isTrue_whenNewModeNameMatchesExisting_differentCase() {
        val vm = viewModel(modes = listOf(mode(1L, "Work")))
        vm.updateName("work")
        assertTrue(vm.nameConflict.value)
    }

    @Test
    fun nameConflict_isFalse_whenEditingModeWithUnchangedName() {
        val existing = mode(1L, "Work")
        val vm = viewModel(modes = listOf(existing))
        vm.loadMode(1L)
        assertFalse(vm.nameConflict.value)
    }

    @Test
    fun nameConflict_isTrue_whenEditingModeChangesNameToExistingName() {
        val work = mode(1L, "Work")
        val home = mode(2L, "Home")
        val vm = viewModel(modes = listOf(work, home))
        vm.loadMode(1L)
        vm.updateName("Home")
        assertTrue(vm.nameConflict.value)
    }

    @Test
    fun nameConflict_isFalse_whenEditingModeChangesNameToNewUniqueName() {
        val work = mode(1L, "Work")
        val vm = viewModel(modes = listOf(work))
        vm.loadMode(1L)
        vm.updateName("Office")
        assertFalse(vm.nameConflict.value)
    }

    @Test
    fun save_doesNotCallRepository_whenNameConflictIsTrue() {
        val repository = mockk<ModeRepository>(relaxed = true) {
            every { getAllModes() } returns flowOf(listOf(mode(1L, "Work")))
            every { getAllGroups() } returns flowOf(emptyList())
        }
        val permissionChecker = mockk<PermissionChecker> {
            every { canWriteSecureSettings() } returns false
        }
        val vm = ModeEditorViewModel(repository, permissionChecker, maxMediaVolume = 15, maxNotificationVolume = 7)
        vm.updateName("Work")
        vm.save()
        coVerify(exactly = 0) { repository.insertMode(any()) }
        coVerify(exactly = 0) { repository.updateMode(any()) }
    }

    @Test
    fun save_keepsShowAsShortcut() {
        val existing = Mode(id = 1L, name = "Focus", priority = 50, showAsShortcut = true)
        val repository = mockk<ModeRepository>(relaxed = true) {
            every { getAllModes() } returns flowOf(listOf(existing))
            every { getModeByIdNow(1L) } returns existing
            every { getAllGroups() } returns flowOf(emptyList())
        }
        val permissionChecker = mockk<PermissionChecker> {
            every { canWriteSecureSettings() } returns false
        }
        val vm = ModeEditorViewModel(repository, permissionChecker, maxMediaVolume = 15, maxNotificationVolume = 7)

        vm.loadMode(1L)
        vm.updateName("New")
        vm.save()

        coVerify(exactly = 1) {
            repository.updateMode(match { it.id == 1L && it.name == "New" && it.showAsShortcut })
        }
    }

    @Test
    fun loadMode_populatesDraftSynchronously_whenCachedModeExists() {
        val existing = mode(1L, "Focus")
        val vm = viewModel(modes = listOf(existing))
        vm.loadMode(1L)
        assertEquals(existing, vm.draft.value)
        assertEquals(false, vm.isNew)
    }

    @Test
    fun defaultMode_isDefaultModeIsTrue_soSectionIsHidden() {
        val defaultMode = Mode(id = 1L, name = "Default", isDefault = true, priority = 50)
        val vm = viewModel(modes = listOf(defaultMode))
        vm.loadMode(1L)
        assertTrue(vm.isDefaultMode)
    }

    @Test
    fun toggleBlockedApp_adds_thenRemoves() {
        val vm = viewModel()
        vm.toggleBlockedApp("com.example.one")
        vm.toggleBlockedApp("com.example.two")
        assertEquals(listOf("com.example.one", "com.example.two"), vm.draft.value.settings.suspendedApps)

        vm.toggleBlockedApp("com.example.one")
        assertEquals(listOf("com.example.two"), vm.draft.value.settings.suspendedApps)
    }

    @Test
    fun toggleBlockedApp_keepsListDistinct() {
        val vm = viewModel()
        vm.updateSettings(ModeSettings(suspendedApps = listOf("com.example.one", "com.example.one")))

        vm.toggleBlockedApp("com.example.two")

        assertEquals(listOf("com.example.one", "com.example.two"), vm.draft.value.settings.suspendedApps)
    }

    @Test
    fun toggleBlockedApp_toNullWhenListBecomesEmpty() {
        val vm = viewModel()
        vm.toggleBlockedApp("com.example.one")

        vm.toggleBlockedApp("com.example.one")

        assertNull(vm.draft.value.settings.suspendedApps)
    }
}
