package dev.trackforge.player.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MenuAnchorType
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.data.output.AudioRouteMonitor
import dev.trackforge.player.core.data.output.OutputProfileStore
import dev.trackforge.player.core.model.OutputProfile
import dev.trackforge.player.core.settings.DeviceRule
import dev.trackforge.player.core.settings.DeviceRules
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

data class DeviceRulesUiState(
    val rules: List<DeviceRule> = DeviceRules.defaults(),
    val profiles: List<OutputProfile> = emptyList(),
    val editing: DeviceRule? = null,
)

@HiltViewModel
class DeviceRulesViewModel @Inject constructor(
    private val settings: SettingsRepository,
    profiles: OutputProfileStore,
    monitor: AudioRouteMonitor,
) : ViewModel() {

    private val editingKey = MutableStateFlow<String?>(null)

    val uiState: StateFlow<DeviceRulesUiState> = combine(
        settings.observeValue(SettingsKeys.PER_DEVICE_RULES),
        profiles.observeProfiles(),
        monitor.seenBluetooth,
        monitor.deviceKey,
        editingKey,
    ) { raw, profileList, seen, currentKey, editKey ->
        var rules = DeviceRules.parse(raw)
        for (bt in seen) {
            if (rules.none { it.deviceKey.equals(bt.key, true) }) {
                rules = DeviceRules.upsert(rules, DeviceRule(bt.key, bt.displayName))
            }
        }
        if (currentKey.startsWith("bt:") && rules.none { it.deviceKey.equals(currentKey, true) }) {
            rules = DeviceRules.upsert(rules, DeviceRule(currentKey, currentKey))
        }
        DeviceRulesUiState(
            rules = rules,
            profiles = profileList,
            editing = editKey?.let { DeviceRules.ruleFor(rules, it) },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DeviceRulesUiState())

    fun open(deviceKey: String) {
        editingKey.value = deviceKey
    }

    fun close() {
        editingKey.value = null
    }

    fun save(rule: DeviceRule) {
        viewModelScope.launch {
            val next = DeviceRules.upsert(uiState.value.rules, rule)
            settings.setValue(SettingsKeys.PER_DEVICE_RULES, DeviceRules.encode(next))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceRulesScreen(
    onBack: () -> Unit,
    viewModel: DeviceRulesViewModel = hiltViewModel(),
) {
    val ui by viewModel.uiState.collectAsState()
    val editing = ui.editing
    if (editing != null) {
        DeviceRuleEditor(
            rule = editing,
            profiles = ui.profiles,
            onBack = viewModel::close,
            onSave = {
                viewModel.save(it)
                viewModel.close()
            },
        )
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Per-device rules") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            items(ui.rules, key = { it.deviceKey }) { rule ->
                ListItem(
                    headlineContent = { Text(rule.displayName.ifBlank { rule.deviceKey }) },
                    supportingContent = {
                        Text(
                            buildString {
                                append(if (rule.autoResume) "Auto-resume" else "No resume")
                                append(" · ")
                                append(if (rule.autoplay) "Autoplay ${DeviceRules.startSourceLabel(rule.startSource)}" else "No autoplay")
                                if (rule.delaySec > 0) append(" · ${rule.delaySec}s delay")
                            },
                        )
                    },
                    trailingContent = {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    },
                    modifier = Modifier.clickable { viewModel.open(rule.deviceKey) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceRuleEditor(
    rule: DeviceRule,
    profiles: List<OutputProfile>,
    onBack: () -> Unit,
    onSave: (DeviceRule) -> Unit,
) {
    var draft by remember(rule.deviceKey) { mutableStateOf(rule) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(draft.displayName.ifBlank { draft.deviceKey }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { onSave(draft) }) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            ListItem(
                headlineContent = { Text("Auto-resume on connect") },
                trailingContent = {
                    Switch(checked = draft.autoResume, onCheckedChange = { draft = draft.copy(autoResume = it) })
                },
            )
            ListItem(
                headlineContent = { Text("Autoplay on connect") },
                trailingContent = {
                    Switch(checked = draft.autoplay, onCheckedChange = { draft = draft.copy(autoplay = it) })
                },
            )
            Text("Start source", modifier = Modifier.padding(top = 12.dp))
            SourceDropdown(
                value = draft.startSource,
                onChange = { draft = draft.copy(startSource = it) },
            )
            Text("Bound output profile", modifier = Modifier.padding(top = 12.dp))
            ProfileDropdown(
                value = draft.profileKey,
                profiles = profiles,
                onChange = { draft = draft.copy(profileKey = it) },
            )
            val volumeOn = draft.volumePercent != null
            ListItem(
                headlineContent = { Text("Volume preset") },
                trailingContent = {
                    Switch(
                        checked = volumeOn,
                        onCheckedChange = { on ->
                            draft = draft.copy(volumePercent = if (on) 80 else null)
                        },
                    )
                },
            )
            val volumePercent = draft.volumePercent
            if (volumePercent != null) {
                Text("$volumePercent%")
                Slider(
                    value = volumePercent.toFloat(),
                    onValueChange = { draft = draft.copy(volumePercent = it.roundToInt()) },
                    valueRange = 0f..100f,
                )
            }
            Text("Connect delay: ${draft.delaySec}s", modifier = Modifier.padding(top = 12.dp))
            Slider(
                value = draft.delaySec.toFloat(),
                onValueChange = { draft = draft.copy(connectDelayMs = it.roundToInt() * 1_000) },
                valueRange = 0f..5f,
                steps = 4,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceDropdown(value: String, onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        androidx.compose.material3.OutlinedTextField(
            value = DeviceRules.startSourceLabel(value),
            onValueChange = {},
            readOnly = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DeviceRules.START_SOURCES.forEach { id ->
                DropdownMenuItem(
                    text = { Text(DeviceRules.startSourceLabel(id)) },
                    onClick = {
                        onChange(id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileDropdown(
    value: String?,
    profiles: List<OutputProfile>,
    onChange: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = profiles.firstOrNull { it.deviceKey.equals(value, true) }?.displayName ?: "None"
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        androidx.compose.material3.OutlinedTextField(
            value = label,
            onValueChange = {},
            readOnly = true,
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("None") }, onClick = { onChange(null); expanded = false })
            profiles.forEach { profile ->
                DropdownMenuItem(
                    text = { Text(profile.displayName) },
                    onClick = {
                        onChange(profile.deviceKey)
                        expanded = false
                    },
                )
            }
        }
    }
}
