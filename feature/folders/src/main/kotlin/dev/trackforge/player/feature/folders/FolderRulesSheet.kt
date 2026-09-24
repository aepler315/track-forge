package dev.trackforge.player.feature.folders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.trackforge.player.core.data.folders.FolderRules
import dev.trackforge.player.core.model.Folder
import dev.trackforge.player.core.model.FolderFlag
import dev.trackforge.player.core.model.TagMaskField
import dev.trackforge.player.core.model.hasFlag

/** Long-press / Settings Folder Rules sheet: 5 flags × recursive + tag-mask (§18.2 / §19.1). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderRulesSheet(
    folder: Folder,
    onDismiss: () -> Unit,
    onSetFlag: (FolderFlag, Boolean) -> Unit,
    onSetRecursive: (FolderFlag, Boolean) -> Unit,
    onSetTagFieldEnabled: (TagMaskField, Boolean) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            Text("Folder Rules", style = MaterialTheme.typography.titleLarge)
            Text(
                folder.relPath.ifBlank { "(root)" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            Text("Flags", style = MaterialTheme.typography.titleSmall)
            FolderFlag.entries.forEach { flag ->
                FlagRow(
                    title = FolderRules.flagTitle(flag),
                    checked = folder.flags.hasFlag(flag),
                    recursive = folder.flagsRecursive.hasFlag(flag),
                    onChecked = { onSetFlag(flag, it) },
                    onRecursive = { onSetRecursive(flag, it) },
                )
            }
            Text(
                "Tag mask",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                "Off = derive from the folder path / file name instead of the embedded tag.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            TagMaskField.entries.forEach { field ->
                SwitchRow(
                    title = FolderRules.tagFieldTitle(field),
                    checked = field !in folder.disabledTagFields,
                    onChecked = { onSetTagFieldEnabled(field, it) },
                )
            }
        }
    }
}

@Composable
private fun FlagRow(
    title: String,
    checked: Boolean,
    recursive: Boolean,
    onChecked: (Boolean) -> Unit,
    onRecursive: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        SwitchRow(title = title, checked = checked, onChecked = onChecked)
        SwitchRow(
            title = "Apply to subfolders",
            checked = recursive,
            onChecked = onRecursive,
            indented = true,
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    indented: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indented) 16.dp else 0.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}
