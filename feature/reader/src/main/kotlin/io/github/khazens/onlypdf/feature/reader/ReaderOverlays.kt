package io.github.khazens.onlypdf.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun PageIndicator(page: Int, pageCount: Int, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.reader_page_indicator, page + 1, pageCount),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.inverseOnSurface,
        modifier = modifier
            .testTag("page_indicator")
            .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

/**
 * A thumb on the right edge that can be dragged to jump through long documents.
 * [fraction] gives the scroll position from 0 to 1. It is a function so that it
 * is only read when placing the thumb, which keeps scrolling from recomposing.
 */
@Composable
fun FastScrollHandle(
    fraction: () -> Float,
    onScrollTo: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragStateChanged: (Boolean) -> Unit = {},
) {
    val thumbHeight = 56.dp
    val currentFraction by rememberUpdatedState(fraction)
    val description = stringResource(R.string.reader_scroll_handle)

    BoxWithConstraints(modifier.fillMaxHeight().width(32.dp)) {
        val trackPx = with(LocalDensity.current) { (maxHeight - thumbHeight).toPx() }.coerceAtLeast(1f)
        var dragY by remember { mutableFloatStateOf(0f) }

        // The touch area is the full width; only a thin bar is drawn.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, (currentFraction().coerceIn(0f, 1f) * trackPx).roundToInt()) }
                .size(width = 32.dp, height = thumbHeight)
                .semantics { contentDescription = description }
                .testTag("fast_scroll_handle")
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        dragY = (dragY + delta).coerceIn(0f, trackPx)
                        onScrollTo(dragY / trackPx)
                    },
                    onDragStarted = {
                        dragY = currentFraction() * trackPx
                        onDragStateChanged(true)
                    },
                    onDragStopped = { onDragStateChanged(false) },
                ),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 4.dp)
                    .size(width = 6.dp, height = thumbHeight)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)),
            )
        }
    }
}
