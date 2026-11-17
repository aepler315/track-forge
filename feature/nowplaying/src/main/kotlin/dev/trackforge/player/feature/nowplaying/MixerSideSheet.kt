package dev.trackforge.player.feature.nowplaying

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * How the §10 stem mixer opens outside Practice (§18.0a [R18.0a-03]): a side sheet on medium and
 * expanded widths, the bottom sheet on compact.
 */
enum class MixerPresentation {
    BOTTOM_SHEET,
    SIDE_SHEET,
    ;

    companion object {
        /** Medium starts at 600 dp (§18.0a [R18.0a-02]). */
        fun forWidthDp(widthDp: Float): MixerPresentation = if (widthDp >= 600f) SIDE_SHEET else BOTTOM_SHEET
    }
}

/**
 * A modal side sheet at the end edge: a scrim that dismisses on tap, Back dismisses it (the
 * dialog's own back callback, the "mixer/side sheet" row of §18.0b [R18.0b-04]), and the sheet is
 * 360 dp wide. Material 3 for Compose has no side-sheet component yet.
 */
@Composable
internal fun MixerSideSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = "Close mixer",
                    onClick = onDismiss,
                ),
        ) {
            Surface(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(SIDE_SHEET_WIDTH)
                    .testTag(MIXER_SIDE_SHEET_TAG)
                    .semantics { paneTitle = "Stem mixer" }
                    // Swallow taps on the sheet so they do not reach the scrim.
                    .pointerInput(Unit) { detectTapGestures { } },
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
                shape = MaterialTheme.shapes.large,
            ) {
                Box(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(top = 16.dp),
                ) {
                    content()
                }
            }
        }
    }
}

private val SIDE_SHEET_WIDTH = 360.dp
const val MIXER_SIDE_SHEET_TAG = "mixer-side-sheet"
