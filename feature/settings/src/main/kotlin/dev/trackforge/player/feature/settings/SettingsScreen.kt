package dev.trackforge.player.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import dev.trackforge.player.feature.folders.FolderRulesScreen
import dev.trackforge.player.feature.folders.MusicRootsScreen
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import dev.trackforge.player.core.settings.ExperimentalFlags
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * Settings root (§19): search bar over the full registry, then the sixteen §19 entries in plan
 * order (Library … Advanced, About & licenses). A search hit jumps to its section, scrolls to
 * the row and flashes it. Section screens share one typed control renderer driven by
 * [SettingDefinition.type]; non-available keys render disabled with their milestone (R19-03).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: () -> Unit = {},
    /** §19.1 "Run setup again": reopens the §18.0 Setup flow (BN-214). */
    onRunSetup: () -> Unit = {},
    /** Opens straight into this editor (e.g. Library Health from the Setup completion card). */
    initialEditorKey: String? = null,
) {
    LaunchedEffect(initialEditorKey) { initialEditorKey?.let(viewModel::openEditor) }
    val uiState by viewModel.uiState.collectAsState()
    val openSection = uiState.openSection
    val openEditorKey = uiState.openEditorKey
    BackHandler(enabled = openEditorKey != null || openSection != null) {
        when {
            openEditorKey != null -> viewModel.closeEditor()
            else -> viewModel.closeSection()
        }
    }
    val screenContext = LocalContext.current
    val exportScope = rememberCoroutineScope()
    // §19.15 Export logs (BN-266): FileProvider temporary grant, written off the main thread.
    fun exportLogs() {
        exportScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    LogShare.shareIntent(screenContext, viewModel.logExportText(appVersion(screenContext)))
                }
            }.onSuccess { screenContext.startActivity(it) }
                .onFailure { Timber.e(it, "Log export failed") }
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
        // §19.16 (BN-195): the FFmpeg notice row opens the same screen, notice first.
        LICENSES_KEY, FFMPEG_NOTICE_KEY -> {
            LicensesScreen(onBack = viewModel::closeEditor)
            return
        }
        ExperimentalFlags.KEY -> {
            val raw by viewModel.observeValue(ExperimentalFlags.KEY).collectAsState(initial = "")
            ExperimentalFlagsScreen(
                raw = raw,
                onChange = { viewModel.setValue(ExperimentalFlags.KEY, it) },
                onBack = viewModel::closeEditor,
            )
            return
        }
    }

    if (openSection != null) {
        val privacy by viewModel.privacyState.collectAsState()
        SectionScreen(
            section = openSection,
            rows = uiState.sectionRows,
            highlightKey = uiState.highlightKey,
            onHighlightShown = viewModel::clearHighlight,
            actionMessage = uiState.actionMessage,
            onBack = viewModel::closeSection,
            onSetValue = viewModel::setValue,
            onAction = { key ->
                when (key) {
                    RUN_SETUP_ACTION -> onRunSetup()
                    // §19.15 (BN-266): the share sheet needs the Activity, so the screen runs it.
                    EXPORT_LOGS_ACTION -> exportLogs()
                    else -> viewModel.onAction(key)
                }
            },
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
            TopAppBar(title = { Text("Settings") }, navigationIcon = {
                IconButton(onClick = onBack) {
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
                        SearchHitRow(definition = row.definition, onClick = { viewModel.openSearchHit(row.definition) })
                    }
                }
            } else {
                items(uiState.sections, key = { it.route }) { section ->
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

/** A search result: jumps to the setting in its section (§19 root "jumps to the highlighted setting"). */
@Composable
private fun SearchHitRow(definition: SettingDefinition, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(definition.title) },
        supportingContent = {
            Text(
                buildString {
                    append(definition.section.title)
                    definition.summary?.takeIf { definition.type != SettingControlType.INFO }?.let {
                        append(" · ")
                        append(it)
                    }
                    definition.availability.label?.let {
                        append(" · ")
                        append(it)
                    }
                },
            )
        },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SectionScreen(
    section: SettingsSection,
    rows: List<SettingRowState>,
    highlightKey: String?,
    onHighlightShown: () -> Unit,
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
        val listState = rememberLazyListState()
        var flashKey by remember { mutableStateOf<String?>(null) }
        val headerCount = (if (privacy != null) 1 else 0) + (if (actionMessage != null) 1 else 0)
        LaunchedEffect(highlightKey, rows.size) {
            val key = highlightKey ?: return@LaunchedEffect
            val index = rows.indexOfFirst { it.definition.key == key }
            if (index < 0) return@LaunchedEffect
            listState.animateScrollToItem(index + headerCount)
            flashKey = key
            // Consuming the key restarts this effect; the reset lives in its own effect below.
            onHighlightShown()
        }
        LaunchedEffect(flashKey) {
            if (flashKey != null) {
                delay(HIGHLIGHT_MS)
                flashKey = null
            }
        }
        var pendingConfirm by remember { mutableStateOf<SettingDefinition?>(null) }
        val guardedAction: (String) -> Unit = { key ->
            val def = rows.firstOrNull { it.definition.key == key }?.definition
            if (def != null && key in CONFIRM_ACTIONS) pendingConfirm = def else onAction(key)
        }
        pendingConfirm?.let { def ->
            AlertDialog(
                onDismissRequest = { pendingConfirm = null },
                title = { Text(def.title) },
                text = { Text(CONFIRM_ACTIONS.getValue(def.key)) },
                confirmButton = {
                    TextButton(onClick = {
                        pendingConfirm = null
                        onAction(def.key)
                    }) { Text("Continue") }
                },
                dismissButton = { TextButton(onClick = { pendingConfirm = null }) { Text("Cancel") } },
            )
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(padding)) {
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
            itemsIndexed(rows, key = { _, row -> row.definition.key }) { _, row ->
                val highlight by animateColorAsState(
                    targetValue = if (row.definition.key == flashKey) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                    label = "settingHighlight",
                )
                Column(modifier = Modifier.background(highlight)) {
                    SettingControl(
                        definition = row.definition,
                        value = row.value,
                        showSectionLabel = false,
                        onSetValue = onSetValue,
                        onAction = guardedAction,
                        onOpenEditor = onOpenEditor,
                    )
                }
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
        if (showSectionLabel) append(definition.section.title)
        definition.summary?.let {
            if (isNotEmpty()) append(" · ")
            append(it)
        }
        definition.availability.label?.let {
            if (isNotEmpty()) append(" · ")
            append(it)
        }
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
                    val current = (value.toIntOrNull() ?: definition.defaultValue.toIntOrNull() ?: range.first)
                        .coerceIn(range)
                    Text("$current", style = MaterialTheme.typography.labelMedium)
                    val step = definition.intStep.coerceAtLeast(1)
                    Slider(
                        value = current.toFloat(),
                        onValueChange = { if (enabled) onSetValue(definition.key, it.roundToInt().toString()) },
                        valueRange = range.first.toFloat()..range.last.toFloat(),
                        steps = ((range.last - range.first) / step - 1).coerceAtLeast(0),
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
                supportingContent = {
                    Text(
                        when {
                            available -> supporting.orEmpty()
                            !enabled -> supporting.orEmpty()
                            else -> "Not available in this version"
                        },
                    )
                },
                trailingContent = {
                    TextButton(onClick = { onAction(definition.key) }, enabled = available) {
                        Text(ACTION_LABELS[definition.key] ?: "Run")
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
                            when {
                                !enabled -> Unit // availability label already in [supporting]
                                wired -> append("Tap to edit")
                                else -> append("Not available in this version")
                            }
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
                            append(supporting ?: "Not available in this version")
                        },
                    )
                },
            )
        }

        SettingControlType.INFO -> {
            val context = LocalContext.current
            val text = if (definition.key == APP_VERSION_KEY) appVersion(context) else supporting.orEmpty()
            val opensNotice = definition.key == FFMPEG_NOTICE_KEY
            ListItem(
                headlineContent = { Text(definition.title) },
                supportingContent = { Text(text) },
                trailingContent = {
                    if (opensNotice) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                modifier = if (opensNotice) Modifier.clickable { onOpenEditor(definition.key) } else Modifier,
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

/** Action keys with a handler in [SettingsViewModel.onAction]. */
internal val AVAILABLE_ACTIONS = setOf(
    "library.quickRescan", "library.fullRescan", "library.stemSilenceScan", "advanced.clearWaveformCache",
    "advanced.vacuumDb", RUN_SETUP_ACTION, EXPORT_LOGS_ACTION,
)

/** Handled by the screen (share sheet), not by [SettingsViewModel.onAction] (BN-266). */
internal const val EXPORT_LOGS_ACTION = "advanced.exportLogs"

/** Handled by navigation (the Setup route), not by [SettingsViewModel.onAction]. */
internal const val RUN_SETUP_ACTION = "library.runSetup"

private val ACTION_LABELS = mapOf(
    RUN_SETUP_ACTION to "Open",
    "library.fullRescan" to "Rescan",
    "library.quickRescan" to "Rescan",
    "library.stemSilenceScan" to "Scan stems",
    "advanced.clearWaveformCache" to "Clear cache",
    "advanced.vacuumDb" to "Run",
    EXPORT_LOGS_ACTION to "Export",
)

/** Actions that need an explicit confirmation first (§19.1 stem silence audit). */
private val CONFIRM_ACTIONS = mapOf(
    "library.stemSilenceScan" to
        "Measures silence in every stem file and writes .trackforge/stem-silence.json and .md " +
        "into each Stems root. Audio files are never modified.",
)

private const val HIGHLIGHT_MS = 1_500L

private const val APP_VERSION_KEY = "about.appVersion"
private const val LICENSES_KEY = "about.licenses"
private const val FFMPEG_NOTICE_KEY = "about.ffmpegNotice"

private fun appVersion(context: android.content.Context): String = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
        @Suppress("DEPRECATION")
        info.versionCode.toLong()
    }
    "${info.versionName} ($code)"
}.getOrDefault("Unknown")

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
    LICENSES_KEY,
    ExperimentalFlags.KEY,
)
