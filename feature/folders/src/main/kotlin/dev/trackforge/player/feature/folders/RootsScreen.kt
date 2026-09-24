package dev.trackforge.player.feature.folders

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.privacy.PrivacyAuth
import dev.trackforge.player.core.data.privacy.RevealToggleResult
import dev.trackforge.player.core.model.RootType

/**
 * Library roots: MAIN / INSTRUMENTAL / STEMS are separate SAF trees (§4 / §6).
 * Adding a Stems tree as MAIN is what floods Songs with drums/guitar files.
 */
@Composable
fun RootsScreen(
    viewModel: RootsViewModel = hiltViewModel(),
    rulesViewModel: FolderRulesViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val roots by viewModel.roots.collectAsState()
    val privacy by viewModel.privacyState.collectAsState()
    val rules by rulesViewModel.uiState.collectAsState()
    var pendingType by remember { mutableStateOf(RootType.MAIN) }
    var menuOpen by remember { mutableStateOf(false) }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            viewModel.addRoot(uri.toString(), pendingType)
        }
    }

    Scaffold { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Library roots",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = {
                                Text(if (privacy.revealed) "Hide private folders" else "Reveal private folders")
                            },
                            onClick = {
                                menuOpen = false
                                when (viewModel.toggleReveal()) {
                                    RevealToggleResult.NeedsBiometric -> {
                                        val activity = PrivacyAuth.findActivity(context)
                                        if (activity != null) {
                                            PrivacyAuth.authenticate(activity, onSuccess = { viewModel.confirmReveal() })
                                        } else {
                                            viewModel.confirmReveal()
                                        }
                                    }
                                    RevealToggleResult.Revealed, RevealToggleResult.Hidden -> Unit
                                }
                            },
                        )
                    }
                }
            }
            Text(
                text = "Main = songs you browse. Instrumentals / Stems are variants only — " +
                    "they never appear as separate library tracks. Pick the correct type before adding.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )

            Text("Add as:", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RootType.entries.forEach { type ->
                    FilterChip(
                        selected = pendingType == type,
                        onClick = { pendingType = type },
                        label = { Text(typeLabel(type)) },
                    )
                }
            }

            Button(onClick = { pickerLauncher.launch(null) }) {
                Text("Add folder…")
            }
            TextButton(onClick = viewModel::rescan) {
                Text("Rescan all roots")
            }

            Text(
                "Roots (${roots.size})",
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(roots, key = { "root-${it.id}" }) { root ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Text(
                            typeLabel(root.type),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            root.treeUri,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            RootType.entries.forEach { type ->
                                FilterChip(
                                    selected = root.type == type,
                                    onClick = { viewModel.setRootType(root.id, type) },
                                    label = { Text(typeLabel(type)) },
                                )
                            }
                        }
                    }
                }
                item {
                    Text(
                        "Folders",
                        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "Long-press a folder for flags and tag mask.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (rules.rows.isEmpty()) {
                    item {
                        Text(
                            "No folders yet — add a root and scan.",
                            modifier = Modifier.padding(vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else {
                    items(rules.rows, key = { "folder-${it.folder.id}" }) { row ->
                        FolderTreeRow(
                            row = row,
                            onClick = {
                                if (row.hasChildren) {
                                    rulesViewModel.toggleExpanded(row.folder.id)
                                } else {
                                    rulesViewModel.openRules(row.folder.id)
                                }
                            },
                            onLongClick = { rulesViewModel.openRules(row.folder.id) },
                            onToggleExpand = { rulesViewModel.toggleExpanded(row.folder.id) },
                        )
                    }
                }
            }
        }
    }
    rules.editing?.let { folder ->
        FolderRulesSheet(
            folder = folder,
            onDismiss = rulesViewModel::closeRules,
            onSetFlag = rulesViewModel::setFlag,
            onSetRecursive = rulesViewModel::setRecursive,
            onSetTagFieldEnabled = rulesViewModel::setTagFieldEnabled,
        )
    }
}

private fun typeLabel(type: RootType): String = when (type) {
    RootType.MAIN -> "Main"
    RootType.INSTRUMENTAL -> "Instrumentals"
    RootType.STEMS -> "Stems"
}
