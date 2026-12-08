package me.jhot.meld.service

import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.jhot.meld.data.db.dao.ActiveModeDao
import me.jhot.meld.data.db.dao.ExclusivityGroupDao
import me.jhot.meld.data.db.dao.ModeDao
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeExclusivityGroupCrossRef
import me.jhot.meld.data.model.ModeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ModeRepositoryImportTest {

    private val testScope = TestScope(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        testScope.cancel()
    }

    private fun repository(
        modeDao: ModeDao,
        activeModeDao: ActiveModeDao = mockk(relaxed = true) {
            every { getActiveModeIds() } returns flowOf(emptySet())
        },
        exclusivityGroupDao: ExclusivityGroupDao = mockk(relaxed = true) {
            every { getAllCrossRefs() } returns flowOf(emptyList())
        },
        settingsApplier: SettingsApplier = mockk(relaxed = true),
    ) = ModeRepository(modeDao, activeModeDao, exclusivityGroupDao, settingsApplier, testScope)

    @Test
    fun importModes_callsReplaceByName_withConvertedModeEntities() = runTest {
        val modeDao = mockk<ModeDao>(relaxed = true) {
            every { getAll() } returns flowOf(emptyList())
        }
        val repo = repository(modeDao)

        val modes = listOf(
            Mode(name = "Work", priority = 50, settings = ModeSettings(brightness = 200)),
            Mode(name = "Default", isDefault = true, priority = 0),
        )
        repo.importModes(modes)

        coVerify {
            modeDao.replaceByName(match { list ->
                list.size == 2 &&
                list.any { it.name == "Work" && it.priority == 50 } &&
                list.any { it.name == "Default" && it.isDefault }
            })
        }
    }

    @Test
    fun importModes_triggersResolveAndApply() = runTest {
        val modeDao = mockk<ModeDao>(relaxed = true) {
            every { getAll() } returns flowOf(emptyList())
        }
        val settingsApplier = mockk<SettingsApplier>(relaxed = true)
        val repo = repository(modeDao, settingsApplier = settingsApplier)

        repo.importModes(listOf(Mode(name = "Work", priority = 50)))

        coVerify { settingsApplier.apply(any()) }
    }

    private fun storeRepository(store: FakeStore) =
        ModeRepository(store.modeDao, store.activeDao, store.groupDao, mockk(relaxed = true), testScope)

    @Test
    fun importModes_overwriteByName_keepsIdCreatedAtAndActiveState() = runTest {
        val store = FakeStore()
        val existing = store.addMode("Work", 50).copy(createdAt = 1000L)
        store.modes.value = listOf(existing)
        store.active.value = listOf(existing.id)
        val repo = storeRepository(store)

        repo.importModes(listOf(Mode(name = "Work", priority = 80)))

        val imported = store.modes.value.single { it.name == "Work" }
        assertEquals(existing.id, imported.id)
        assertEquals(1000L, imported.createdAt)
        assertEquals(80, imported.priority)
        assertTrue("active state must survive the overwrite", existing.id in store.active.value)
    }

    @Test
    fun importModes_overwriteWithoutGroups_clearsMembership() = runTest {
        val store = FakeStore()
        val work = store.addMode("Work", 50)
        val groupId = store.addGroup("Context")
        store.join(work, groupId)
        val repo = storeRepository(store)

        repo.importModes(listOf(Mode(name = "Work", priority = 80)))

        assertFalse("cross refs for the overwritten mode must be gone", store.refs.value.any { it.modeId == work.id })
        assertTrue("group left with no members must be gone", store.groups.value.none { it.id == groupId })
    }

    @Test
    fun importModes_stripsSuspendedAppsFromDefaultMode() = runTest {
        val store = FakeStore()
        val repo = storeRepository(store)

        repo.importModes(
            listOf(
                Mode(
                    name = "Default",
                    isDefault = true,
                    priority = 0,
                    settings = ModeSettings(suspendedApps = listOf("com.example.a")),
                ),
                Mode(
                    name = "Work",
                    priority = 50,
                    settings = ModeSettings(suspendedApps = listOf("com.example.b")),
                ),
            )
        )

        val default = store.modes.value.single { it.isDefault }
        assertNull("Default mode must not carry suspendedApps", default.settings.suspendedApps)
        val work = store.modes.value.single { it.name == "Work" }
        assertEquals(listOf("com.example.b"), work.settings.suspendedApps)
    }

    @Test
    fun importModes_removesOrphanedCrossRefs() = runTest {
        val store = FakeStore()
        val groupId = store.addGroup("Context")
        store.refs.value = listOf(ModeExclusivityGroupCrossRef(modeId = 999L, groupId = groupId))
        val repo = storeRepository(store)

        repo.importModes(listOf(Mode(name = "Work", priority = 50)))

        assertTrue("refs pointing at a missing mode must be gone", store.refs.value.none { it.modeId == 999L })
    }
}
