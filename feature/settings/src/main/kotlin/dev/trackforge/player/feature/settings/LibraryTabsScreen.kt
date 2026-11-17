package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.trackforge.player.core.settings.LibraryTab
import dev.trackforge.player.core.settings.LibraryTabs
import dev.trackforge.player.core.settings.SettingsKeys
import dev.trackforge.player.core.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryTabsViewModel @Inject constructor(
    private val settings: SettingsRepository,
) : ViewModel() {

    val tabs: StateFlow<List<LibraryTab>> = settings.observeValue(SettingsKeys.LIBRARY_TABS)
        .map { LibraryTabs.parse(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryTabs.ALL)

    fun toggle(id: String) = persist(LibraryTabs.toggleLibraryView(tabs.value, id))

    fun move(from: Int, to: Int) {
        val views = tabs.value.filter { it.id in LibraryTabs.VIEW_IDS }.toMutableList()
        if (from !in views.indices || to !in views.indices) return
        views.add(to, views.removeAt(from))
        persist(views + tabs.value.filter { it.id !in LibraryTabs.VIEW_IDS })
    }

    private fun persist(next: List<LibraryTab>) {
        viewModelScope.launch { settings.setValue(SettingsKeys.LIBRARY_TABS, LibraryTabs.encode(next)) }
    }
}

/** §19.8 Library views: reorder + hide Artists, Albums, Songs (at least one stays visible). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryTabsScreen(
    onBack: () -> Unit,
    viewModel: LibraryTabsViewModel = hiltViewModel(),
) {
    val storedTabs by viewModel.tabs.collectAsState()
    val tabs = storedTabs.filter { it.id in LibraryTabs.VIEW_IDS }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Library views") },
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
                    text = "Choose the views shown inside Library. The first view opens by default. Folders, Playlists, and Search always stay in the bottom navigation.",
                    modifier = Modifier.padding(16.dp),
                )
            }
            itemsIndexed(tabs, key = { _, tab -> tab.id }) { index, tab ->
                ListItem(
                    headlineContent = { Text(tab.label) },
                    trailingContent = {
                        Row {
                            IconButton(
                                onClick = { viewModel.move(index, index - 1) },
                                enabled = index > 0,
                            ) {
                                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
                            }
                            IconButton(
                                onClick = { viewModel.move(index, index + 1) },
                                enabled = index < tabs.lastIndex,
                            ) {
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move down")
                            }
                            Switch(
                                checked = tab.enabled,
                                onCheckedChange = { viewModel.toggle(tab.id) },
                            )
                        }
                    },
                )
            }
        }
    }
}
