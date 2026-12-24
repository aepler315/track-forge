package dev.trackforge.player.feature.folders

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.model.RootType

/** Adds folders of the user's own Plex Media Server as music folders (BN-460). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlexScreen(onBack: () -> Unit, viewModel: PlexViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val uriHandler = LocalUriHandler.current
    // Opened once per request, also across a rotation; the button opens it again.
    var openedUrl by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.approveUrl) {
        val url = state.approveUrl
        if (url != null && url != openedUrl) {
            openedUrl = url
            runCatching { uriHandler.openUri(url) }
        }
    }
    val leave = {
        if (state.approveUrl != null) viewModel.cancelSignIn()
        onBack()
    }
    BackHandler(onBack = leave)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Plex server") },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (state.signedIn) TextButton(onClick = viewModel::signOut) { Text("Sign out") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    "Play music from a Plex Media Server on your PC. The folders must belong to a music library in Plex. " +
                        "Files stay on the PC, so it must be on while you listen.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            state.busy?.let { busy ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(busy, style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            state.error?.let { error ->
                item { Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
            val approveUrl = state.approveUrl
            if (approveUrl != null) {
                item {
                    OutlinedButton(onClick = { runCatching { uriHandler.openUri(approveUrl) } }) { Text("Open the sign-in page again") }
                    TextButton(onClick = viewModel::cancelSignIn) { Text("Cancel") }
                }
            } else if (!state.signedIn) {
                item { Button(onClick = viewModel::signIn, enabled = state.busy == null) { Text("Sign in with Plex") } }
            } else {
                serverContent(state, viewModel, onSaved = onBack)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.serverContent(
    state: PlexUiState,
    viewModel: PlexViewModel,
    onSaved: () -> Unit,
) {
    val idle = state.busy == null
    if (state.servers.size > 1) {
        item { Text("Server", style = MaterialTheme.typography.titleMedium) }
        items(state.servers, key = { "s-${it.id}" }) { server ->
            FilterChip(
                selected = server.id == state.serverId,
                onClick = { viewModel.openServer(server.id) },
                label = { Text(server.name) },
            )
        }
    }
    if (idle && state.servers.isEmpty()) {
        item { Text("No Plex server belongs to this account.", style = MaterialTheme.typography.bodyMedium) }
    }
    if (idle && state.serverId != null && state.folders.isEmpty() && state.error == null) {
        item { Text("This server has no music library.", style = MaterialTheme.typography.bodyMedium) }
    }
    if (idle && (state.error != null || state.folders.isEmpty())) {
        item { OutlinedButton(onClick = viewModel::retry) { Text("Try again") } }
    }
    if (state.folders.isNotEmpty()) {
        item {
            Text(
                "Choose what each folder holds. Instrumentals and Stems must mirror the folders of Main.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        items(state.folders, key = { it.treeUri }) { folder ->
            FolderRow(folder, enabled = idle, onType = { viewModel.setType(folder.treeUri, it) }, onExpand = { viewModel.expand(folder) })
        }
        item {
            Button(onClick = { viewModel.save(onSaved) }, enabled = idle && state.toSave.isNotEmpty()) {
                Text("Save and scan")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderRow(folder: PlexFolderChoice, enabled: Boolean, onType: (RootType?) -> Unit, onExpand: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(MusicRoots.displayLabel(folder.treeUri), style = MaterialTheme.typography.titleSmall)
        Text(
            "${folder.library}: ${folder.path}" + if (folder.added) " (added)" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // An added folder is removed under Music folders, not here.
            if (!folder.added) {
                FilterChip(selected = folder.type == null, enabled = enabled, onClick = { onType(null) }, label = { Text("Not used") })
            }
            RootType.entries.forEach { type ->
                FilterChip(
                    selected = folder.type == type,
                    enabled = enabled,
                    onClick = { onType(type) },
                    label = { Text(MusicRoots.typeLabel(type)) },
                )
            }
        }
        if (!folder.added) TextButton(onClick = onExpand, enabled = enabled) { Text("Show the folders inside") }
    }
}
