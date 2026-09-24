package dev.trackforge.player.feature.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import dev.trackforge.player.core.settings.WidgetOptions
import dev.trackforge.player.core.settings.WidgetStyle
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WidgetEditorRow(
    val id: String,
    val label: String,
    val style: WidgetStyle,
)

@HiltViewModel
class WidgetOptionsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    val options: StateFlow<Map<String, WidgetStyle>> =
        settings.observeValue(SettingsKeys.WIDGET_OPTIONS)
            .map { WidgetOptions.parse(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), mapOf(WidgetOptions.DEFAULT_ID to WidgetOptions.DEFAULT))

    fun rows(context: Context): List<WidgetEditorRow> {
        val map = options.value
        val installed = installed(context)
        return listOf(
            WidgetEditorRow(WidgetOptions.DEFAULT_ID, "Default for new widgets", WidgetOptions.styleFor(map, -1)),
        ) + installed.map { (id, label) ->
            WidgetEditorRow(id.toString(), "$label #$id", WidgetOptions.styleFor(map, id))
        }
    }

    fun setTheme(id: String, theme: String) {
        val current = options.value
        val style = (if (id == WidgetOptions.DEFAULT_ID) current[WidgetOptions.DEFAULT_ID] else WidgetOptions.styleFor(current, id.toIntOrNull() ?: -1))
            ?: WidgetOptions.DEFAULT
        persist(WidgetOptions.set(current, id, style.copy(theme = theme)))
    }

    fun setTransparency(id: String, transparency: Int) {
        val current = options.value
        val style = (if (id == WidgetOptions.DEFAULT_ID) current[WidgetOptions.DEFAULT_ID] else WidgetOptions.styleFor(current, id.toIntOrNull() ?: -1))
            ?: WidgetOptions.DEFAULT
        persist(WidgetOptions.set(current, id, style.copy(transparency = transparency)))
    }

    private fun persist(next: Map<String, WidgetStyle>) {
        viewModelScope.launch { settings.setValue(SettingsKeys.WIDGET_OPTIONS, WidgetOptions.encode(next)) }
    }

    private fun installed(context: Context): List<Pair<Int, String>> {
        val mgr = AppWidgetManager.getInstance(context)
        return WidgetOptions.PROVIDERS.flatMap { (cls, label) ->
            mgr.getAppWidgetIds(ComponentName(appContext.packageName, cls)).map { it to label }
        }
    }
}

/** §19.8 Widget options: per-widget theme and transparency. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetOptionsScreen(
    onBack: () -> Unit,
    viewModel: WidgetOptionsViewModel = hiltViewModel(),
) {
    val options by viewModel.options.collectAsState()
    val context = LocalContext.current
    val rows = viewModel.rows(context)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Widget options") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    text = "Theme and transparency apply per widget. Place a widget on the home screen to style it.",
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(rows, key = { it.id }) { row ->
                val style = if (row.id == WidgetOptions.DEFAULT_ID) {
                    options[WidgetOptions.DEFAULT_ID] ?: WidgetOptions.DEFAULT
                } else {
                    WidgetOptions.styleFor(options, row.id.toIntOrNull() ?: -1)
                }
                ListItem(
                    headlineContent = { Text(row.label) },
                    supportingContent = {
                        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Row {
                                FilterChip(
                                    selected = style.theme == WidgetOptions.THEME_SYSTEM,
                                    onClick = { viewModel.setTheme(row.id, WidgetOptions.THEME_SYSTEM) },
                                    label = { Text("System") },
                                )
                                FilterChip(
                                    selected = style.theme == WidgetOptions.THEME_LIGHT,
                                    onClick = { viewModel.setTheme(row.id, WidgetOptions.THEME_LIGHT) },
                                    label = { Text("Light") },
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                                FilterChip(
                                    selected = style.theme == WidgetOptions.THEME_DARK,
                                    onClick = { viewModel.setTheme(row.id, WidgetOptions.THEME_DARK) },
                                    label = { Text("Dark") },
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                            Text("Transparency ${style.transparency}%", modifier = Modifier.padding(top = 8.dp))
                            Slider(
                                value = style.transparency.toFloat(),
                                onValueChange = { viewModel.setTransparency(row.id, it.toInt()) },
                                valueRange = 0f..80f,
                            )
                        }
                    },
                )
            }
        }
    }
}
