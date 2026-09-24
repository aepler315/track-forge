package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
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
import dev.trackforge.player.core.common.SleepTimer
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class SleepTimerDefaultsViewModel @Inject constructor(
    private val settings: SettingsRepository,
) : ViewModel() {

    val config: StateFlow<SleepTimer.Config> = settings.observeValue(SettingsKeys.SLEEP_TIMER_DEFAULTS)
        .map { SleepTimer.parseConfig(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SleepTimer.Config())

    fun save(config: SleepTimer.Config) {
        viewModelScope.launch {
            settings.setValue(SettingsKeys.SLEEP_TIMER_DEFAULTS, SleepTimer.encodeConfig(config))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerDefaultsScreen(
    onBack: () -> Unit,
    viewModel: SleepTimerDefaultsViewModel = hiltViewModel(),
) {
    val stored by viewModel.config.collectAsState()
    var draft by remember(stored) { mutableStateOf(stored) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sleep timer") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { viewModel.save(draft); onBack() }) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Text("Duration: ${draft.durationMin} min")
            Slider(
                value = draft.durationMin.toFloat(),
                onValueChange = { draft = draft.copy(durationMin = it.roundToInt()) },
                valueRange = 1f..180f,
                steps = 178,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Fade: ${draft.fadeSec} s")
            Slider(
                value = draft.fadeSec.toFloat(),
                onValueChange = { draft = draft.copy(fadeSec = it.roundToInt()) },
                valueRange = 0f..60f,
                steps = 59,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
            ListItem(
                headlineContent = { Text("Finish current track") },
                supportingContent = { Text("Wait for the song to end, then fade and pause") },
                trailingContent = {
                    Switch(
                        checked = draft.finishCurrent,
                        onCheckedChange = { draft = draft.copy(finishCurrent = it) },
                    )
                },
            )
        }
    }
}
