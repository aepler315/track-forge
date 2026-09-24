package dev.trackforge.player.feature.folders

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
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
import dev.trackforge.player.core.data.folders.FolderRules

/** Settings §19.1 Folder Rules / Tag mask — same sheet as the Folders-tab long-press. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FolderRulesScreen(
    onBack: () -> Unit,
    title: String = "Folder Rules",
    viewModel: FolderRulesViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (uiState.rows.isEmpty()) {
                item {
                    Text(
                        "No folders yet — add a library root and scan.",
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                items(uiState.rows, key = { it.folder.id }) { row ->
                    FolderTreeRow(
                        row = row,
                        onClick = { viewModel.openRules(row.folder.id) },
                        onLongClick = { viewModel.openRules(row.folder.id) },
                        onToggleExpand = { viewModel.toggleExpanded(row.folder.id) },
                    )
                }
            }
        }
    }
    uiState.editing?.let { folder ->
        FolderRulesSheet(
            folder = folder,
            onDismiss = viewModel::closeRules,
            onSetFlag = viewModel::setFlag,
            onSetRecursive = viewModel::setRecursive,
            onSetTagFieldEnabled = viewModel::setTagFieldEnabled,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderTreeRow(
    row: FolderRules.Row,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleExpand: () -> Unit = {},
) {
    ListItem(
        headlineContent = { Text(row.displayName) },
        supportingContent = row.glyphs.takeIf { it.isNotEmpty() }?.let { glyphs ->
            { Text(glyphs.joinToString(" · ")) }
        },
        leadingContent = {
            if (row.hasChildren) {
                IconButton(onClick = onToggleExpand) {
                    if (row.expanded) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Collapse")
                    } else {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Expand")
                    }
                }
            }
        },
        modifier = Modifier
            .padding(start = (row.depth * 16).dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}
