package me.jhot.meld.ui.modeList

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import me.jhot.meld.MeldApplication
import me.jhot.meld.data.model.ExclusivityGroup
import me.jhot.meld.data.model.Mode
import me.jhot.meld.service.ModeRepository
import me.jhot.meld.service.PermissionChecker
import me.jhot.meld.shortcut.AndroidShortcutGateway
import me.jhot.meld.shortcut.wantsShortcut
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ModeListItem(val mode: Mode, val isActive: Boolean, val groups: List<ExclusivityGroup>)

data class PriorityEdit(val modeId: Long, val modeName: String, val priority: Int)

data class GroupsEdit(
    val modeId: Long,
    val modeName: String,
    val selected: Set<Long>,
    val original: Set<Long>,
    /** Typed in the sheet and not in the database until Apply; their ids are negative placeholders. */
    val newGroups: List<ExclusivityGroup> = emptyList(),
)

class ModeListViewModel(
    private val repository: ModeRepository,
    private val permissionChecker: PermissionChecker,
    val maxShortcuts: Int = Int.MAX_VALUE,
) : ViewModel() {

    val modesWithActiveState: StateFlow<List<ModeListItem>> =
        combine(repository.modesWithActiveState, repository.getAllGroups(), repository.getGroupIdsPerMode()) {
            list, allGroups, groupIdsPerMode ->
            val groupsById = allGroups.associateBy { it.id }
            list.filter { (mode, _) -> !mode.isDefault }
                .map { (mode, isActive) ->
                    val groups = (groupIdsPerMode[mode.id] ?: emptyList()).mapNotNull { groupsById[it] }
                    ModeListItem(mode, isActive, groups)
                }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val allGroups: StateFlow<List<ExclusivityGroup>> =
        repository.getAllGroups().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val defaultMode: StateFlow<Mode?> =
        repository.modesWithActiveState
            .map { list -> list.firstOrNull { (mode, _) -> mode.isDefault }?.first }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val shortcutSlotsFull: StateFlow<Boolean> =
        repository.modesWithActiveState
            .map { list -> list.count { (mode, _) -> mode.wantsShortcut } >= maxShortcuts }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _anyPermissionMissing = MutableStateFlow(false)
    val anyPermissionMissing: StateFlow<Boolean> = _anyPermissionMissing.asStateFlow()

    private val _bannerDismissed = MutableStateFlow(false)
    val bannerDismissed: StateFlow<Boolean> = _bannerDismissed.asStateFlow()

    private val _pendingDeleteMode = MutableStateFlow<Mode?>(null)
    val pendingDeleteMode: StateFlow<Mode?> = _pendingDeleteMode.asStateFlow()

    fun checkPermissions() {
        permissionChecker.resetSecureSettingsCache()
        _anyPermissionMissing.value = !permissionChecker.canWriteSettings() ||
            !permissionChecker.canWriteNotificationPolicy() ||
            !permissionChecker.canWriteSecureSettings()
    }

    fun toggleActive(modeId: Long, isActive: Boolean) {
        viewModelScope.launch { repository.setModeActive(modeId, !isActive) }
    }

    fun requestDelete(mode: Mode) { _pendingDeleteMode.value = mode }
    fun cancelDelete() { _pendingDeleteMode.value = null }

    fun confirmDelete() {
        val mode = _pendingDeleteMode.value ?: return
        viewModelScope.launch { repository.deleteMode(mode) }
        _pendingDeleteMode.value = null
    }

    private val _priorityEdit = MutableStateFlow<PriorityEdit?>(null)
    val priorityEdit: StateFlow<PriorityEdit?> = _priorityEdit.asStateFlow()

    fun requestPriorityChange(mode: Mode) {
        _priorityEdit.value = PriorityEdit(mode.id, mode.name, mode.priority)
    }

    fun setDraftPriority(priority: Int) {
        _priorityEdit.update { it?.copy(priority = priority.coerceIn(0, 100)) }
    }

    fun cancelPriority() { _priorityEdit.value = null }

    fun confirmPriority() {
        val edit = _priorityEdit.value ?: return
        _priorityEdit.value = null
        // Re-read so a change made while the dialog was open is not overwritten.
        val current = repository.getModeByIdNow(edit.modeId) ?: return
        if (current.priority == edit.priority) return
        viewModelScope.launch {
            repository.updateMode(current.copy(priority = edit.priority, updatedAt = System.currentTimeMillis()))
        }
    }

    fun setShowAsShortcut(modeId: Long, show: Boolean) {
        // Re-read so a change made while the menu was open is not overwritten.
        val current = repository.getModeByIdNow(modeId) ?: return
        if (current.showAsShortcut == show) return
        if (show && shortcutSlotsFull.value) return
        viewModelScope.launch {
            repository.updateMode(current.copy(showAsShortcut = show, updatedAt = System.currentTimeMillis()))
        }
    }

    private val _groupsEdit = MutableStateFlow<GroupsEdit?>(null)
    val groupsEdit: StateFlow<GroupsEdit?> = _groupsEdit.asStateFlow()

    fun requestGroups(item: ModeListItem) {
        val ids = item.groups.map { it.id }.toSet()
        _groupsEdit.value = GroupsEdit(item.mode.id, item.mode.name, selected = ids, original = ids)
    }

    fun toggleDraftGroup(groupId: Long) {
        _groupsEdit.update { edit ->
            edit?.copy(selected = if (groupId in edit.selected) edit.selected - groupId else edit.selected + groupId)
        }
    }

    fun createDraftGroup(name: String) {
        _groupsEdit.update { edit ->
            if (edit == null) return@update null
            val existing = (allGroups.value + edit.newGroups).firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (existing != null) {
                edit.copy(selected = edit.selected + existing.id)
            } else {
                val draft = ExclusivityGroup(id = -(edit.newGroups.size + 1L), name = name)
                edit.copy(selected = edit.selected + draft.id, newGroups = edit.newGroups + draft)
            }
        }
    }

    fun applyGroups() {
        val edit = _groupsEdit.value ?: return
        _groupsEdit.value = null
        if (edit.selected == edit.original || repository.getModeByIdNow(edit.modeId) == null) return
        viewModelScope.launch {
            val newNames = edit.newGroups.associate { it.id to it.name }
            val groupIds = edit.selected.map { id ->
                newNames[id]?.let { repository.getOrCreateGroupByName(it) } ?: id
            }
            repository.updateModeGroups(edit.modeId, groupIds)
        }
    }

    fun cancelGroups() { _groupsEdit.value = null }

    fun dismissBanner() { _bannerDismissed.value = true }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(get(APPLICATION_KEY)) as MeldApplication
                ModeListViewModel(app.modeRepository, app.permissionChecker, AndroidShortcutGateway(app).cap)
            }
        }
    }
}
