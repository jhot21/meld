package me.jhot.meld.service

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.jhot.meld.data.db.dao.ActiveModeDao
import me.jhot.meld.data.db.dao.ExclusivityGroupDao
import me.jhot.meld.data.db.dao.ModeDao
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeSettings
import me.jhot.meld.domain.ModeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModeRepositoryTest {

    private fun mode(id: Long, name: String) =
        Mode(id = id, name = name, priority = 50)

    private fun repository(
        modes: List<Mode>,
        scope: kotlinx.coroutines.CoroutineScope,
    ): ModeRepository {
        val modeDao = mockk<ModeDao> {
            every { getAll() } returns flowOf(modes)
        }
        val activeModeDao = mockk<ActiveModeDao>(relaxed = true) {
            every { getActiveModeIds() } returns flowOf(emptySet())
        }
        val exclusivityGroupDao = mockk<ExclusivityGroupDao>(relaxed = true) {
            every { getAllCrossRefs() } returns flowOf(emptyList())
        }
        return ModeRepository(modeDao, activeModeDao, exclusivityGroupDao, mockk(relaxed = true), scope)
    }

    @Test
    fun getModeByIdNow_returnsMode_whenPresentInStateFlow() = runTest(UnconfinedTestDispatcher()) {
        val mode = mode(1L, "Focus")
        val repo = repository(listOf(mode), this)
        assertEquals(mode, repo.getModeByIdNow(1L))
    }

    @Test
    fun getModeByIdNow_returnsNull_whenIdNotPresent() = runTest(UnconfinedTestDispatcher()) {
        val repo = repository(listOf(mode(1L, "Focus")), this)
        assertNull(repo.getModeByIdNow(999L))
    }

    @Test
    fun getModeByIdNow_returnsNull_whenNoModesLoaded() = runTest(UnconfinedTestDispatcher()) {
        val repo = repository(emptyList(), this)
        assertNull(repo.getModeByIdNow(1L))
    }

    @Test
    fun reapplyHeadphoneVolume_passesEffectiveSettings() = runTest(UnconfinedTestDispatcher()) {
        val focus = mode(1L, "Focus").copy(
            settings = ModeSettings(volumeMedia = 25, reapplyVolumeOnHeadphones = true),
        )
        val applier = mockk<SettingsApplier>(relaxed = true)
        val modeDao = mockk<ModeDao> { every { getAll() } returns flowOf(listOf(focus)) }
        val activeModeDao = mockk<ActiveModeDao> { every { getActiveModeIds() } returns flowOf(setOf(1L)) }
        val groupDao = mockk<ExclusivityGroupDao> { every { getAllCrossRefs() } returns flowOf(emptyList()) }
        val repo = ModeRepository(modeDao, activeModeDao, groupDao, applier, backgroundScope)

        repo.reapplyHeadphoneVolume { true }

        verify { applier.reapplyHeadphoneVolume(ModeResolver.settingsFor(listOf(focus), listOf(focus))) }
        verify(exactly = 0) { applier.apply(any()) }
    }

    @Test
    fun reapplyHeadphoneVolume_disconnectedWhileLoading_appliesNothing() = runTest(UnconfinedTestDispatcher()) {
        val applier = mockk<SettingsApplier>(relaxed = true)
        val modeDao = mockk<ModeDao> { every { getAll() } returns flowOf(emptyList()) }
        val activeModeDao = mockk<ActiveModeDao> { every { getActiveModeIds() } returns flowOf(emptySet()) }
        val groupDao = mockk<ExclusivityGroupDao> { every { getAllCrossRefs() } returns flowOf(emptyList()) }
        val repo = ModeRepository(modeDao, activeModeDao, groupDao, applier, backgroundScope)

        repo.reapplyHeadphoneVolume { false }

        verify(exactly = 0) { applier.reapplyHeadphoneVolume(any()) }
    }
}
