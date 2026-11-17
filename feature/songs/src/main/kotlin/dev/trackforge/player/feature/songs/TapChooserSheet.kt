package dev.trackforge.player.feature.songs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * §19.3 Tap action = Ask: Play in context · Play only · Play next · Add to queue (R9-05).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TapChooserSheet(
    title: String,
    onPlayInContext: () -> Unit,
    onPlayOnly: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(text = title, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            ChooserRow("Play in context") { onPlayInContext(); onDismiss() }
            ChooserRow("Play only") { onPlayOnly(); onDismiss() }
            ChooserRow("Play next") { onPlayNext(); onDismiss() }
            ChooserRow("Add to queue") { onAddToQueue(); onDismiss() }
        }
    }
}

@Composable
private fun ChooserRow(label: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}
