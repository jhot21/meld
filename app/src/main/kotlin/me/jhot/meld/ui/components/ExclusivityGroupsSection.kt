package me.jhot.meld.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.jhot.meld.data.model.ExclusivityGroup

/** Group chips, the new-group field and the help button, shared by the mode editor and the mode list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExclusivityGroupsSection(
    allGroups: List<ExclusivityGroup>,
    selectedGroupIds: Set<Long>,
    onToggle: (Long) -> Unit,
    onCreate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showInfo by remember { mutableStateOf(false) }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(modifier = Modifier.weight(1f))
            IconButton(onClick = { showInfo = true }) {
                Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = "What are Exclusivity Groups?")
            }
        }
        Spacer(Modifier.height(4.dp))
        ExclusivityGroupChipRow(
            allGroups = allGroups,
            selectedGroupIds = selectedGroupIds,
            onToggle = onToggle,
            onCreate = onCreate,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (showInfo) {
        ModalBottomSheet(onDismissRequest = { showInfo = false }, sheetState = rememberModalBottomSheetState()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Exclusivity Groups", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { showInfo = false }) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }
            Text(
                "Modes in the same exclusivity group compete — only the highest-priority active one applies. " +
                    "A mode can belong to multiple groups. Modes in no group always combine with the active exclusive mode(s).",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp),
            )
        }
    }
}
