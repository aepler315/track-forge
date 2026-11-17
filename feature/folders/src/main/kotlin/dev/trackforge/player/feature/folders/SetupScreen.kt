package dev.trackforge.player.feature.folders

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.data.setup.SetupSummary
import dev.trackforge.player.core.model.RootType

/**
 * §18.0 first-run Setup (R18.0-01..05, BN-214), reopened by Settings → Library → Run setup again.
 * [onExit] leaves Setup (Skip, the close button or Done); [onOpenHealth] opens Library Health from
 * the completion card's orphan line.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(
    onExit: () -> Unit,
    onOpenHealth: () -> Unit = {},
    viewModel: SetupViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val flow by viewModel.flow.collectAsState()
    val hasMain by viewModel.hasMainRoot.collectAsState()
    val summary by viewModel.summary.collectAsState()
    var pendingType by remember { mutableStateOf(RootType.MAIN) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }.isSuccess
            if (granted) viewModel.addRoot(uri.toString(), pendingType)
        }
    }
    fun pick(type: RootType) {
        pendingType = type
        picker.launch(null)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Setup") },
                actions = {
                    IconButton(onClick = onExit) { Icon(Icons.Filled.Close, contentDescription = "Leave setup") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (flow.step) {
                SetupStep.WELCOME -> Welcome(
                    hasMain = hasMain,
                    added = flow.mainAdded,
                    onPick = { pick(RootType.MAIN) },
                    onNext = viewModel::next,
                    onSkip = onExit,
                )
                SetupStep.VARIANTS -> Variants(
                    added = flow.variantsAdded,
                    onPickInstrumentals = { pick(RootType.INSTRUMENTAL) },
                    onPickStems = { pick(RootType.STEMS) },
                    onNext = viewModel::next,
                )
                SetupStep.SCANNING -> Scanning(summary, onBrowse = onExit)
                SetupStep.DONE -> Done(summary, onOpenHealth = onOpenHealth, onDone = onExit)
            }
        }
    }
}

@Composable
private fun Welcome(hasMain: Boolean, added: Int, onPick: () -> Unit, onNext: () -> Unit, onSkip: () -> Unit) {
    Text("Welcome to TrackForge", style = MaterialTheme.typography.headlineSmall)
    Text(
        "TrackForge plays music from folders you choose. Your main music folder holds your songs. " +
            "Instrumentals and Stems folders hold alternate versions of those songs (a backing track, or " +
            "separate parts) in a mirrored folder tree, and are matched to the main songs.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text("Step 1: pick your main music folder.", style = MaterialTheme.typography.titleMedium)
    Button(onClick = onPick) { Text(if (added > 0) "Add another main folder" else "Pick music folder") }
    if (added > 0) Text("$added main folder(s) added. Scanning has started.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onNext, enabled = hasMain) { Text("Continue") }
        TextButton(onClick = onSkip) { Text("Skip setup") }
    }
}

@Composable
private fun Variants(added: Int, onPickInstrumentals: () -> Unit, onPickStems: () -> Unit, onNext: () -> Unit) {
    Text("Step 2 (optional): alternate versions", style = MaterialTheme.typography.titleMedium)
    Text(
        "If you keep instrumentals or stems, pick their folders. They should mirror your main folder " +
            "(for example Artist/Album/01 Song.flac in both). You can add or change these later in " +
            "Settings → Library → Music folders.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onPickInstrumentals) { Text("Instrumentals folder") }
        OutlinedButton(onClick = onPickStems) { Text("Stems folder") }
    }
    if (added > 0) Text("$added folder(s) added.", style = MaterialTheme.typography.bodySmall)
    Button(onClick = onNext) { Text(if (added > 0) "Continue" else "Skip this step") }
}

@Composable
private fun Scanning(summary: SetupSummary, onBrowse: () -> Unit) {
    Text("Step 3: scanning", style = MaterialTheme.typography.titleMedium)
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    Text("${summary.songs} songs found so far.", style = MaterialTheme.typography.bodyMedium)
    Text(
        "You can start browsing now. The library fills in as the scan runs.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = onBrowse) { Text("Browse now") }
}

@Composable
private fun Done(summary: SetupSummary, onOpenHealth: () -> Unit, onDone: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Setup complete", style = MaterialTheme.typography.titleMedium)
            if (summary.scanning) Text("A scan is still running; these numbers will grow.", style = MaterialTheme.typography.bodySmall)
            Text("${summary.songs} songs")
            Text("${summary.instrumentals} instrumentals matched")
            Text("${summary.stemSets} stem sets matched")
            if (summary.orphans > 0) {
                TextButton(onClick = onOpenHealth) { Text("${summary.orphans} unmatched (open Library Health)") }
            } else {
                Text("No unmatched instrumentals or stems")
            }
        }
    }
    Button(onClick = onDone) { Text("Done") }
}
