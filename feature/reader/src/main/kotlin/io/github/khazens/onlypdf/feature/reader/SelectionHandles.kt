package io.github.khazens.onlypdf.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.TextSelection
import io.github.khazens.onlypdf.feature.reader.text.SelectionHandle
import io.github.khazens.onlypdf.feature.reader.viewer.Viewport
import kotlin.math.roundToInt

private val HANDLE_SIZE = 22.dp

/**
 * The two drag handles of a text selection: one below the start of the first
 * line, one below the end of the last line.
 */
@Composable
internal fun SelectionHandles(
    selection: TextSelection,
    viewport: Viewport,
    onMove: (SelectionHandle, PdfPoint) -> Unit,
) {
    val first = viewport.pageToScreen(selection.pageIndex, selection.rects.first())
    val last = viewport.pageToScreen(selection.pageIndex, selection.rects.last())
    Handle(SelectionHandle.START, Offset(first.left, first.bottom), first.height, selection.pageIndex, viewport, onMove)
    Handle(SelectionHandle.END, Offset(last.right, last.bottom), last.height, selection.pageIndex, viewport, onMove)
}

@Composable
private fun Handle(
    handle: SelectionHandle,
    anchor: Offset,
    lineHeight: Float,
    page: Int,
    viewport: Viewport,
    onMove: (SelectionHandle, PdfPoint) -> Unit,
) {
    val sizePx = with(LocalDensity.current) { HANDLE_SIZE.toPx() }
    val currentViewport by rememberUpdatedState(viewport)
    val currentAnchor by rememberUpdatedState(anchor)
    val currentLineHeight by rememberUpdatedState(lineHeight)
    // A teardrop-like square with one sharp corner pointing at the text.
    val shape = if (handle == SelectionHandle.START) {
        RoundedCornerShape(topStartPercent = 0, topEndPercent = 50, bottomEndPercent = 50, bottomStartPercent = 50)
    } else {
        RoundedCornerShape(topStartPercent = 50, topEndPercent = 0, bottomEndPercent = 50, bottomStartPercent = 50)
    }
    val x = if (handle == SelectionHandle.START) anchor.x - sizePx else anchor.x

    Box(
        Modifier
            .offset { IntOffset(x.roundToInt(), anchor.y.roundToInt()) }
            .size(HANDLE_SIZE)
            .background(MaterialTheme.colorScheme.primary, shape)
            .testTag("selection_handle_${handle.name.lowercase()}")
            .pointerInput(handle) {
                var finger = Offset.Zero
                detectDragGestures(
                    onDragStart = { finger = currentAnchor },
                    onDrag = { change, drag ->
                        change.consume()
                        finger += drag
                        // Aim at the middle of the text line above the handle, not under the finger.
                        val target = currentViewport.screenToPage(finger.x, finger.y - currentLineHeight / 2)
                        if (target != null && target.first == page) onMove(handle, target.second)
                    },
                )
            },
    )
}
