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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.model.EqPreset
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.model.ReverbPreset
import kotlin.math.roundToInt

/**
 * Settings editor for [OutputProfile] list (§19.4): per-route RG offset, spatial,
 * limiter, sample-rate override, optional volume, and future EQ/reverb preset ids.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutputProfilesScreen(
    onBack: () -> Unit,
    viewModel: OutputProfilesViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val draft = uiState.draft

    if (draft != null && uiState.editingKey != null) {
        ProfileEditorScreen(
            profile = draft,
            isBuiltIn = isBuiltInKey(draft.deviceKey),
            eqPresets = uiState.eqPresets,
            reverbPresets = uiState.reverbPresets,
            onBack = viewModel::closeEditor,
            onChange = viewModel::updateDraft,
            onSave = viewModel::saveDraft,
            onReset = viewModel::resetDraftToDefaults,
            onDelete = { viewModel.deleteProfile(draft.deviceKey) },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Output profiles") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { viewModel.showAddBluetooth(true) }) {
                Icon(Icons.Filled.Add, contentDescription = "Add Bluetooth profile")
            }
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    text = "Profiles apply automatically when the playback route changes " +
                        "(speaker, wired, USB, Bluetooth).",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(uiState.profiles, key = { it.deviceKey }) { profile ->
                val summary = buildProfileSummary(profile)
                ListItem(
                    headlineContent = { Text(profile.displayName) },
                    supportingContent = { Text(summary) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!isBuiltInKey(profile.deviceKey)) {
                                IconButton(onClick = { viewModel.deleteProfile(profile.deviceKey) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete profile")
                                }
                            }
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                            )
                        }
                    },
                    modifier = Modifier.clickable { viewModel.openProfile(profile.deviceKey) },
                )
            }
        }
    }

    if (uiState.showAddBluetooth) {
        AddBluetoothDialog(
            error = uiState.error,
            onDismiss = { viewModel.showAddBluetooth(false) },
            onConfirm = { name, address -> viewModel.addBluetoothProfile(name, address) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileEditorScreen(
    profile: OutputProfile,
    isBuiltIn: Boolean,
    eqPresets: List<EqPreset>,
    reverbPresets: List<ReverbPreset>,
    onBack: () -> Unit,
    onChange: ((OutputProfile) -> OutputProfile) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(profile.displayName.ifBlank { "Edit profile" }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = onReset) { Text("Reset") }
                    TextButton(onClick = onSave) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = profile.displayName,
                onValueChange = { name -> onChange { it.copy(displayName = name) } },
                label = { Text("Display name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Text(
                text = "Key: ${profile.deviceKey}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // --- ReplayGain offset ---
            FloatSliderRow(
                title = "RG preamp offset (dB)",
                value = profile.rgPreampOffsetDb,
                valueRange = -12f..12f,
                step = 0.5f,
                format = { String.format("%.1f dB", it) },
                onChange = { v -> onChange { it.copy(rgPreampOffsetDb = v) } },
            )

            // --- Spatial ---
            FloatSliderRow(
                title = "Balance",
                value = profile.balance,
                valueRange = -1f..1f,
                step = 0.05f,
                format = {
                    when {
                        it < -0.02f -> "L ${String.format("%.2f", -it)}"
                        it > 0.02f -> "R ${String.format("%.2f", it)}"
                        else -> "Center"
                    }
                },
                onChange = { v -> onChange { it.copy(balance = v) } },
            )
            FloatSliderRow(
                title = "Stereo width",
                value = profile.width,
                valueRange = 0f..2f,
                step = 0.05f,
                format = {
                    when {
                        it < 0.05f -> "Mono mid"
                        kotlin.math.abs(it - 1f) < 0.05f -> "Normal"
                        it > 1f -> "Wide ${String.format("%.2f", it)}"
                        else -> String.format("%.2f", it)
                    }
                },
                onChange = { v -> onChange { it.copy(width = v) } },
            )
            SwitchRow(
                title = "Force mono",
                checked = profile.mono,
                onCheckedChange = { v -> onChange { it.copy(mono = v) } },
            )
            LimiterModeDropdown(
                value = profile.limiterOn,
                onChange = { v -> onChange { it.copy(limiterOn = v) } },
            )
            Text(
                text = "Volume is not part of a profile: set a per-device volume in Per-device rules.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // --- Sample rate override ---
            SampleRateDropdown(
                value = profile.sampleRateOverride,
                onChange = { rate -> onChange { it.copy(sampleRateOverride = rate) } },
            )

            EqPresetDropdown(
                selectedId = profile.eqPresetId,
                presets = eqPresets,
                onChange = { id -> onChange { it.copy(eqPresetId = id) } },
            )
            ReverbPresetDropdown(
                selectedId = profile.reverbPresetId,
                presets = reverbPresets,
                onChange = { id -> onChange { it.copy(reverbPresetId = id) } },
            )

            if (!isBuiltIn) {
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Text("Delete profile", modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun FloatSliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(format(value), style = MaterialTheme.typography.labelMedium)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { raw ->
                val stepped = if (step > 0f) {
                    val steps = ((raw - valueRange.start) / step).roundToInt()
                    (valueRange.start + steps * step)
                        .coerceIn(valueRange.start, valueRange.endInclusive)
                } else {
                    raw
                }
                onChange(stepped)
            },
            valueRange = valueRange,
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SampleRateDropdown(
    value: Int?,
    onChange: (Int?) -> Unit,
) {
    val options = listOf(
        null to "Match source / global",
        44_100 to "44.1 kHz",
        48_000 to "48 kHz",
        88_200 to "88.2 kHz",
        96_000 to "96 kHz",
        176_400 to "176.4 kHz",
        192_000 to "192 kHz",
    )
    var expanded by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == value }?.second
        ?: value?.let { "$it Hz" }
        ?: "Match source / global"

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("Sample rate override", style = MaterialTheme.typography.bodyLarge)
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
        ) {
            OutlinedTextField(
                value = label,
                onValueChange = {},
                readOnly = true,
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                options.forEach { (rate, text) ->
                    DropdownMenuItem(
                        text = { Text(text) },
                        onClick = {
                            onChange(rate)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

/** §19.4 Output profiles limiter: Follow global · On · Off (null = follow `audio.limiter`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LimiterModeDropdown(
    value: Boolean?,
    onChange: (Boolean?) -> Unit,
) {
    val options = listOf(null to "Follow global", true to "On", false to "Off")
    var expanded by remember { mutableStateOf(false) }
    val label = options.first { it.first == value }.second
    Column(modifier = Modifier.fillMaxWidth()) {
        Text("Limiter", style = MaterialTheme.typography.bodyLarge)
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = label,
                onValueChange = {},
                readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (mode, text) ->
                    DropdownMenuItem(
                        text = { Text(text) },
                        onClick = {
                            onChange(mode)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EqPresetDropdown(
    selectedId: String?,
    presets: List<EqPreset>,
    onChange: (String?) -> Unit,
) {
    PresetIdDropdown(
        title = "EQ preset",
        hint = "Bound preset applies on this route even if global EQ is off",
        noneLabel = "Follow global",
        selectedId = selectedId,
        options = presets.map { it.id to it.name },
        onChange = onChange,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReverbPresetDropdown(
    selectedId: String?,
    presets: List<ReverbPreset>,
    onChange: (String?) -> Unit,
) {
    PresetIdDropdown(
        title = "Reverb preset",
        hint = "Bound preset applies on this route even if global reverb is off",
        noneLabel = "Follow global",
        selectedId = selectedId,
        options = presets.map { it.id to it.name },
        onChange = onChange,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetIdDropdown(
    title: String,
    hint: String,
    noneLabel: String,
    selectedId: String?,
    options: List<Pair<String, String>>,
    onChange: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = when {
        selectedId.isNullOrBlank() -> noneLabel
        else -> options.firstOrNull { it.first.equals(selectedId, true) }?.second
            ?: options.firstOrNull { it.second.equals(selectedId, true) }?.second
            ?: selectedId
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(
            hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
        ) {
            OutlinedTextField(
                value = label,
                onValueChange = {},
                readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text(noneLabel) },
                    onClick = {
                        onChange(null)
                        expanded = false
                    },
                )
                options.forEach { (id, name) ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        onClick = {
                            onChange(id)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AddBluetoothDialog(
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (displayName: String, address: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Bluetooth profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Create a profile for a named Bluetooth device. " +
                        "It applies when that route is active (exact address match preferred).",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("MAC address (optional)") },
                    supportingText = { Text("e.g. AA:BB:CC:DD:EE:FF — omit to key by name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, address) }) { Text("Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun buildProfileSummary(profile: OutputProfile): String = buildString {
    append(profile.deviceKey)
    val bits = mutableListOf<String>()
    if (profile.rgPreampOffsetDb != 0f) {
        bits += String.format("RG %+.1f dB", profile.rgPreampOffsetDb)
    }
    if (profile.mono) bits += "mono"
    when (profile.limiterOn) {
        true -> bits += "limiter on"
        false -> bits += "limiter off"
        null -> Unit
    }
    if (profile.balance != 0f) bits += "bal"
    if (profile.width != 1f) bits += "width ${String.format("%.1f", profile.width)}"
    profile.sampleRateOverride?.let { bits += "${it / 1000} kHz" }
    if (bits.isNotEmpty()) {
        append(" · ")
        append(bits.joinToString(", "))
    }
}

private fun isBuiltInKey(deviceKey: String): Boolean = OutputProfile.isBuiltInKey(deviceKey)
