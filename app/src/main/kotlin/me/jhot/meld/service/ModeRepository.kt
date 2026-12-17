package me.jhot.meld.service

import me.jhot.meld.data.db.dao.ActiveModeDao
import me.jhot.meld.data.db.dao.ExclusivityGroupDao
import me.jhot.meld.data.db.dao.ModeDao
import me.jhot.meld.data.model.ActiveMode
import me.jhot.meld.data.model.ExclusivityGroup
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.withoutSuspendedApps
import me.jhot.meld.domain.ModeResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Outcome of [ModeRepository.toggleMode]: the mode's name and the state it ended up in. */
data class ToggleResult(val name: String, val active: Boolean)

class ModeRepository(
    private val modeDao: ModeDao,
    private val activeModeDao: ActiveModeDao,
    private val exclusivityGroupDao: ExclusivityGroupDao,
    private val settingsApplier: SettingsApplier,
    scope: CoroutineScope,
    private val notifier: ModesChangedNotifier = ModesChangedNotifier.None,
) {

    private val lock = Mutex()

    /** Effective mode names last handed to [notifier]; null until the first resolve in this process. */
    private var lastSent: List<String>? = null

    val modesWithActiveState: StateFlow<List<Pair<Mode, Boolean>>> =
        combine(modeDao.getAll(), activeModeDao.getActiveModeIds()) { modes, activeIds ->
            modes.map { mode -> mode to (mode.id in activeIds) }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun getModeByIdNow(id: Long): Mode? =
        modesWithActiveState.value.firstOrNull { (mode, _) -> mode.id == id }?.first

    suspend fun addToContext(modeName: String) = lock.withLock {
        val mode = modeDao.getByName(modeName) ?: return@withLock
        activeModeDao.insert(ActiveMode(modeId = mode.id))
        resolveAndApplyLocked()
    }

    suspend fun removeFromContext(modeName: String) = lock.withLock {
        val mode = modeDao.getByName(modeName) ?: return@withLock
        activeModeDao.deleteByModeId(mode.id)
        resolveAndApplyLocked()
    }

    suspend fun setModeActive(modeId: Long, active: Boolean) = lock.withLock {
        if (active) {
            activeModeDao.insert(ActiveMode(modeId = modeId))
        } else {
            activeModeDao.deleteByModeId(modeId)
        }
        resolveAndApplyLocked()
    }

    /**
     * Flips [modeId] in one critical section and returns its new state, or null for an unknown or
     * Default mode. Concurrent toggles serialize, so each one sees the previous one's write.
     */
    suspend fun toggleMode(modeId: Long): ToggleResult? = lock.withLock {
        val mode = modeDao.getById(modeId) ?: return@withLock null
        if (mode.isDefault) return@withLock null
        val active = modeId in activeModeDao.getActiveModeIds().first()
        if (active) {
            activeModeDao.deleteByModeId(modeId)
        } else {
            activeModeDao.insert(ActiveMode(modeId = modeId))
        }
        resolveAndApplyLocked()
        ToggleResult(name = mode.name, active = !active)
    }

    private class Snapshot(val allModes: List<Mode>, val effective: List<Mode>)

    private suspend fun loadSnapshot(): Snapshot {
        val (allModes, activeIds, crossRefs) = combine(
            modeDao.getAll(),
            activeModeDao.getActiveModeIds(),
            exclusivityGroupDao.getAllCrossRefs(),
        ) { modes, ids, refs -> Triple(modes, ids, refs) }.first()
        val modeGroupIds = crossRefs.groupBy({ it.modeId }, { it.groupId })
        return Snapshot(allModes, ModeResolver.effectiveModes(allModes, activeIds, modeGroupIds))
    }

    suspend fun resolveAndApply() = lock.withLock {
        resolveAndApplyLocked()
    }

    /** Sets the effective media volume again if the effective modes ask for it on headphone connect. */
    suspend fun reapplyHeadphoneVolume(stillConnected: () -> Boolean) = lock.withLock {
        val snapshot = loadSnapshot()
        // Loading suspends, so the headphones may have gone since the caller last looked.
        if (!stillConnected()) return@withLock
        settingsApplier.reapplyHeadphoneVolume(
            ModeResolver.settingsFor(snapshot.allModes, snapshot.effective),
        )
    }

    private suspend fun resolveAndApplyLocked() {
        val snapshot = loadSnapshot()
        settingsApplier.apply(ModeResolver.settingsFor(snapshot.allModes, snapshot.effective))
        // Notify only after settings applied, inside the lock, so broadcasts stay ordered with
        // the state they describe. A failed apply leaves lastSent alone so the next resolve retries.
        val names = snapshot.effective.map { it.name }.sorted()
        if (names != lastSent) {
            notifier.onChanged(names)
            lastSent = names
        }
    }

    /** Names of modes whose settings are in effect, alphabetical, Default excluded. */
    suspend fun effectiveModeNames(): List<String> = loadSnapshot().effective.map { it.name }.sorted()

    /** Names of all non-default modes, alphabetical. */
    suspend fun allModeNames(): List<String> =
        modeDao.getAll().first().filter { !it.isDefault }.map { it.name }.sorted()

    suspend fun insertMode(mode: Mode): Long = modeDao.insert(mode)

    suspend fun updateMode(mode: Mode) {
        modeDao.update(mode)
        resolveAndApply()
    }

    suspend fun updateModeGroups(modeId: Long, groupIds: List<Long>) {
        exclusivityGroupDao.setModeGroups(modeId, groupIds)
        resolveAndApply()
    }

    suspend fun deleteMode(mode: Mode) = lock.withLock {
        activeModeDao.deleteByModeId(mode.id)
        exclusivityGroupDao.setModeGroups(mode.id, emptyList())
        modeDao.deleteSafe(mode)
        resolveAndApplyLocked()
    }

    fun getAllModes(): Flow<List<Mode>> = modeDao.getAll()

    fun getAllGroups(): Flow<List<ExclusivityGroup>> = exclusivityGroupDao.getAllGroups()

    fun getGroupIdsPerMode(): Flow<Map<Long, List<Long>>> =
        exclusivityGroupDao.getAllCrossRefs().map { refs -> refs.groupBy({ it.modeId }, { it.groupId }) }

    suspend fun getGroupsForMode(modeId: Long): List<ExclusivityGroup> =
        exclusivityGroupDao.getGroupsForModeOnce(modeId)

    suspend fun getOrCreateGroupByName(name: String): Long =
        exclusivityGroupDao.getOrCreateGroupByName(name)

    suspend fun renameGroup(groupId: Long, name: String) = exclusivityGroupDao.renameGroup(groupId, name)

    suspend fun deleteGroup(groupId: Long) {
        exclusivityGroupDao.deleteGroup(groupId)
        // Dropping a group can promote group losers into the effective set.
        resolveAndApply()
    }

    suspend fun importModes(modes: List<Mode>, modeGroupNames: Map<String, List<String>> = emptyMap()) = lock.withLock {
        val persisted = modes.map { mode ->
            if (mode.isDefault) mode.copy(settings = mode.settings.withoutSuspendedApps()) else mode
        }
        modeDao.replaceByName(persisted)
        for (mode in modes) {
            val importedMode = modeDao.getByName(mode.name) ?: continue
            val groupIds = modeGroupNames[mode.name].orEmpty().map { exclusivityGroupDao.getOrCreateGroupByName(it) }
            exclusivityGroupDao.setModeGroups(importedMode.id, groupIds)
        }
        exclusivityGroupDao.deleteOrphanedCrossRefs()
        exclusivityGroupDao.deleteGroupsWithNoMembers()
        resolveAndApplyLocked()
    }
}
