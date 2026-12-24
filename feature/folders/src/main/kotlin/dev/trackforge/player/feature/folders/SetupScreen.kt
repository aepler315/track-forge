package dev.trackforge.player.feature.folders

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.saveable.rememberSaveable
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
    var showPlex by rememberSaveable { mutableStateOf(false) }
    var pendingType by remember { mutableStateOf(RootType.MAIN) }
    // A tree that already had a persisted grant (an existing root) keeps it when its preview is cancelled.
    var pendingWasGranted by remember { mutableStateOf(false) }

    val grantFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            pendingWasGranted = context.contentResolver.persistedUriPermissions.any { it.uri == uri }
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(uri, grantFlags)
            }.isSuccess
            // R18.0-03: preview first; the root is added only on Confirm (BN-262).
            if (granted) viewModel.onPicked(uri.toString(), pendingType)
        }
    }
    fun pick(type: RootType) {
        pendingType = type
        picker.launch(null)
    }
    fun cancelPending() {
        val uri = viewModel.cancelPending() ?: return
        if (!pendingWasGranted) {
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), grantFlags) }
        }
    }
    // R18.0-01: Skip, close and Done all count as "setup completed" (no auto-open next launch).
    val leave = {
        cancelPending()
        viewModel.markCompleted()
        onExit()
    }
    if (showPlex) {
        PlexScreen(onBack = { showPlex = false })
        return
    }
    // System back: drop a pending pick first, otherwise leave like Skip (BN-262).
    BackHandler {
        if (flow.pending != null) cancelPending() else leave()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Setup") },
                actions = {
                    IconButton(onClick = leave) { Icon(Icons.Filled.Close, contentDescription = "Leave setup") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val pending = flow.pending
            when {
                pending != null -> DryRunCard(
                    pending = pending,
                    canConfirm = flow.canConfirm,
                    onConfirm = viewModel::confirm,
                    onCancel = ::cancelPending,
                )
                flow.step == SetupStep.WELCOME -> Welcome(
                    hasMain = hasMain,
                    added = flow.mainAdded,
                    onPick = { pick(RootType.MAIN) },
                    onPlex = { showPlex = true },
                    onNext = viewModel::next,
                    onSkip = leave,
                )
                flow.step == SetupStep.VARIANTS -> Variants(
                    added = flow.variantsAdded,
                    onPickInstrumentals = { pick(RootType.INSTRUMENTAL) },
                    onPickStems = { pick(RootType.STEMS) },
                    onNext = viewModel::next,
                )
                flow.step == SetupStep.SCANNING -> Scanning(summary, onBrowse = leave)
                else -> Done(summary, onOpenHealth = onOpenHealth, onDone = leave)
            }
        }
    }
}

@Composable
private fun Welcome(hasMain: Boolean, added: Int, onPick: () -> Unit, onPlex: () -> Unit, onNext: () -> Unit, onSkip: () -> Unit) {
    Text("Welcome to TrackForge", style = MaterialTheme.typography.headlineSmall)
    Text(
        "TrackForge plays music from folders you choose. Your main music folder holds your songs. " +
            "Instrumentals and Stems folders hold alternate versions of those songs (a backing track, or " +
            "separate parts) in a mirrored folder tree, and are matched to the main songs.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text("Step 1: pick your main music folder.", style = MaterialTheme.typography.titleMedium)
    Button(onClick = onPick) { Text(if (added > 0) "Add another main folder" else "Pick music folder") }
    OutlinedButton(onClick = onPlex) { Text("Use a Plex server") }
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

/**
 * R18.0-03 dry-run preview (BN-262): what a scan of the picked tree would take in, before anything
 * is committed — "N matched / N orphans" plus a mirrored-tree example for a variant tree.
 */
@Composable
private fun DryRunCard(pending: PendingRoot, canConfirm: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val kind = when (pending.type) {
        RootType.MAIN -> "main music folder"
        RootType.INSTRUMENTAL -> "Instrumentals folder"
        RootType.STEMS -> "Stems folder"
    }
    Text("Preview: $kind", style = MaterialTheme.typography.titleMedium)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val preview = pending.preview
            when {
                preview == null -> {
                    Text("Checking what a scan would find…", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                preview.error != null -> Text(
                    "This folder could not be read: ${preview.error}",
                    color = MaterialTheme.colorScheme.error,
                )
                else -> {
                    previewLines(preview).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (preview.orphanSamples.isNotEmpty()) {
                        Text("Unmatched, for example:", style = MaterialTheme.typography.labelMedium)
                        preview.orphanSamples.forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (pending.type != RootType.MAIN) {
                Text(
                    "Matching mirrors your main folder: Artist/Album/01 Song.flac ↔ " +
                        if (pending.type == RootType.STEMS) "Artist/Album/01 Song (Stems)/drums.flac" else "Artist/Album/01 Song (Instrumental).flac",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onConfirm, enabled = canConfirm) { Text("Add folder") }
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

/** Plain-language preview lines; pure so the wording is unit-tested. */
internal fun previewLines(preview: dev.trackforge.player.core.data.scan.ScanDryRunPreview): List<String> = buildList {
    if (preview.rootExcluded) add("This folder holds a .nomedia file, so a scan would skip it entirely.")
    when (preview.type) {
        RootType.MAIN -> add("${preview.included} audio files would be scanned.")
        RootType.INSTRUMENTAL, RootType.STEMS -> {
            val unit = if (preview.type == RootType.STEMS) "stem sets" else "instrumentals"
            add("${preview.matched} matched / ${preview.orphans} orphans")
            add("${preview.included} $unit found; ${preview.matched} match a song in your main folders.")
        }
    }
    if (preview.ignoredFiles > 0 || preview.excludedDirs > 0) {
        add("Excluded by your rules: ${preview.ignoredFiles} files, ${preview.excludedDirs} folders (.nomedia, hidden folders, ignore patterns).")
    } else {
        add("Nothing is excluded by your rules.")
    }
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
