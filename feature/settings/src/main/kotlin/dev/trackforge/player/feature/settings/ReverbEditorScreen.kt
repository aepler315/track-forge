package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.eq.ReverbPresetStore
import dev.trackforge.player.core.model.ReverbPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import kotlin.math.roundToInt

data class ReverbEditorUiState(
    val library: List<ReverbPreset> = emptyList(),
    val draft: ReverbPreset = ReverbPreset(id = "working", name = "Working"),
    val dirty: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class ReverbEditorViewModel @Inject constructor(
    private val store: ReverbPresetStore,
) : ViewModel() {

    private val draft = MutableStateFlow<ReverbPreset?>(null)
    private val dirty = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ReverbEditorUiState> = combine(
        store.observeLibrary(),
        store.observeWorking(),
        draft,
        dirty,
        message,
    ) { library, working, d, isDirty, msg ->
        ReverbEditorUiState(
            library = library,
            draft = d ?: working,
            dirty = isDirty,
            message = msg,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReverbEditorUiState())

    fun update(transform: (ReverbPreset) -> ReverbPreset) {
        val current = draft.value ?: uiState.value.draft
        draft.value = transform(current)
        dirty.value = true
    }

    fun loadPreset(id: String) {
        viewModelScope.launch {
            if (store.loadIntoWorking(id)) {
                draft.value = null
                dirty.value = false
                message.value = "Loaded preset"
            }
        }
    }

    fun saveWorking() {
        viewModelScope.launch {
            val p = draft.value ?: uiState.value.draft
            store.saveWorking(
                p.copy(
                    id = "working",
                    decaySec = p.decaySec.coerceIn(0.1f, 10f),
                    preDelayMs = p.preDelayMs.coerceIn(0f, 200f),
                    damping = p.damping.coerceIn(0f, 1f),
                    size = p.size.coerceIn(ReverbPreset.MIN_SIZE, ReverbPreset.MAX_SIZE),
                    dampingHz = p.effectiveDampingHz.coerceIn(ReverbPreset.MIN_DAMPING_HZ, ReverbPreset.MAX_DAMPING_HZ),
                    diffusion = p.diffusion.coerceIn(0f, 0.95f),
                    wet = p.wet.coerceIn(0f, 1f),
                    dry = p.dry.coerceIn(0f, 1f),
                    wetLowCutHz = p.wetLowCutHz.coerceIn(20f, 1000f),
                ),
            )
            dirty.value = false
            draft.value = null
            message.value = "Saved working params"
        }
    }

    fun saveAs(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            message.value = "Enter a name"
            return
        }
        viewModelScope.launch {
            val p = draft.value ?: uiState.value.draft
            store.upsert(
                p.copy(
                    id = UUID.randomUUID().toString(),
                    name = trimmed,
                    builtIn = false,
                ),
            )
            message.value = "Saved “$trimmed”"
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            store.remove(id)
        }
    }

    fun clearMessage() {
        message.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReverbEditorScreen(
    onBack: () -> Unit,
    viewModel: ReverbEditorViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val draft = uiState.draft
    var showSaveAs by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reverb") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { showSaveAs = true }) { Text("Save as") }
                    TextButton(onClick = viewModel::saveWorking) {
                        Text(if (uiState.dirty) "Apply*" else "Apply")
                    }
                },
            )
        },
        floatingActionButton = {
            // Quick apply of working params (same as Apply).
            FloatingActionButton(onClick = viewModel::saveWorking) {
                Text("OK", modifier = Modifier.padding(horizontal = 12.dp))
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Text(
                    text = "Plate reverb (post-EQ). Enable “Reverb” toggle in this section, " +
                        "or bind a preset on an output profile.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            uiState.message?.let { msg ->
                item {
                    Text(
                        text = msg,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            item {
                Text(
                    "Working parameters",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            item {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FloatParam(
                        "Decay",
                        draft.decaySec,
                        0.1f..10f,
                        { String.format("%.2f s", it) },
                    ) { v -> viewModel.update { it.copy(decaySec = v) } }
                    FloatParam(
                        "Pre-delay",
                        draft.preDelayMs,
                        0f..200f,
                        { String.format("%.0f ms", it) },
                    ) { v -> viewModel.update { it.copy(preDelayMs = v) } }
                    FloatParam(
                        "Size",
                        draft.size,
                        ReverbPreset.MIN_SIZE..ReverbPreset.MAX_SIZE,
                        { String.format("%.2f", it) },
                    ) { v -> viewModel.update { it.copy(size = v) } }
                    FloatParam(
                        "Damping",
                        draft.effectiveDampingHz,
                        ReverbPreset.MIN_DAMPING_HZ..ReverbPreset.MAX_DAMPING_HZ,
                        { String.format("%.1f kHz", it / 1000f) },
                    ) { v -> viewModel.update { it.copy(dampingHz = v) } }
                    FloatParam(
                        "Diffusion",
                        draft.diffusion,
                        0f..0.95f,
                        { String.format("%.2f", it) },
                    ) { v -> viewModel.update { it.copy(diffusion = v) } }
                    FloatParam(
                        "Wet",
                        draft.wet,
                        0f..1f,
                        { "${(it * 100).roundToInt()}%" },
                    ) { v -> viewModel.update { it.copy(wet = v) } }
                    FloatParam(
                        "Dry",
                        draft.dry,
                        0f..1f,
                        { "${(it * 100).roundToInt()}%" },
                    ) { v -> viewModel.update { it.copy(dry = v) } }
                    FloatParam(
                        "Wet low-cut",
                        draft.wetLowCutHz,
                        20f..1000f,
                        { String.format("%.0f Hz", it) },
                    ) { v -> viewModel.update { it.copy(wetLowCutHz = v) } }
                }
            }
            item {
                Text(
                    "Presets",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(uiState.library, key = { it.id }) { preset ->
                ListItem(
                    headlineContent = { Text(preset.name) },
                    supportingContent = {
                        Text(
                            String.format(
                                "decay %.1fs · wet %d%% · pre %.0fms",
                                preset.decaySec,
                                (preset.wet * 100).roundToInt(),
                                preset.preDelayMs,
                            ),
                        )
                    },
                    trailingContent = {
                        Row {
                            TextButton(onClick = { viewModel.loadPreset(preset.id) }) {
                                Text("Load")
                            }
                            if (!preset.builtIn) {
                                IconButton(onClick = { viewModel.delete(preset.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete")
                                }
                            }
                        }
                    },
                )
            }
        }
    }

    if (showSaveAs) {
        AlertDialog(
            onDismissRequest = { showSaveAs = false },
            title = { Text("Save preset") },
            text = {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.saveAs(saveName)
                    showSaveAs = false
                    saveName = ""
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveAs = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun FloatParam(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(format(value), style = MaterialTheme.typography.labelMedium)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
        )
    }
}
