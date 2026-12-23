package dev.trackforge.player.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * List-detail for Library views, Folders and Playlists (§18.0a [R18.0a-02]).
 *
 * The caller's state is the single source of truth: [selection] non-null means the detail is the
 * current destination. Callers keep it in a ViewModel's SavedStateHandle or in rememberSaveable
 * (§18.0a [R18.0a-04]), so recreation, fold/unfold and resize keep the selected detail, and Back
 * clears it (detail pane → list, §18.0b [R18.0b-04]); this composable only lays it out.
 *
 * Two panes show when the container is at least [TWO_PANE_MIN_WIDTH] wide: a medium window
 * (600 dp) minus the navigation rail (80 dp). Below that one pane shows, the detail when there is
 * a selection. The width is the container's, not the window's: on expanded widths the persistent
 * Now Playing pane takes its share first (BN-419).
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun <T : Any> AdaptiveListDetail(
    selection: T?,
    list: @Composable () -> Unit,
    detail: @Composable (T) -> Unit,
    modifier: Modifier = Modifier,
    emptyDetail: @Composable () -> Unit = { EmptyDetailHint("Select an item to see it here") },
) {
    // One pane shows at a time on compact, so the list leaves the composition while a detail is
    // open; the holder keeps its saved state (scroll position, §18.0a [R18.0a-04]) until Back.
    val listState = rememberSaveableStateHolder()
    // The detail that is animating out on compact after Back, so the empty hint never flashes.
    val lastSelection = remember { mutableStateOf(selection) }
    if (selection != null) SideEffect { lastSelection.value = selection }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val partitions = ListDetailLayout.partitionsFor(maxWidth)
        val directive = PaneScaffoldDirective(
            maxHorizontalPartitions = partitions,
            horizontalPartitionSpacerSize = if (partitions > 1) 16.dp else 0.dp,
            maxVerticalPartitions = 1,
            verticalPartitionSpacerSize = 0.dp,
            defaultPanePreferredWidth = ListDetailLayout.listPaneWidth(maxWidth),
            excludedBounds = emptyList(),
        )
        val destination = ThreePaneScaffoldDestinationItem<Nothing>(
            if (selection != null) ListDetailPaneScaffoldRole.Detail else ListDetailPaneScaffoldRole.List,
        )
        val value = calculateThreePaneScaffoldValue(
            maxHorizontalPartitions = directive.maxHorizontalPartitions,
            adaptStrategies = ListDetailPaneScaffoldDefaults.adaptStrategies(),
            currentDestination = destination,
        )
        ListDetailPaneScaffold(
            directive = directive,
            value = value,
            listPane = { AnimatedPane { listState.SaveableStateProvider(LIST_STATE_KEY) { list() } } },
            detailPane = {
                AnimatedPane {
                    val shown = selection ?: lastSelection.value.takeIf { partitions == 1 }
                    if (shown != null) detail(shown) else emptyDetail()
                }
            },
        )
    }
}

private const val LIST_STATE_KEY = "list"

/** Pure sizing rules of [AdaptiveListDetail], unit-tested in `ListDetailLayoutTest`. */
object ListDetailLayout {
    /** A medium window (600 dp) minus the navigation rail (80 dp). */
    val TWO_PANE_MIN_WIDTH: Dp = 520.dp

    fun partitionsFor(containerWidth: Dp): Int = if (containerWidth >= TWO_PANE_MIN_WIDTH) 2 else 1

    /** The list pane takes 40 % of the container, between 240 and 360 dp. */
    fun listPaneWidth(containerWidth: Dp): Dp = (containerWidth * 0.4f).coerceIn(240.dp, 360.dp)
}

/** Placeholder for the detail pane when nothing is selected. */
@Composable
fun EmptyDetailHint(text: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(24.dp))
    }
}
