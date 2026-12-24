package dev.trackforge.player.feature.folders

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootAvailability
import dev.trackforge.player.core.model.RootType

/** §19.1 Music roots list-editor: add/remove/reorder SAF trees; per-root enable and watch. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicRootsScreen(
    onBack: () -> Unit,
    viewModel: RootsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val roots by viewModel.roots.collectAsState()
    var pendingType by remember { mutableStateOf(RootType.MAIN) }
    var showPlex by rememberSaveable { mutableStateOf(false) }
    var repickRootId by remember { mutableStateOf<Long?>(null) }

    // §5 R5-06: re-pick rebinds the existing root row (and its files, by relPath).
    val repickLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val rootId = repickRootId
        repickRootId = null
        if (uri != null && rootId != null) {
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess
            if (granted) viewModel.repickRoot(rootId, uri.toString())
        }
    }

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

    if (showPlex) {
        PlexScreen(onBack = { showPlex = false })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Music folders") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "Choose folders TrackForge can access. Music is scanned automatically when you add a folder. " +
                        "Use Instrumentals or Stems for alternate versions, not your original songs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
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
                            label = { Text(MusicRoots.typeLabel(type)) },
                        )
                    }
                }
                Button(onClick = { pickerLauncher.launch(null) }) {
                    Text("Add folder…")
                }
                OutlinedButton(onClick = { showPlex = true }) {
                    Text("Add from a Plex server…")
                }
            }
            if (roots.isEmpty()) {
                item {
                    Text(
                        "No music folders yet.",
                        modifier = Modifier.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                itemsIndexed(roots, key = { _, root -> root.id }) { index, root ->
                    MusicRootRow(
                        root = root,
                        index = index,
                        lastIndex = roots.lastIndex,
                        onType = { viewModel.setRootType(root.id, it) },
                        onEnabled = { viewModel.setEnabled(root.id, it) },
                        onWatch = { viewModel.setWatch(root.id, it) },
                        onMove = { from, to -> viewModel.move(from, to) },
                        onRemove = { viewModel.removeRoot(root.id) },
                        onRepick = {
                            if (PlexUris.isPlex(root.treeUri)) {
                                showPlex = true
                            } else {
                                repickRootId = root.id
                                repickLauncher.launch(Uri.parse(root.treeUri))
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicRootRow(
    root: Root,
    index: Int,
    lastIndex: Int,
    onType: (RootType) -> Unit,
    onEnabled: (Boolean) -> Unit,
    onWatch: (Boolean) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: () -> Unit,
    onRepick: () -> Unit,
) {
    val onPlex = PlexUris.isPlex(root.treeUri)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Text(
            MusicRoots.typeLabel(root.type),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            MusicRoots.displayLabel(root.treeUri),
            style = MaterialTheme.typography.bodyLarge,
        )
        // §19.1 per-root availability chip (OK / Access lost / Unmounted) with Re-pick.
        if (root.availability != RootAvailability.OK) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistChip(
                    onClick = onRepick,
                    label = {
                        Text(
                            when (root.availability) {
                                RootAvailability.PERMISSION_LOST -> if (onPlex) "Signed out" else "Access lost"
                                RootAvailability.UNMOUNTED -> if (onPlex) "Server unreachable" else "Unmounted"
                                RootAvailability.OK -> "OK"
                            },
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        labelColor = MaterialTheme.colorScheme.error,
                    ),
                )
                TextButton(onClick = onRepick) { Text(if (onPlex) "Plex sign-in" else "Re-pick") }
            }
        }
        Text(
            MusicRoots.displayLocation(root.treeUri),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RootType.entries.forEach { type ->
                FilterChip(
                    selected = root.type == type,
                    onClick = { onType(type) },
                    label = { Text(MusicRoots.typeLabel(type)) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Enabled", style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = root.enabled,
                onCheckedChange = onEnabled,
                modifier = Modifier.padding(start = 4.dp, end = 12.dp),
            )
            // A server folder sends no change events (BN-460).
            if (!onPlex) {
                Text("Watch", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = root.watch,
                    onCheckedChange = onWatch,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            IconButton(
                onClick = { onMove(index, index - 1) },
                enabled = index > 0,
            ) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
            }
            IconButton(
                onClick = { onMove(index, index + 1) },
                enabled = index < lastIndex,
            ) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down")
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Filled.Delete, contentDescription = "Remove")
            }
        }
    }
}
