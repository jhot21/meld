package me.jhot.meld.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.jhot.meld.service.AndroidDenySource
import me.jhot.meld.service.AndroidInstalledApps
import me.jhot.meld.service.AppEntry
import me.jhot.meld.service.BlockDenyList
import me.jhot.meld.service.buildPickerEntries

private sealed interface PickerState {
    data object Loading : PickerState
    data object Unavailable : PickerState
    data class Ready(val installed: List<AppEntry>, val denied: Set<String>) : PickerState
}

/** Selected apps plus a searchable picker of launchable apps. Fails open when the deny-list cannot be resolved. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlockAppsSection(
    selected: List<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    var state by remember { mutableStateOf<PickerState>(PickerState.Loading) }
    LaunchedEffect(context) {
        val loaded = withContext(Dispatchers.IO) {
            try {
                val denied = BlockDenyList(AndroidDenySource(context)).protectedSet()
                if (denied == null) {
                    PickerState.Unavailable
                } else {
                    PickerState.Ready(AndroidInstalledApps(context).launchableApps(), denied)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PickerState.Unavailable
            }
        }
        state = loaded
    }
    var showPicker by remember { mutableStateOf(false) }

    when (val current = state) {
        PickerState.Loading -> Unit
        PickerState.Unavailable -> Text(
            "Can't tell which apps are essential, so app blocking is unavailable right now.",
            style = MaterialTheme.typography.bodyMedium,
        )
        is PickerState.Ready -> Column(modifier = modifier) {
            val blockedCount = selected.count { it !in current.denied }
            Text(
                if (blockedCount == 1) "1 app to block" else "$blockedCount apps to block",
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = { showPicker = true }) { Text("Choose apps") }

            if (showPicker) {
                ModalBottomSheet(
                    onDismissRequest = { showPicker = false },
                    // No half-height stop, so scrolling the list never has the sheet to drag first.
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                ) {
                    AppPickerSheet(
                        installed = current.installed,
                        denied = current.denied,
                        selected = selected,
                        onToggle = onToggle,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppPickerSheet(
    installed: List<AppEntry>,
    denied: Set<String>,
    selected: List<String>,
    onToggle: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    // This composable leaves composition when the sheet closes, so this is the selection at open time.
    val selectedAtOpen = remember { selected }
    val entries = buildPickerEntries(installed, selectedAtOpen, denied, query)

    Column(
        modifier = Modifier
            .keepDragsFromSheet()
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Text("Block apps", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search apps") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
        if (entries.isEmpty()) {
            Text(
                "No matching apps",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 32.dp),
            )
        } else {
            // weight lets the list shrink in short windows instead of running off the bottom.
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 400.dp)
                    .padding(bottom = 32.dp),
            ) {
                items(entries, key = { it.packageName }) { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggle(entry.packageName) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = entry.packageName in selected, onCheckedChange = null)
                        Text(
                            text = if (entry.installed) entry.label else "${entry.packageName} (not installed)",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Stops swipes on the sheet's content, including list overscroll and flings, from dragging the sheet
 * shut. The drag handle sits outside the content, so it and a tap on the scrim still close it.
 */
@Composable
private fun Modifier.keepDragsFromSheet(): Modifier {
    val swallowLeftovers = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
            override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
        }
    }
    return nestedScroll(swallowLeftovers)
        .draggable(rememberDraggableState {}, Orientation.Vertical)
}
