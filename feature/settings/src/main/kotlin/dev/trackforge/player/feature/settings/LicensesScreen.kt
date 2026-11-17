package dev.trackforge.player.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.trackforge.player.engine.audio.NativeBuildInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * §19.16 About & licenses (BN-195): the FFmpeg notice (LGPLv2.1 statement, the licence and exact
 * configure line reported by the loaded libffmpeg.so) and the open-source licence list generated
 * from the checked-in inventory, each opening its full licence text.
 *
 * Asset and native reads run on [Dispatchers.IO] (StrictMode, BN-106).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<LicenseEntry>?>(null) }
    var ffmpegText by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<LicenseEntry?>(null) }
    var openText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        entries = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(LicenseInventory.INVENTORY_ASSET).bufferedReader().use { it.readText() }
            }.map { LicenseInventory.displayed(LicenseInventory.parse(it)) }.getOrDefault(emptyList())
        }
        ffmpegText = withContext(Dispatchers.IO) {
            val info = NativeBuildInfo.ffmpeg()
            FfmpegNotice.text(info?.license, info?.configuration, info?.version)
        }
    }
    LaunchedEffect(open) {
        val path = open?.licenseText
        openText = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("${LicenseInventory.ASSET_DIR}/$path").bufferedReader().use { it.readText() }
            }.getOrDefault("Licence text not found: $path")
        }
    }
    BackHandler(enabled = open != null) { open = null }

    val current = open
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(current?.name ?: "Open-source licenses") },
                navigationIcon = {
                    IconButton(onClick = { if (current != null) open = null else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (current != null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            ) {
                Text(listOfNotNull(current.version, current.license).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
                current.url?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                SelectionContainer {
                    Text(
                        openText ?: "Loading…",
                        modifier = Modifier.padding(top = 12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            return@Scaffold
        }
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding)) {
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("FFmpeg notice", style = MaterialTheme.typography.titleMedium)
                        SelectionContainer {
                            Text(
                                ffmpegText ?: FfmpegNotice.STATEMENT,
                                modifier = Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            items(entries.orEmpty(), key = { it.id }) { entry ->
                ListItem(
                    headlineContent = { Text(entry.name) },
                    supportingContent = { Text(listOfNotNull(entry.version, entry.license).joinToString(" · ")) },
                    modifier = Modifier.clickable { open = entry },
                )
            }
        }
    }
}
