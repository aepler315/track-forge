package dev.trackforge.player.app.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.trackforge.player.feature.nowplaying.NowPlayingScreen
import dev.trackforge.player.feature.queue.QueueScreen

/**
 * The expanded layout's persistent Now Playing/queue pane (§18.0a [R18.0a-02]). A two-way switch
 * shows Now Playing (the pane variant: no minimize chevron, since there is nothing to minimize to)
 * or the Queue; the choice is saved across configuration changes (§18.0a [R18.0a-04]).
 */
@Composable
fun NowPlayingQueuePane(
    onOpenContext: (String) -> Unit,
    onOpenEq: () -> Unit,
    onManageFolders: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // The status-bar padding here also consumes it for the screens below, so their own top bars
    // do not pad for it again.
    Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
        PaneSwitch(selected = tab, onSelect = { tab = it })
        Box(modifier = Modifier.weight(1f)) {
            if (tab == 0) {
                NowPlayingScreen(
                    onOpenContext = onOpenContext,
                    showMinimize = false,
                    onOpenQueue = { tab = 1 },
                    onOpenEq = onOpenEq,
                    onManageFolders = onManageFolders,
                )
            } else {
                QueueScreen(onBack = { tab = 0 })
            }
        }
    }
}

@Composable
internal fun PaneSwitch(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val labels = listOf("Now Playing", "Queue")
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        labels.forEachIndexed { index, label ->
            SegmentedButton(
                selected = selected == index,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = labels.size),
            ) { Text(label) }
        }
    }
}
