package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

/** Thin M2 checkpoint: the §19.1 scanner-rules registry is editable, not a full settings-search UI (§0). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsState()

    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }) }) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item { SectionHeader("Library scanning") }
            item {
                SwitchRow(
                    title = "Lenient leading track numbers",
                    subtitle = "Ignore a leading track number even without a separator",
                    checked = uiState.lenientIgnoreLeadingTrackNumbers,
                    onCheckedChange = viewModel::setLenientIgnoreLeadingTrackNumbers,
                )
            }
            item {
                SwitchRow(
                    title = "Respect .nomedia",
                    subtitle = "Skip folders containing a .nomedia file",
                    checked = uiState.respectNoMedia,
                    onCheckedChange = viewModel::setRespectNoMedia,
                )
            }
            item {
                StringListRow(
                    title = "Instrumental suffixes",
                    subtitle = "Comma-separated filename suffixes that mark a variant as Instrumental",
                    value = uiState.instrumentalSuffixes,
                    onValueChange = viewModel::setInstrumentalSuffixes,
                )
            }
            item {
                StringListRow(
                    title = "Stems suffixes",
                    subtitle = "Comma-separated filename suffixes that mark a variant as Stems",
                    value = uiState.stemsSuffixes,
                    onValueChange = viewModel::setStemsSuffixes,
                )
            }
            item {
                StringListRow(
                    title = "Ignore patterns",
                    subtitle = "Comma-separated glob patterns excluded from scanning",
                    value = uiState.ignorePatterns,
                    onValueChange = viewModel::setIgnorePatterns,
                )
            }
            item {
                SwitchRow(
                    title = "Minimum duration filter",
                    subtitle = "Skip files shorter than the threshold below",
                    checked = uiState.minimumDurationFilterEnabled,
                    onCheckedChange = viewModel::setMinimumDurationFilterEnabled,
                )
            }
            item {
                IntRow(
                    title = "Minimum duration (seconds)",
                    value = uiState.minimumDurationSeconds,
                    onValueChange = viewModel::setMinimumDurationSeconds,
                )
            }
            item { HorizontalDivider() }
            item { SectionHeader("Play-count rule") }
            item {
                IntRow(
                    title = "Count threshold (% listened)",
                    value = uiState.statsCountThresholdPercent,
                    onValueChange = viewModel::setStatsCountThresholdPercent,
                )
            }
            item {
                IntRow(
                    title = "Count threshold (minutes)",
                    value = uiState.statsCountThresholdMinutes,
                    onValueChange = viewModel::setStatsCountThresholdMinutes,
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    ListItem(headlineContent = { Text(title, style = MaterialTheme.typography.titleSmall) })
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
    )
}

@Composable
private fun StringListRow(title: String, subtitle: String, value: List<String>, onValueChange: (List<String>) -> Unit) {
    var text by remember(value) { mutableStateOf(value.joinToString(", ")) }
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(subtitle) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                singleLine = true,
            )
        },
    )
    // Commit on every keystroke: the settings store already debounces via Room/Flow, and this
    // avoids needing a separate "save" affordance for a handful of rarely-edited fields.
    LaunchedEffect(text) {
        val parsed = text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (parsed != value) onValueChange(parsed)
    }
}

@Composable
private fun IntRow(title: String, value: Int, onValueChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = {
            OutlinedTextField(
                value = text,
                onValueChange = { input ->
                    text = input
                    input.toIntOrNull()?.let { if (it != value) onValueChange(it) }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.width(88.dp).padding(start = 8.dp),
            )
        },
    )
}
