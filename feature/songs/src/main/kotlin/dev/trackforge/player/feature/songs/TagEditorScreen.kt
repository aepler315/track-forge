package dev.trackforge.player.feature.songs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.trackforge.player.core.common.TagFields

/** §15 single-song tag editor: fields, Fetch, save, restore from backup blob. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagEditorScreen(
    songId: Long,
    onDone: () -> Unit,
    viewModel: TagEditorViewModel = hiltViewModel(),
) {
    LaunchedEffect(songId) { viewModel.load(songId) }
    val ui by viewModel.uiState.collectAsState()
    val fields = ui.fields

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Edit tags") },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = viewModel::fetch, enabled = !ui.fetching) {
                        Text(if (ui.fetching) "…" else "Fetch")
                    }
                    if (ui.hasBackup) {
                        TextButton(onClick = viewModel::restore) { Text("Restore") }
                    }
                    TextButton(onClick = viewModel::save) { Text("Save") }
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
            Text(ui.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ui.message?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            Field("Title", fields.title.orEmpty()) { viewModel.update(fields.copy(title = TagFields.blankToNull(it))) }
            Field("Artist", fields.artist.orEmpty()) { viewModel.update(fields.copy(artist = TagFields.blankToNull(it))) }
            Field("Album", fields.album.orEmpty()) { viewModel.update(fields.copy(album = TagFields.blankToNull(it))) }
            Field("Album artist", fields.albumArtist.orEmpty()) {
                viewModel.update(fields.copy(albumArtist = TagFields.blankToNull(it)))
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Field(
                    "Track",
                    fields.trackNo?.toString().orEmpty(),
                    keyboard = KeyboardType.Number,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                ) { viewModel.update(fields.copy(trackNo = TagFields.parseInt(it))) }
                Field(
                    "Total",
                    fields.trackTotal?.toString().orEmpty(),
                    keyboard = KeyboardType.Number,
                    modifier = Modifier.weight(1f),
                ) { viewModel.update(fields.copy(trackTotal = TagFields.parseInt(it))) }
            }
            Field("Disc", fields.discNo?.toString().orEmpty(), keyboard = KeyboardType.Number) {
                viewModel.update(fields.copy(discNo = TagFields.parseInt(it)))
            }
            Field("Year", fields.year?.toString().orEmpty(), keyboard = KeyboardType.Number) {
                viewModel.update(fields.copy(year = TagFields.parseInt(it)))
            }
            Field("Genre", fields.genre.orEmpty()) { viewModel.update(fields.copy(genre = TagFields.blankToNull(it))) }
            Field("Composer", fields.composer.orEmpty()) {
                viewModel.update(fields.copy(composer = TagFields.blankToNull(it)))
            }
            Field("Comment", fields.comment.orEmpty()) {
                viewModel.update(fields.copy(comment = TagFields.blankToNull(it)))
            }
            Field("Art (URI)", fields.artSource.orEmpty()) {
                viewModel.update(fields.copy(artSource = TagFields.blankToNull(it)))
            }
            if (ui.candidates.isNotEmpty()) {
                Text("Candidates", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                ui.candidates.forEach { c ->
                    ListItem(
                        headlineContent = { Text(c.title ?: "(no title)") },
                        supportingContent = {
                            Text(listOfNotNull(c.artist, c.album, c.year?.toString(), c.source).joinToString(" · "))
                        },
                        modifier = Modifier.clickable { viewModel.applyCandidate(c) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
}
