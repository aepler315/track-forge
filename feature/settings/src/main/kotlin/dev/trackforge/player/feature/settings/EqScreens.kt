package dev.trackforge.player.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.common.EqResponse
import dev.trackforge.player.core.data.eq.EqLimits
import dev.trackforge.player.core.data.eq.EqPresetStore
import dev.trackforge.player.core.data.eq.WseqCodec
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
    val context = LocalContext.current
    val resolver = context.contentResolver
    var saveName by remember { mutableStateOf("") }
    var showSaveDialog by remember { mutableStateOf(false) }

    // §20.4 [R20-16]: ACTION_OPEN_DOCUMENT is the primary import path, ACTION_CREATE_DOCUMENT exports.
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) viewModel.importWseqFile(resolver, uri)
    }
    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(WseqCodec.EXPORT_MIME_TYPE),
    ) { uri: Uri? ->
        if (uri != null) viewModel.writeExport(resolver, uri) else viewModel.cancelExport()
    }
    LaunchedEffect(uiState.pendingExport) {
        uiState.pendingExport?.let { createLauncher.launch(WseqCodec.fileName(it)) }
    }
    LaunchedEffect(uiState.pendingShare) {
        uiState.pendingShare?.let { share ->
            try {
                context.startActivity(share)
            } catch (_: android.content.ActivityNotFoundException) {
                // No share target installed; the chooser normally prevents this.
            }
            viewModel.shareLaunched()
        }
    }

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
                    TextButton(onClick = { openLauncher.launch(WSEQ_OPEN_TYPES) }) { Text("Import") }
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
            item {
                TextButton(
                    onClick = { viewModel.showWseqDialog(true) },
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text("Paste .wseq JSON…") }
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
                            // §20 [R20-16]: share via the cache-scoped FileProvider (BN-163).
                            IconButton(onClick = { viewModel.sharePreset(context, preset.id) }) {
                                Icon(Icons.Filled.Share, contentDescription = "Share ${preset.name}")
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Paste .wseq JSON") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 6,
                    )
                    uiState.message?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.importWseq(text) }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.showWseqDialog(false) }) { Text("Cancel") }
            },
        )
    }
}

