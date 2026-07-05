package dev.trackforge.player.feature.folders

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

/**
 * Thin M1 checkpoint: pick a folder, persist it as a MAIN root, kick a scan. No folder-rules
 * sheet, flag glyphs, or tree browsing yet (§18.2) — this exists to prove add-root -> scan ->
 * songs-appear end to end, not to implement the Folders tab.
 */
@Composable
fun RootsScreen(viewModel: RootsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val roots by viewModel.roots.collectAsState()

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            // Without a persistable grant, access dies with the picking Activity/process — a
            // background ScanWorker run later would silently lose access to this tree.
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            viewModel.addMainRoot(uri.toString())
        }
    }

    Scaffold { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Button(onClick = { pickerLauncher.launch(null) }) {
                Text("Add music folder")
            }
            Text("Roots (${roots.size})", modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(roots, key = { it.id }) { root ->
                    Text("${root.type}: ${root.treeUri}")
                }
            }
        }
    }
}
