package dev.trackforge.player.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.model.EqBandSpec
import dev.trackforge.player.engine.audio.EqBandType
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqPresetsScreen(
    onBack: () -> Unit,
    viewModel: EqPresetsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    var saveName by remember { mutableStateOf("") }
    var showSaveDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("EQ presets") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { viewModel.showAutoEqDialog(true) }) { Text("AutoEq") }
                    TextButton(onClick = { viewModel.showWseqDialog(true) }) { Text(".wseq") }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showSaveDialog = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Save working as preset")
            }
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    text = "Working set: ${uiState.workingName}. " +
                        "Load a preset into the band editor, or bind by id on an output profile.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            uiState.message?.let { msg ->
                item {
                    Text(
                        text = msg,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .clickable { viewModel.clearMessage() },
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            items(uiState.library, key = { it.id }) { preset ->
                ListItem(
                    headlineContent = { Text(preset.name) },
                    supportingContent = {
                        Text(
                            "${preset.bands.size} bands · preamp " +
                                String.format("%+.1f dB", preset.preampDb) +
                                if (preset.builtIn) " · built-in" else "",
                        )
                    },
                    trailingContent = {
                        Row {
                            TextButton(onClick = { viewModel.loadIntoWorking(preset.id) }) {
                                Text("Load")
                            }
                            TextButton(onClick = { viewModel.exportPreset(preset.id) }) {
                                Text("Export")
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

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save working set as preset") },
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
                    viewModel.saveWorkingAs(saveName)
                    showSaveDialog = false
                    saveName = ""
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (uiState.showAutoEq) {
        var text by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.showAutoEqDialog(false) },
            title = { Text("Import AutoEq") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Preset name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Paste AutoEq parametric text") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 6,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.importAutoEq(text, name) }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.showAutoEqDialog(false) }) { Text("Cancel") }
            },
        )
    }

    if (uiState.showWseq) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.showWseqDialog(false) },
            title = { Text("Import .wseq") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Paste .wseq JSON") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 6,
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.importWseq(text) }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.showWseqDialog(false) }) { Text("Cancel") }
            },
        )
    }

    uiState.exportText?.let { json ->
        AlertDialog(
            onDismissRequest = { viewModel.clearExport() },
            title = { Text("Export .wseq") },
            text = {
                OutlinedTextField(
                    value = json,
                    onValueChange = {},
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 8,
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.clearExport() }) { Text("Done") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqBandEditorScreen(
    onBack: () -> Unit,
    viewModel: EqBandEditorViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val draft = uiState.draft

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Band editor") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = viewModel::resetFlat) { Text("Flat") }
                    TextButton(onClick = viewModel::save) {
                        Text(if (uiState.dirty) "Save*" else "Save")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = viewModel::addBand) {
                Icon(Icons.Filled.Add, contentDescription = "Add band")
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Text(
                    text = "Up to 16 parametric bands + preamp. Enable Equalizer in settings " +
                        "or bind a preset on an output profile.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Preamp", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            String.format("%+.1f dB", draft.preampDb),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    Slider(
                        value = draft.preampDb.coerceIn(-18f, 18f),
                        onValueChange = { v ->
                            val stepped = (v * 2f).roundToInt() / 2f
                            viewModel.update { it.copy(preampDb = stepped) }
                        },
                        valueRange = -18f..18f,
                    )
                }
            }
            itemsIndexed(draft.bands, key = { index, _ -> index }) { index, band ->
                BandCard(
                    index = index,
                    band = band,
                    onChange = { transform -> viewModel.updateBand(index, transform) },
                    onRemove = { viewModel.removeBand(index) },
                )
            }
            item {
                Text(
                    text = "${draft.bands.size} / 16 bands",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BandCard(
    index: Int,
    band: EqBandSpec,
    onChange: ((EqBandSpec) -> EqBandSpec) -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Band ${index + 1}", style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = band.enabled,
                    onCheckedChange = { on -> onChange { it.copy(enabled = on) } },
                )
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Delete, contentDescription = "Remove band")
                }
            }
        }

        TypeDropdown(
            value = band.type,
            onChange = { t -> onChange { it.copy(type = t) } },
        )

        LabeledSlider(
            title = "Freq",
            value = band.freqHz,
            valueRange = 10f..24_000f,
            format = { formatHz(it) },
            onChange = { v -> onChange { it.copy(freqHz = v) } },
            logarithmic = true,
        )
        LabeledSlider(
            title = "Gain",
            value = band.gainDb,
            valueRange = -18f..18f,
            format = { String.format("%+.1f dB", it) },
            onChange = { v -> onChange { it.copy(gainDb = (v * 2f).roundToInt() / 2f) } },
        )
        LabeledSlider(
            title = "Q",
            value = band.q,
            valueRange = 0.1f..10f,
            format = { String.format("%.2f", it) },
            onChange = { v -> onChange { it.copy(q = (v * 20f).roundToInt() / 20f) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypeDropdown(value: String, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val types = EqBandType.entries.map { EqPresetStore.typeLabel(it) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text("Type") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            types.forEach { t ->
                DropdownMenuItem(
                    text = { Text(t) },
                    onClick = {
                        onChange(t)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
    logarithmic: Boolean = false,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(format(value), style = MaterialTheme.typography.labelMedium)
        }
        if (logarithmic) {
            val minL = lnSafe(valueRange.start)
            val maxL = lnSafe(valueRange.endInclusive)
            val curL = lnSafe(value.coerceIn(valueRange.start, valueRange.endInclusive))
            Slider(
                value = curL,
                onValueChange = { onChange(expSafe(it).coerceIn(valueRange.start, valueRange.endInclusive)) },
                valueRange = minL..maxL,
            )
        } else {
            Slider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = onChange,
                valueRange = valueRange,
            )
        }
    }
}

private fun formatHz(hz: Float): String =
    if (hz >= 1000f) String.format("%.1f kHz", hz / 1000f) else String.format("%.0f Hz", hz)

private fun lnSafe(x: Float): Float = kotlin.math.ln(x.coerceAtLeast(1e-3f))
private fun expSafe(x: Float): Float = kotlin.math.exp(x)
