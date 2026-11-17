package dev.trackforge.player.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.trackforge.player.core.settings.ExperimentalFlags

/**
 * §19.15 Experimental flags screen (BN-266): one switch per [ExperimentalFlags.KNOWN] flag, read
 * from and written to `advanced.experimental`. Empty at launch, so it shows an empty state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExperimentalFlagsScreen(raw: String, onChange: (String) -> Unit, onBack: () -> Unit) {
    val enabled = ExperimentalFlags.enabled(raw)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Experimental flags") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (ExperimentalFlags.KNOWN.isEmpty()) {
                Text(
                    "This build has no experimental flags.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
            ExperimentalFlags.KNOWN.forEach { flag ->
                val on = flag.id in enabled
                ListItem(
                    headlineContent = { Text(flag.title) },
                    supportingContent = { Text(flag.summary) },
                    trailingContent = {
                        Switch(
                            checked = on,
                            onCheckedChange = { checked ->
                                onChange(ExperimentalFlags.encode(if (checked) enabled + flag.id else enabled - flag.id))
                            },
                        )
                    },
                )
            }
        }
    }
}
