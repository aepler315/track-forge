package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StemProfilesScreen(
    onBack: () -> Unit,
    viewModel: StemProfilesViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Stem profiles") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add profile")
            }
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    text = "A global profile applies to every song in Stems mode, under saved mixes. " +
                        "Drumless mutes Drums; stems the song does not have are ignored.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(uiState.profiles, key = { it.id }) { profile ->
                val active = uiState.activeId == profile.id
                ListItem(
                    headlineContent = { Text(profile.name) },
                    supportingContent = {
                        val muted = profile.decodedRules().filterValues { it.mute }.keys
                        Text(
                            if (muted.isEmpty()) "No mutes"
                            else "Mute: ${muted.joinToString()}",
                        )
                    },
                    trailingContent = {
                        Row {
                            FilterChip(
                                selected = active,
                                onClick = { viewModel.setActive(if (active) null else profile.id) },
                                label = { Text(if (active) "Active" else "Use") },
                            )
                            TextButton(onClick = { viewModel.edit(profile.id) }) { Text("Edit") }
                            IconButton(onClick = { viewModel.delete(profile.id) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete")
                            }
                        }
                    },
                )
            }
        }
    }

    val editing = uiState.editing
    if (editing != null) {
        val rules = editing.decodedRules()
        AlertDialog(
            onDismissRequest = { viewModel.edit(null) },
            title = { Text(editing.name) },
            text = {
                Column {
                    Text(
                        "Mute by canonical name. Absent stems on a song are ignored.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    val names = (uiState.registry.map { it.canonicalName } + rules.keys)
                        .distinct()
                        .sorted()
                    names.forEach { name ->
                        val mute = rules[name]?.mute == true
                        ListItem(
                            headlineContent = { Text(name) },
                            trailingContent = {
                                Switch(
                                    checked = mute,
                                    onCheckedChange = { viewModel.setMute(name, it) },
                                )
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.edit(null) }) { Text("Done") }
            },
        )
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("New profile") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.addProfile(newName)
                        newName = ""
                        showAdd = false
                    },
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("Cancel") }
            },
        )
    }
}
