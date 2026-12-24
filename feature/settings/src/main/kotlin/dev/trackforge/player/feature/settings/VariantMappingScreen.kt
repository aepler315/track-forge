package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.LibraryRepository
import dev.trackforge.player.core.data.folders.MusicRoots
import dev.trackforge.player.core.data.folders.VariantMapping
import dev.trackforge.player.core.data.scan.ScanMode
import dev.trackforge.player.core.data.scan.ScanScheduler
import dev.trackforge.player.core.data.scan.ScanTrigger
import dev.trackforge.player.core.model.Root
import dev.trackforge.player.core.model.RootType
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class VariantMappingViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val scanScheduler: ScanScheduler,
) : ViewModel() {

    val roots: StateFlow<List<Root>> = library.observeRoots()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun mapInstrumental(mainId: Long, variantId: Long?) =
        persist(VariantMapping.mapVariant(roots.value, mainId, RootType.INSTRUMENTAL, variantId))

    fun mapStems(mainId: Long, variantId: Long?) =
        persist(VariantMapping.mapVariant(roots.value, mainId, RootType.STEMS, variantId))

    private fun persist(next: List<Root>) {
        if (next == roots.value) return
        viewModelScope.launch {
            next.forEach { library.addRoot(it) }
            scanScheduler.scan(ScanMode.QUICK, ScanTrigger.USER)
        }
    }
}

/** §19.1 Variant mapping table: per-main-root instrumentals / stems pairing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VariantMappingScreen(
    onBack: () -> Unit,
    viewModel: VariantMappingViewModel = hiltViewModel(),
) {
    val roots by viewModel.roots.collectAsState()
    val rows = VariantMapping.rows(roots)
    val instChoices = VariantMapping.choices(roots, RootType.INSTRUMENTAL)
    val stemsChoices = VariantMapping.choices(roots, RootType.STEMS)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Variant mapping") },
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
                    "Used when Variant mapping is Per-main-root mapping. " +
                        "Global pair ignores this table and matches every instrumentals/stems tree.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (rows.isEmpty()) {
                item {
                    Text(
                        "Add a Main library root first.",
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            } else {
                items(rows, key = { it.main.id }) { row ->
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            MusicRoots.displayLabel(row.main.treeUri),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            MusicRoots.displayLocation(row.main.treeUri),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        MappingDropdown(
                            label = "Instrumentals",
                            selectedId = row.instrumentalRootId,
                            choices = instChoices,
                            onSelect = { viewModel.mapInstrumental(row.main.id, it) },
                        )
                        MappingDropdown(
                            label = "Stems",
                            selectedId = row.stemsRootId,
                            choices = stemsChoices,
                            onSelect = { viewModel.mapStems(row.main.id, it) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MappingDropdown(
    label: String,
    selectedId: Long?,
    choices: List<Root>,
    onSelect: (Long?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = choices.firstOrNull { it.id == selectedId }
    val text = selected?.let { MusicRoots.displayLabel(it.treeUri) } ?: "(none)"
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.padding(top = 8.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("(none)") },
                onClick = {
                    onSelect(null)
                    expanded = false
                },
            )
            choices.forEach { root ->
                DropdownMenuItem(
                    text = { Text(MusicRoots.displayLabel(root.treeUri)) },
                    onClick = {
                        onSelect(root.id)
                        expanded = false
                    },
                )
            }
        }
    }
}
