package dev.trackforge.player.feature.settings

import androidx.activity.compose.BackHandler

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.privacy.PrivacyAuth
import dev.trackforge.player.core.data.privacy.PrivacyState
import dev.trackforge.player.core.data.privacy.RevealToggleResult
import dev.trackforge.player.core.settings.SettingControlType
import dev.trackforge.player.core.settings.SettingDefinition
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsSection
import dev.trackforge.player.core.settings.SettingsGroup
import androidx.compose.runtime.saveable.rememberSaveable
import dev.trackforge.player.feature.folders.FolderRulesScreen
import dev.trackforge.player.feature.folders.MusicRootsScreen
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * Settings root (§19): search bar over the full registry, then the fifteen section entries.
 * Section screens and search hits share the same typed control renderer driven by
 * [SettingDefinition.type].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel(), onBack: () -> Unit = {}) {
    val uiState by viewModel.uiState.collectAsState()
    val openSection = uiState.openSection
    val openEditorKey = uiState.openEditorKey
    var openGroupName by rememberSaveable { mutableStateOf<String?>(null) }
    val openGroup = SettingsGroup.entries.firstOrNull { it.name == openGroupName }
    BackHandler(enabled = openEditorKey != null || openSection != null || openGroup != null) {
        when {
            openEditorKey != null -> viewModel.closeEditor()
            openSection != null -> viewModel.closeSection()
            else -> openGroupName = null
        }
    }

    when (openEditorKey) {
        "audio.outputProfiles" -> {
            OutputProfilesScreen(onBack = viewModel::closeEditor)
            return
        }
        "eq.presets" -> {
            EqPresetsScreen(onBack = viewModel::closeEditor)
            return
        }
        "eq.bandEditor" -> {
            EqBandEditorScreen(onBack = viewModel::closeEditor)
            return
        }
        "reverb.params" -> {
            ReverbEditorScreen(onBack = viewModel::closeEditor)
            return
        }
        "variants.stemProfiles" -> {
            StemProfilesScreen(onBack = viewModel::closeEditor)
            return
        }
        "practice.speedTrainerDefaults" -> {
            SpeedTrainerDefaultsScreen(onBack = viewModel::closeEditor)
            return
        }
        "playback.sleepTimerDefaults" -> {
            SleepTimerDefaultsScreen(onBack = viewModel::closeEditor)
            return
        }
        "library.health" -> {
            LibraryHealthScreen(onBack = viewModel::closeEditor)
            return
        }
        "library.musicRoots" -> {
            MusicRootsScreen(onBack = viewModel::closeEditor)
            return
        }
        "library.variantMapping" -> {
            VariantMappingScreen(onBack = viewModel::closeEditor)
            return
        }
        "library.folderRules" -> {
            FolderRulesScreen(onBack = viewModel::closeEditor, title = "Folder Rules")
            return
        }
        "library.tagMask" -> {
            FolderRulesScreen(onBack = viewModel::closeEditor, title = "Tag mask")
            return
        }
        "ui.libraryTabs" -> {
            LibraryTabsScreen(onBack = viewModel::closeEditor)
            return
        }
        "ui.widgetOptions" -> {
            WidgetOptionsScreen(onBack = viewModel::closeEditor)
            return
        }
        "privacy.privateFoldersInfo" -> {
            PrivateFoldersScreen(onBack = viewModel::closeEditor)
            return
        }
        "devices.perDeviceRules" -> {
            DeviceRulesScreen(onBack = viewModel::closeEditor)
            return
        }
    }

    if (openSection != null) {
        val privacy by viewModel.privacyState.collectAsState()
        SectionScreen(
            section = openSection,
            rows = uiState.sectionRows,
            actionMessage = uiState.actionMessage,
            onBack = viewModel::closeSection,
            onSetValue = viewModel::setValue,
            onAction = viewModel::onAction,
            onOpenEditor = viewModel::openEditor,
            onClearActionMessage = viewModel::clearActionMessage,
            privacy = privacy.takeIf { openSection == SettingsSection.PRIVACY },
            onToggleReveal = viewModel::toggleReveal,
            onConfirmReveal = viewModel::confirmReveal,
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(openGroup?.title ?: "Settings") }, navigationIcon = {
                IconButton(onClick = { if (openGroup != null) openGroupName = null else onBack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            })
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                OutlinedTextField(
                    value = uiState.query,
                    onValueChange = viewModel::onQueryChange,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    label = { Text("Search settings") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (uiState.query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.onQueryChange("") }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                )
            }

            if (uiState.query.isNotBlank()) {
                if (uiState.searchHits.isEmpty()) {
                    item {
                        Text(
                            text = "No settings match \"${uiState.query}\".",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else {
                    items(uiState.searchHits, key = { it.definition.key }) { row ->
                        SettingControl(
                            definition = row.definition,
                            value = row.value,
                            showSectionLabel = true,
                            onSetValue = viewModel::setValue,
                            onAction = viewModel::onAction,
                            onOpenEditor = viewModel::openEditor,
                        )
                    }
                }
            } else if (openGroup == null) {
                items(SettingsGroup.entries, key = { it.name }) { group ->
                    ListItem(
                        headlineContent = { Text(group.title) },
                        supportingContent = { Text(group.summary) },
                        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                        modifier = Modifier.clickable { openGroupName = group.name },
                    )
                }
            } else {
                items(openGroup.sections, key = { it.route }) { section ->
                    ListItem(
                        headlineContent = { Text(section.title) },
                        trailingContent = {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                        },
                        modifier = Modifier.clickable { viewModel.openSection(section) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SectionScreen(
    section: SettingsSection,
    rows: List<SettingRowState>,
    actionMessage: String?,
    onBack: () -> Unit,
    onSetValue: (String, String) -> Unit,
    onAction: (String) -> Unit,
    onOpenEditor: (String) -> Unit,
    onClearActionMessage: () -> Unit,
    privacy: PrivacyState? = null,
    onToggleReveal: () -> RevealToggleResult = { RevealToggleResult.Hidden },
    onConfirmReveal: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(section.title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (privacy != null) {
                item {
                    val context = LocalContext.current
                    ListItem(
                        headlineContent = { Text("Reveal private folders") },
                        supportingContent = {
                            Text(
                                if (privacy.revealed) {
                                    "Visible this session · hides on app close" +
                                        if (privacy.autoHideOnScreenOff) " or screen off" else ""
                                } else {
                                    "Hidden until you reveal this session"
                                },
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = privacy.revealed,
                                onCheckedChange = {
                                    when (onToggleReveal()) {
                                        RevealToggleResult.NeedsBiometric -> {
                                            val activity = PrivacyAuth.findActivity(context)
                                            if (activity != null) {
                                                PrivacyAuth.authenticate(activity, onSuccess = onConfirmReveal)
                                            } else {
                                                onConfirmReveal()
                                            }
                                        }
                                        RevealToggleResult.Revealed, RevealToggleResult.Hidden -> Unit
                                    }
                                },
                            )
                        },
                    )
                }
            }
            if (actionMessage != null) {
                item {
                    Text(
                        text = actionMessage,
                        modifier = Modifier
                            .padding(16.dp)
                            .clickable { onClearActionMessage() },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            items(rows, key = { it.definition.key }) { row ->
                SettingControl(
                    definition = row.definition,
                    value = row.value,
                    showSectionLabel = false,
                    onSetValue = onSetValue,
                    onAction = onAction,
                    onOpenEditor = onOpenEditor,
                )
            }
        }
    }
}

@Composable
private fun SettingControl(
    definition: SettingDefinition,
    value: String,
    showSectionLabel: Boolean,
    onSetValue: (String, String) -> Unit,
    onAction: (String) -> Unit,
    onOpenEditor: (String) -> Unit,
) {
    val enabled = definition.enabled
    val supporting = buildString {
        if (showSectionLabel) {
            append(definition.section.title)
            if (definition.summary != null) append(" · ")
        }
        definition.summary?.let { append(it) }
    }.ifBlank { null }

    when (definition.type) {
        SettingControlType.TOGGLE -> {
            ListItem(
                headlineContent = { Text(definition.title) },
                supportingContent = supporting?.let { { Text(it) } },
                trailingContent = {
                    Switch(
                        checked = value.toBooleanStrictOrNull() ?: false,
                        onCheckedChange = { if (enabled) onSetValue(definition.key, it.toString()) },
                        enabled = enabled,
                    )
                },
            )
        }

        SettingControlType.SLIDER -> {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(definition.title, style = MaterialTheme.typography.bodyLarge)
                supporting?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (definition.intRange != null) {
                    val range = definition.intRange!!
                    val current = (value.toIntOrNull() ?: range.first).coerceIn(range)
                    Text("$current", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = current.toFloat(),
                        onValueChange = { if (enabled) onSetValue(definition.key, it.roundToInt().toString()) },
                        valueRange = range.first.toFloat()..range.last.toFloat(),
                        steps = (range.last - range.first - 1).coerceAtLeast(0),
                        enabled = enabled,
                    )
                } else if (definition.floatRange != null) {
                    val range = definition.floatRange!!
                    val current = (value.toFloatOrNull() ?: range.start).coerceIn(range.start, range.endInclusive)
                    Text(String.format("%.1f", current), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = current,
                        onValueChange = {
                            if (enabled) {
                                val stepped = (it / definition.floatStep).roundToInt() * definition.floatStep
                                onSetValue(definition.key, stepped.toString())
                            }
                        },
                        valueRange = range.start..range.endInclusive,
                        enabled = enabled,
                    )
                }
            }
        }

        SettingControlType.DROPDOWN -> {
            DropdownSettingRow(
                definition = definition,
                value = value,
                supporting = supporting,
                enabled = enabled,
                onSetValue = onSetValue,
                onOpenEditor = onOpenEditor.takeIf { definition.key == SettingsKeys.VARIANT_MAPPING },
            )
        }

        SettingControlType.MULTI_SELECT -> {
            MultiSelectRow(
                definition = definition,
                value = value,
                supporting = supporting,
                enabled = enabled,
                onSetValue = onSetValue,
            )
        }

        SettingControlType.LIST_EDITOR, SettingControlType.TEXT -> {
            var text by remember(definition.key, value) { mutableStateOf(displayListOrText(definition, value)) }
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(definition.title, style = MaterialTheme.typography.bodyLarge)
                supporting?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        if (enabled) {
                            val stored = if (definition.type == SettingControlType.LIST_EDITOR) {
                                encodeCommaList(it)
                            } else {
                                it
                            }
                            onSetValue(definition.key, stored)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    singleLine = definition.type == SettingControlType.TEXT,
                    enabled = enabled,
                    visualTransformation = if (definition.masked) {
                        PasswordVisualTransformation()
                    } else {
                        VisualTransformation.None
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (definition.masked) KeyboardType.Password else KeyboardType.Text,
                    ),
                )
            }
        }

        SettingControlType.ACTION -> {
            val available = enabled && definition.key in AVAILABLE_ACTIONS
            ListItem(
                headlineContent = { Text(definition.title) },
                supportingContent = { Text(if (available) supporting.orEmpty() else "Not available in this version") },
                trailingContent = {
                    TextButton(onClick = { onAction(definition.key) }, enabled = available) {
                        Text(when {
                            !available -> "Unavailable"
                            definition.key == "library.quickRescan" -> "Scan now"
                            definition.key == "advanced.clearWaveformCache" -> "Clear cache"
                            else -> "Scan stems"
                        })
                    }
                },
            )
        }

        SettingControlType.EDITOR -> {
            val wired = definition.key in WIRED_EDITORS
            ListItem(
                headlineContent = { Text(definition.title) },
                supportingContent = {
                    Text(
                        buildString {
                            supporting?.let { append(it); append(" · ") }
                            append(
                                when {
                                    !enabled -> "Disabled"
                                    wired -> "Tap to edit"
                                    else -> "Not available in this version"
                                },
                            )
                        },
                    )
                },
                trailingContent = {
                    if (enabled && wired) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                        )
                    }
                },
                modifier = Modifier.clickable(enabled = enabled && wired) {
                    onOpenEditor(definition.key)
                },
            )
        }

        SettingControlType.FOLDER_PICKER -> {
            ListItem(
                headlineContent = { Text(definition.title) },
                supportingContent = {
                    Text(
                        buildString {
                            supporting?.let { append(it); append(" · ") }
                            append("Not available in this version")
                        },
                    )
                },
            )
        }

        SettingControlType.INFO -> {
            ListItem(
                headlineContent = { Text(definition.title) },
                supportingContent = { Text(definition.summary.orEmpty()) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropdownSettingRow(
    definition: SettingDefinition,
    value: String,
    supporting: String?,
    enabled: Boolean,
    onSetValue: (String, String) -> Unit,
    onOpenEditor: ((String) -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = definition.options.firstOrNull { it.value == value }?.label ?: value
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(definition.title, style = MaterialTheme.typography.bodyLarge)
        supporting?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { if (enabled) expanded = it }) {
            OutlinedTextField(
                value = label,
                onValueChange = {},
                readOnly = true,
                enabled = enabled,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                definition.options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            onSetValue(definition.key, option.value)
                            expanded = false
                        },
                    )
                }
            }
        }
        if (onOpenEditor != null) {
            TextButton(
                onClick = { if (enabled) onOpenEditor(definition.key) },
                enabled = enabled,
            ) {
                Text("Mapping table")
            }
        }
    }
}

@Composable
private fun MultiSelectRow(
    definition: SettingDefinition,
    value: String,
    supporting: String?,
    enabled: Boolean,
    onSetValue: (String, String) -> Unit,
) {
    var selected by remember(value) { mutableStateOf(decodeJsonStringList(value).toSet()) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(definition.title, style = MaterialTheme.typography.bodyLarge)
        supporting?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        definition.options.chunked(3).forEach { chunk ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                chunk.forEach { option ->
                    FilterChip(
                        selected = option.value in selected,
                        onClick = {
                            if (!enabled) return@FilterChip
                            val next = if (option.value in selected) {
                                selected - option.value
                            } else {
                                selected + option.value
                            }
                            selected = next
                            onSetValue(definition.key, encodeJsonStringList(next.toList()))
                        },
                        label = { Text(option.label) },
                        enabled = enabled,
                    )
                }
            }
        }
    }
}

private fun displayListOrText(definition: SettingDefinition, value: String): String {
    if (definition.type != SettingControlType.LIST_EDITOR) return value
    return decodeJsonStringList(value).joinToString(", ")
}

private fun encodeCommaList(text: String): String {
    val items = text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    return encodeJsonStringList(items)
}

private fun decodeJsonStringList(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    return runCatching {
        Json.decodeFromString(ListSerializer(String.serializer()), raw)
    }.getOrElse {
        raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }
}

private fun encodeJsonStringList(items: List<String>): String =
    Json.encodeToString(ListSerializer(String.serializer()), items)

/** Registry keys that have a dedicated Compose editor screen. */
internal val AVAILABLE_ACTIONS = setOf(
    "library.quickRescan", "library.stemSilenceScan", "advanced.clearWaveformCache",
)

private val WIRED_EDITORS = setOf(
    "audio.outputProfiles",
    "eq.presets",
    "eq.bandEditor",
    "reverb.params",
    "variants.stemProfiles",
    "practice.speedTrainerDefaults",
    "playback.sleepTimerDefaults",
    "library.health",
    "library.musicRoots",
    "library.variantMapping",
    "library.folderRules",
    "library.tagMask",
    "ui.libraryTabs",
    "ui.widgetOptions",
    "privacy.privateFoldersInfo",
    "devices.perDeviceRules",
)
