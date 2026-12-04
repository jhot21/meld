package me.jhot.meld.ui.modeList

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import me.jhot.meld.data.model.ExclusivityGroup
import me.jhot.meld.ui.components.ExclusivityGroupsSection
import me.jhot.meld.ui.components.PrioritySlider
import me.jhot.meld.ui.navigation.MeldBottomBar
import me.jhot.meld.ui.navigation.Tab
import me.jhot.meld.ui.navigation.navigateToTab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModeListScreen(navController: NavController) {
    val viewModel: ModeListViewModel = viewModel(factory = ModeListViewModel.Factory)

    val modes by viewModel.modesWithActiveState.collectAsState()
    val defaultMode by viewModel.defaultMode.collectAsState()
    val anyPermissionMissing by viewModel.anyPermissionMissing.collectAsState()
    val bannerDismissed by viewModel.bannerDismissed.collectAsState()
    val pendingDeleteMode by viewModel.pendingDeleteMode.collectAsState()
    val priorityEdit by viewModel.priorityEdit.collectAsState()
    val groupsEdit by viewModel.groupsEdit.collectAsState()
    val allGroups by viewModel.allGroups.collectAsState()
    val shortcutSlotsFull by viewModel.shortcutSlotsFull.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.checkPermissions()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Delete confirmation dialog
    pendingDeleteMode?.let { mode ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text("Delete ${mode.name}?") },
            text = { Text("This mode will be permanently deleted.") },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelDelete) { Text("Cancel") }
            },
        )
    }

    priorityEdit?.let { edit ->
        AlertDialog(
            onDismissRequest = viewModel::cancelPriority,
            title = { Text(edit.modeName) },
            text = { PrioritySlider(priority = edit.priority, onPriorityChange = viewModel::setDraftPriority) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPriority) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelPriority) { Text("Cancel") }
            },
        )
    }

    groupsEdit?.let { edit ->
        GroupsSheet(
            edit = edit,
            allGroups = allGroups + edit.newGroups,
            onToggle = viewModel::toggleDraftGroup,
            onCreate = viewModel::createDraftGroup,
            onApply = viewModel::applyGroups,
            onCancel = viewModel::cancelGroups,
        )
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Meld") }) },
        bottomBar = { MeldBottomBar(navController, Tab.MODES) },
        floatingActionButton = {
            FloatingActionButton(onClick = { navController.navigate("modeEditor") }) {
                Icon(Icons.Default.Add, contentDescription = "Create mode")
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
            // Permission banner
            if (anyPermissionMissing && !bannerDismissed) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Some permissions are missing — settings may not apply.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { navController.navigateToTab(Tab.SETTINGS) }) {
                            Text("Fix")
                        }
                        IconButton(onClick = viewModel::dismissBanner) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                // Bottom padding lets the last row scroll clear of the FAB.
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (modes.isEmpty()) {
                    item {
                        Text(
                            "No modes yet — tap + to create your first mode.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        )
                    }
                }
                itemsIndexed(modes, key = { _, item -> item.mode.id }) { index, item ->
                    ModeListEntry(
                        item = item,
                        shape = groupedShape(first = index == 0, last = index == modes.lastIndex),
                        onClick = { navController.navigate("modeEditor?modeId=${item.mode.id}") },
                        onToggle = { viewModel.toggleActive(item.mode.id, item.isActive) },
                        onDelete = { viewModel.requestDelete(item.mode) },
                        onManageGroups = { viewModel.requestGroups(item) },
                        onChangePriority = { viewModel.requestPriorityChange(item.mode) },
                        maxShortcuts = viewModel.maxShortcuts,
                        shortcutSlotsFull = shortcutSlotsFull,
                        onSetShortcut = { show -> viewModel.setShowAsShortcut(item.mode.id, show) },
                    )
                }
                defaultMode?.let { mode ->
                    item(key = mode.id) {
                        ModeRow(
                            title = mode.name,
                            subtitle = "Always active",
                            shape = groupedShape(first = true, last = true),
                            onClick = { navController.navigate("modeEditor?modeId=${mode.id}") },
                            // 14dp on top of the 2dp item spacing sets the Default row apart.
                            modifier = Modifier.padding(top = if (modes.isEmpty()) 0.dp else 14.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun groupedShape(first: Boolean, last: Boolean): Shape {
    val outer = 20.dp
    val inner = 4.dp
    val top = if (first) outer else inner
    val bottom = if (last) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

@Composable
private fun ModeListEntry(
    item: ModeListItem,
    shape: Shape,
    onClick: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onManageGroups: () -> Unit,
    onChangePriority: () -> Unit,
    maxShortcuts: Int,
    shortcutSlotsFull: Boolean,
    onSetShortcut: (Boolean) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current

    fun choose(action: () -> Unit) {
        menuOpen = false
        action()
    }

    Box {
        ModeRow(
            title = item.mode.name,
            subtitle = "Priority ${item.mode.priority}",
            shape = shape,
            groups = item.groups,
            checked = item.isActive,
            onToggle = onToggle,
            onClick = onClick,
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                menuOpen = true
            },
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            val shortcutDisabled = shortcutSlotsFull && !item.mode.showAsShortcut
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Show as shortcut")
                        if (shortcutDisabled) {
                            Text(
                                "All $maxShortcuts shortcut slots are in use",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                onClick = { choose { onSetShortcut(!item.mode.showAsShortcut) } },
                trailingIcon = if (item.mode.showAsShortcut) {
                    { Icon(Icons.Default.Check, contentDescription = "Selected") }
                } else null,
                enabled = !shortcutDisabled,
            )
            DropdownMenuItem(text = { Text("Delete") }, onClick = { choose(onDelete) })
            DropdownMenuItem(text = { Text("Manage exclusivity groups") }, onClick = { choose(onManageGroups) })
            DropdownMenuItem(text = { Text("Change priority") }, onClick = { choose(onChangePriority) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupsSheet(
    edit: GroupsEdit,
    allGroups: List<ExclusivityGroup>,
    onToggle: (Long) -> Unit,
    onCreate: (String) -> Unit,
    onApply: () -> Unit,
    onCancel: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.imePadding().padding(horizontal = 16.dp)) {
            // Only this part scrolls, so Cancel and Apply stay on screen however many groups there are.
            Column(modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(edit.modeName, style = MaterialTheme.typography.titleLarge)
                Text(
                    "Exclusivity Groups",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ExclusivityGroupsSection(
                    allGroups = allGroups,
                    selectedGroupIds = edit.selected,
                    onToggle = onToggle,
                    onCreate = onCreate,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onCancel) { Text("Cancel") }
                TextButton(onClick = onApply) { Text("Apply") }
            }
        }
    }
}
