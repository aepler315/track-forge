package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.privacy.PrivacyController
import dev.trackforge.player.core.model.Folder
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class PrivateFoldersViewModel @Inject constructor(
    privacy: PrivacyController,
) : ViewModel() {
    val folders: StateFlow<List<Folder>> = privacy.observePrivateFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

/** §19.13 view-only list of folders marked PRIVATE. Edit flags via Folder Rules. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivateFoldersScreen(
    onBack: () -> Unit,
    viewModel: PrivateFoldersViewModel = hiltViewModel(),
) {
    val folders by viewModel.folders.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Private folders") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (folders.isEmpty()) {
                item {
                    Text(
                        "No folders are marked private. Long-press a folder in Folders and use Folder Rules.",
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                items(folders, key = { it.id }) { folder ->
                    ListItem(
                        headlineContent = { Text(folder.relPath.ifBlank { "(root)" }) },
                        supportingContent = { Text("PRIVATE") },
                    )
                }
            }
        }
    }
}
