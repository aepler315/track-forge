package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import dev.trackforge.player.core.common.SpeedTrainer
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SpeedTrainerDefaultsViewModel @Inject constructor(
    private val settings: SettingsRepository,
) : ViewModel() {

    val config: StateFlow<SpeedTrainer.Config> = settings.observeValue(SettingsKeys.SPEED_TRAINER_DEFAULTS)
        .map { SpeedTrainer.parseConfig(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SpeedTrainer.Config())

    fun save(config: SpeedTrainer.Config) {
        viewModelScope.launch {
            settings.setValue(SettingsKeys.SPEED_TRAINER_DEFAULTS, SpeedTrainer.encodeConfig(config))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedTrainerDefaultsScreen(
    onBack: () -> Unit,
    viewModel: SpeedTrainerDefaultsViewModel = hiltViewModel(),
) {
    val stored by viewModel.config.collectAsState()
    var draft by remember(stored) { mutableStateOf(stored) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Speed trainer defaults") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { viewModel.save(draft) }) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Used when you start the trainer from Now Playing. " +
                    "Default script: 70% → 100% in +2% steps, 3 passes per step, then continue.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LabeledSlider("Start %", draft.startPct, 25f..200f) { draft = draft.copy(startPct = it) }
            LabeledSlider("Increment %", draft.incrementPct, -10f..10f) {
                val v = it.coerceIn(-10, 10).let { n -> if (n == 0) 1 else n }
                draft = draft.copy(incrementPct = v)
            }
            LabeledSlider("Passes per step", draft.passesPerStep, 1f..8f) {
                draft = draft.copy(passesPerStep = it.coerceIn(1, 8))
            }
            LabeledSlider("Target %", draft.targetPct, 25f..200f) { draft = draft.copy(targetPct = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = draft.onComplete == SpeedTrainer.OnComplete.CONTINUE,
                    onClick = { draft = draft.copy(onComplete = SpeedTrainer.OnComplete.CONTINUE) },
                    label = { Text("Continue") },
                )
                FilterChip(
                    selected = draft.onComplete == SpeedTrainer.OnComplete.STOP,
                    onClick = { draft = draft.copy(onComplete = SpeedTrainer.OnComplete.STOP) },
                    label = { Text("Stop") },
                )
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text("$label $value", style = MaterialTheme.typography.labelMedium)
        Slider(
            value = value.toFloat().coerceIn(range.start, range.endInclusive),
            onValueChange = { onChange(it.toInt()) },
            valueRange = range,
        )
    }
}
