package dev.trackforge.player.app.interchange

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.AndroidEntryPoint
import dev.trackforge.player.app.MainActivity
import dev.trackforge.player.core.data.eq.WseqCodec
import dev.trackforge.player.core.data.eq.WseqImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

/**
 * §20 [R20-16] / [R20-22] VIEW/SEND handler for TrackForge interchange files (BN-163).
 *
 * The file is read here, where the URI grant lives, at most [WseqCodec.MAX_BYTES] and off the main
 * thread, then validated by the same [WseqImporter] the EQ presets screen uses. Only `.wseq` is
 * importable today; other envelopes and archives get a clear "not supported yet" message, and
 * nothing is applied unless the whole file validates.
 */
@AndroidEntryPoint
class InterchangeImportActivity : ComponentActivity() {

    @Inject lateinit var importer: WseqImporter

    /**
     * Survives configuration changes, so a rotation neither re-reads nor loses the result. After
     * process death the ViewModel is new ([handled] false), so the intent is handled again instead of
     * leaving the screen on Working forever.
     */
    class State : ViewModel() {
        val ui = MutableStateFlow<ImportUi>(ImportUi.Working)
        var handled = false
    }

    private val state: State by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val current by state.ui.collectAsState()
                    ImportResult(current)
                }
            }
        }
        if (!state.handled) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val clip = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        val source = InterchangeIntent.source(
            action = intent.action,
            data = intent.dataString,
            stream = stream?.toString(),
            clip = clip?.toString(),
        )
        state.handled = true
        val target = state.ui
        target.value = ImportUi.Working
        // The read grant belongs to this app's uid, so the application resolver can use it and the
        // coroutine does not hold on to an activity a rotation destroyed.
        val resolver = applicationContext.contentResolver
        // viewModelScope: a rotation mid-read keeps the one read running instead of restarting it.
        state.viewModelScope.launch {
            target.value = when (source) {
                is InterchangeIntent.Source.Invalid -> ImportUi.Done(false, "Import rejected: ${source.message}")
                is InterchangeIntent.Source.Document -> try {
                    val bytes = withContext(Dispatchers.IO) {
                        resolver.openInputStream(Uri.parse(source.uri))?.use { WseqCodec.readCapped(it) }
                    }
                    // Validate only: the working EQ is replaced after the user confirms.
                    ImportUi.afterValidation(withContext(Dispatchers.Default) { WseqImporter.classify(bytes) })
                } catch (t: Exception) {
                    Timber.w(t, "Shared interchange file could not be read")
                    ImportUi.Done(false, "Import rejected: Could not read the file")
                }
            }
        }
    }

    /** The user confirmed: add the validated preset and load it as the working EQ. */
    private fun confirm(pending: ImportUi.Confirm) {
        val target = state.ui
        if (target.value != pending) return
        target.value = ImportUi.Working
        val importer = importer
        state.viewModelScope.launch {
            val outcome = withContext(kotlinx.coroutines.NonCancellable) { importer.import(pending.result) }
            target.value = ImportUi.Done(outcome is WseqImporter.Outcome.Imported, outcome.message)
        }
    }

    @androidx.compose.runtime.Composable
    private fun ImportResult(state: ImportUi) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Import EQ preset", style = MaterialTheme.typography.titleLarge)
            when (state) {
                ImportUi.Working -> CircularProgressIndicator()
                is ImportUi.Confirm -> {
                    Text(
                        "“${state.presetName}” (${state.bandCount} bands) is a valid EQ preset. Importing adds it " +
                            "to your presets and replaces the current working EQ.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (state.clampedValues > 0) {
                        Text(
                            "${state.clampedValues} out-of-range values will be clamped.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { finish() }) { Text("Cancel") }
                        TextButton(onClick = { confirm(state) }) { Text("Import") }
                    }
                }
                is ImportUi.Done -> {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (state.imported) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                    if (state.imported) {
                        Text(
                            "It is now the working EQ and is listed under Settings › EQ presets.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        if (state.imported) {
                            TextButton(onClick = {
                                startActivity(
                                    Intent(this@InterchangeImportActivity, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                                )
                                finish()
                            }) { Text("Open TrackForge") }
                        }
                        TextButton(onClick = { finish() }) { Text("Done") }
                    }
                }
            }
        }
    }
}