/** Document types offered by the .wseq picker (§20.4 [R20-16]); the envelope is validated after. */
private val WSEQ_OPEN_TYPES = arrayOf("application/json", "application/octet-stream", "text/plain", "*/*")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqBandEditorScreen(
    onBack: () -> Unit,
    viewModel: EqBandEditorViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    // Lifecycle-aware: the engine's spectrum tap stops while the editor is in the background.
    val spectrum by viewModel.spectrum.collectAsStateWithLifecycle()
    val model = uiState.model
    val draft = model.current
    var selected by remember { mutableStateOf<Int?>(null) }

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
                    TextButton(onClick = viewModel::resetFlat, enabled = !uiState.loading) { Text("Flat") }
                    TextButton(onClick = viewModel::revert, enabled = uiState.dirty) { Text("Revert") }
                    TextButton(onClick = viewModel::save, enabled = uiState.dirty) { Text("Save") }
                },
            )
        },
        floatingActionButton = {
            if (model.canAddBand && !uiState.loading) {
                FloatingActionButton(onClick = viewModel::addBand) {
                    Icon(Icons.Filled.Add, contentDescription = "Add band")
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Text(
                    text = if (uiState.loading) {
                        "Loading…"
                    } else {
                        uiState.targetLabel +
                            ". Changes apply as you edit; Revert returns to how it was when you opened the editor."
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                EqCurveEditor(
                    preset = draft,
                    selectedBand = selected,
                    onSelect = { selected = it },
                    onDrag = viewModel::dragBand,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    // §12 R12-04 live spectrum overlay (eq.spectrumOverlay, BN-213).
                    spectrumDb = spectrum,
                    engineRateHz = uiState.engineRateHz,
                )
            }
            item {
                AbRow(
                    active = model.active,
                    differs = model.abDiffers,
                    onToggle = viewModel::toggleAb,
                    onCopy = viewModel::copyToOther,
                )
            }
            item {
                PreampRow(preampDb = draft.preampDb, onChange = viewModel::setPreamp)
            }
            itemsIndexed(draft.bands, key = { index, _ -> index }) { index, band ->
                BandCard(
                    index = index,
                    band = band,
                    selected = index == selected,
                    engineRateHz = uiState.engineRateHz,
                    onChange = { transform -> viewModel.updateBand(index, transform) },
                    onRemove = {
                        if (selected == index) selected = null
                        viewModel.removeBand(index)
                    },
                )
            }
            item {
                Text(
                    text = "${draft.bands.size} / ${EqLimits.MAX_BANDS} bands",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun AbRow(
    active: EqEditorModel.Slot,
    differs: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Compare", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        FilterChip(
            selected = active == EqEditorModel.Slot.A,
            onClick = { if (active != EqEditorModel.Slot.A) onToggle() },
            label = { Text("A") },
        )
        FilterChip(
            selected = active == EqEditorModel.Slot.B,
            onClick = { if (active != EqEditorModel.Slot.B) onToggle() },
            label = { Text("B") },
        )
        TextButton(onClick = onCopy, enabled = differs) {
            Text(if (active == EqEditorModel.Slot.A) "Copy A→B" else "Copy B→A")
        }
    }
}

@Composable
private fun PreampRow(preampDb: Float, onChange: (Float) -> Unit) {
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Preamp", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            NumericField(
                label = "dB",
                value = preampDb,
                format = { EqNumeric.fmt(it) },
                parse = EqNumeric::parsePreamp,
                onValid = onChange,
                modifier = Modifier.width(120.dp),
            )
        }
        Slider(
            value = preampDb.coerceIn(EqLimits.PREAMP),
            onValueChange = { v -> onChange((v * 2f).roundToInt() / 2f) },
            valueRange = EqLimits.PREAMP,
        )
        if (preampDb > 0f) {
            // §12 [R12-01]: a positive preamp shows a warning.
            Text(
                text = "Positive preamp can clip. Prefer cutting bands or a negative preamp.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * Text field that applies its value on IME Done or when it loses focus, only when the text parses
 * and is in range, and shows why otherwise. Typing never pushes intermediate values (typing
 * "10000" does not sweep the band through 1, 10, 100 Hz). It re-syncs when the value changes
 * elsewhere (curve drag, slider) via [EqNumeric.resync].
 */
@Composable
private fun NumericField(
    label: String,
    value: Float,
    format: (Float) -> String,
    parse: (String) -> EqNumeric.Parsed,
    onValid: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember { mutableStateOf(format(value)) }
    var error by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(value) {
        val synced = EqNumeric.resync(text, value, parse, format)
        if (synced != text) {
            text = synced
            error = null
        }
    }
    fun commit() {
        when (val r = parse(text)) {
            is EqNumeric.Parsed.Ok -> {
                error = null
                if (r.value != value) onValid(r.value)
            }
            is EqNumeric.Parsed.Bad -> error = r.message
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            text = t
            error = (parse(t) as? EqNumeric.Parsed.Bad)?.message
        },
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { msg -> { Text(msg) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            commit()
            focusManager.clearFocus()
        }),
        modifier = modifier.onFocusChanged { state ->
            if (focused && !state.isFocused) commit()
            focused = state.isFocused
        },
    )
}

@Composable
private fun BandCard(
    index: Int,
    band: EqBandSpec,
    selected: Boolean,
    engineRateHz: Int,
    onChange: ((EqBandSpec) -> EqBandSpec) -> Unit,
    onRemove: () -> Unit,
) {
    val type = EqResponse.parseType(band.type) ?: EqResponse.Type.Peak
    val clamped = EqCurve.isClamped(band, engineRateHz)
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
            Text(
                "Band ${index + 1}" + if (selected) " (selected)" else "",
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = band.enabled,
                    onCheckedChange = { on -> onChange { it.copy(enabled = on) } },
                )
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Delete, contentDescription = "Remove band ${index + 1}")
                }
            }
        }

        TypeDropdown(
            value = band.type,
            onChange = { t -> onChange { it.copy(type = t) } },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumericField(
                label = "Freq Hz",
                value = band.freqHz,
                format = { EqNumeric.formatHz(it) },
                parse = EqNumeric::parseFreq,
                onValid = { v -> onChange { it.copy(freqHz = v) } },
                modifier = Modifier.weight(1f),
            )
            if (EqEditorModel.hasGain(type)) {
                NumericField(
                    label = "Gain dB",
                    value = band.gainDb,
                    format = { EqNumeric.fmt(it) },
                    parse = EqNumeric::parseGain,
                    onValid = { v -> onChange { it.copy(gainDb = v) } },
                    modifier = Modifier.weight(1f),
                )
            }
            NumericField(
                label = "Q",
                value = band.q,
                format = { EqNumeric.fmt(it) },
                parse = EqNumeric::parseQ,
                onValid = { v -> onChange { it.copy(q = v) } },
                modifier = Modifier.weight(1f),
            )
        }
        if (clamped) {
            // §12 [R12-02]: clamped bands are flagged; their stored values are unchanged.
            Text(
                text = EqCurve.clampMessage(engineRateHz),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        LabeledSlider(
            title = "Freq",
            value = band.freqHz,
            valueRange = EqLimits.FREQ,
            format = { formatHz(it) },
            onChange = { v -> onChange { it.copy(freqHz = EqEditorModel.roundFreq(v)) } },
            logarithmic = true,
        )
        if (EqEditorModel.hasGain(type)) {
            LabeledSlider(
                title = "Gain",
                value = band.gainDb,
                valueRange = EqLimits.GAIN,
                format = { String.format("%+.1f dB", it) },
                onChange = { v -> onChange { it.copy(gainDb = (v * 2f).roundToInt() / 2f) } },
            )
        }
        LabeledSlider(
            title = "Q",
            value = band.q,
            valueRange = EqLimits.Q,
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
