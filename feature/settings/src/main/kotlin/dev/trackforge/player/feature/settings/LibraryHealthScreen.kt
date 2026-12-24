package dev.trackforge.player.feature.settings

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.health.LibraryHealth
import dev.trackforge.player.core.data.plex.PlexUris
import dev.trackforge.player.core.model.LibraryHealthIssue
import dev.trackforge.player.core.model.Song

/** Library Health (§5 / §19.1): buckets, missing files, Locate / Rebind / Ignore. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryHealthScreen(
    onBack: () -> Unit,
    viewModel: LibraryHealthViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    var rebindIssue by remember { mutableStateOf<LibraryHealthIssue?>(null) }
    var locateSongId by remember { mutableStateOf<Long?>(null) }
    var repickRootId by remember { mutableStateOf<Long?>(null) }

    val repickLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        val rootId = repickRootId
        repickRootId = null
        if (uri == null || rootId == null) return@rememberLauncherForActivityResult
        val granted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.recoverCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
        if (granted) viewModel.repickRoot(rootId, uri.toString())
    }

    val locateLauncher = rememberLauncherForActivityResult(
        contract = PersistableOpenDocument(),
    ) { uri: Uri? ->
        val songId = locateSongId
        locateSongId = null
        if (uri == null || songId == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val name = displayName(context, uri)
        viewModel.locate(songId, uri.toString(), name)
    }

    val rebind = rebindIssue
    if (rebind != null) {
        RebindPicker(
            issue = rebind,
            songs = uiState.songs,
            onBack = { rebindIssue = null },
            onPick = { songId ->
                viewModel.rebind(rebind.id, songId)
                rebindIssue = null
            },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Library Health") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (uiState.isEmpty) {
            Text(
                text = "No issues — orphans, duplicates, missing files, and songs with no art will show up here after a scan.",
                modifier = Modifier.padding(padding).padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
                if (uiState.accessLost.isNotEmpty()) {
                    item(key = "h-access") {
                        Text(
                            text = "Access lost (${uiState.accessLost.size})",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(uiState.accessLost, key = { "r-${it.id}" }) { root ->
                        val onPlex = PlexUris.isPlex(root.treeUri)
                        ListItem(
                            headlineContent = { Text(MusicRoots.displayLabel(root.treeUri)) },
                            supportingContent = {
                                val fix = if (onPlex) {
                                    "sign in to Plex again under Settings, Library, Music folders"
                                } else {
                                    "re-pick it to restore access"
                                }
                                Text("${MusicRoots.typeLabel(root.type)} folder - $fix; songs and history are kept.")
                            },
                            trailingContent = {
                                if (!onPlex) {
                                    TextButton(
                                        onClick = {
                                            repickRootId = root.id
                                            repickLauncher.launch(Uri.parse(root.treeUri))
                                        },
                                    ) { Text("Re-pick") }
                                }
                            },
                        )
                    }
                }
                uiState.buckets.forEach { bucket ->
                    item(key = "h-${bucket.type}") {
                        Text(
                            text = "${bucket.title} (${bucket.issues.size})",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(bucket.issues, key = { it.id }) { issue ->
                        IssueRow(
                            issue = issue,
                            onIgnore = { viewModel.ignore(issue.id) },
                            onRebind = if (LibraryHealth.canRebind(issue.type)) {
                                { rebindIssue = issue }
                            } else {
                                null
                            },
                        )
                    }
                }
                if (uiState.missing.isNotEmpty()) {
                    item(key = "h-missing") {
                        Text(
                            text = "Missing files (${uiState.missing.size})",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(uiState.missing, key = { "m-${it.id}" }) { song ->
                        MissingRow(
                            song = song,
                            onLocate = {
                                locateSongId = song.id
                                locateLauncher.launch(arrayOf("audio/*", "*/*"))
                            },
                        )
                    }
                }
                if (uiState.noArt.isNotEmpty()) {
                    item(key = "h-noart") {
                        Text(
                            text = "Songs with no art (${uiState.noArt.size})",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    items(uiState.noArt, key = { "a-${it.id}" }) { song ->
                        ListItem(
                            headlineContent = { Text(song.title ?: song.fileName) },
                            supportingContent = { Text(song.docUri) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IssueRow(
    issue: LibraryHealthIssue,
    onIgnore: () -> Unit,
    onRebind: (() -> Unit)?,
) {
    ListItem(
        headlineContent = { Text(issue.relPath.ifBlank { issue.docUri }) },
        supportingContent = { Text(issue.docUri) },
        trailingContent = {
            Row {
                if (onRebind != null) {
                    TextButton(onClick = onRebind) { Text("Rebind") }
                }
                TextButton(onClick = onIgnore) { Text("Ignore") }
            }
        },
    )
}

@Composable
private fun MissingRow(song: Song, onLocate: () -> Unit) {
    ListItem(
        headlineContent = { Text(song.title ?: song.fileName) },
        supportingContent = { Text(song.docUri) },
        trailingContent = {
            TextButton(onClick = onLocate) { Text("Locate") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RebindPicker(
    issue: LibraryHealthIssue,
    songs: List<Song>,
    onBack: () -> Unit,
    onPick: (Long) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(songs, query) {
        val q = query.trim()
        if (q.isEmpty()) songs else songs.filter { song ->
            (song.title ?: song.fileName).contains(q, ignoreCase = true) ||
                (song.artist ?: "").contains(q, ignoreCase = true)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Rebind to song") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    text = issue.relPath.ifBlank { issue.docUri },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    label = { Text("Search songs") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                )
            }
            if (filtered.isEmpty()) {
                item {
                    Text(
                        text = "No songs in the library yet.",
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                items(filtered, key = { it.id }) { song ->
                    ListItem(
                        headlineContent = { Text(song.title ?: song.fileName) },
                        supportingContent = { Text(song.artist ?: "Unknown artist") },
                        modifier = Modifier.clickable { onPick(song.id) },
                    )
                }
            }
        }
    }
}

private class PersistableOpenDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        return super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
    }
}

private fun displayName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
}
