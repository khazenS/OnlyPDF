package io.github.khazens.onlypdf.feature.reader.viewer

import android.graphics.Bitmap
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.khazens.onlypdf.core.data.PageColorMode
import io.github.khazens.onlypdf.core.pdf.PdfDocument
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

const val PDF_VIEWER_TAG = "pdf_viewer"

/**
 * Shows all pages of [document] in a vertical strip with pinch zoom,
 * fling scrolling and double tap zoom.
 */
@Composable
fun PdfViewer(
    document: PdfDocument,
    state: PdfViewerState,
    colorMode: PageColorMode,
    modifier: Modifier = Modifier,
    backgroundColor: Color = Color(0xFF3A3A3A),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onTap: () -> Unit = {},
    onScrollStarted: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val renderer = remember(document) { PageRenderer(document, scope) }
    DisposableEffect(renderer) { onDispose { renderer.clear() } }

    val density = LocalDensity.current
    val pageGap = with(density) { 8.dp.toPx() }
    val topPadding = with(density) { contentPadding.calculateTopPadding().toPx() }
    val bottomPadding = with(density) { contentPadding.calculateBottomPadding().toPx() }
    val decay = remember(density) { splineBasedDecay<Float>(density) }
    val colors = remember(colorMode) { PageColors.of(colorMode) }

    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(size, pageGap, topPadding, bottomPadding) {
        state.onSizeChanged(size.width.toFloat(), size.height.toFloat(), pageGap, topPadding, bottomPadding)
    }

    // Start and cancel renders as the visible area changes.
    LaunchedEffect(renderer, state) {
        snapshotFlow { state.viewport to state.isZooming }
            .collect { (viewport, zooming) -> if (viewport != null) renderer.update(viewport, zooming) }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .testTag(PDF_VIEWER_TAG)
            .onSizeChanged { size = it }
            // Taps are detected first so that drags (consumed below) cancel them.
            .pointerInput(state) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { position -> scope.launch { state.toggleZoom(position) } },
                )
            }
            .pointerInput(state) {
                detectViewerGestures(
                    onGestureStart = {
                        state.stopFling()
                        state.isScrolling = true
                    },
                    onPan = { pan ->
                        onScrollStarted()
                        state.scrollBy(-pan.x, -pan.y)
                    },
                    onZoom = { factor, centroid ->
                        state.isZooming = true
                        state.zoomBy(factor, centroid)
                    },
                    onGestureEnd = { velocity, wasPinch ->
                        state.isZooming = false
                        state.isScrolling = false
                        if (!wasPinch) state.startFling(scope, velocity, decay)
                    },
                )
            },
    ) {
        drawRect(backgroundColor)
        // Reading version makes the canvas redraw when new bitmaps arrive.
        renderer.version
        val viewport = state.viewport ?: return@Canvas
        drawPages(viewport, renderer, colors)
    }
}

private fun DrawScope.drawPages(viewport: Viewport, renderer: PageRenderer, colors: PageColors) {
    val layout = viewport.layout
    val zoom = viewport.zoom
    val tileZoom = PageRenderer.zoomKey(zoom) / 100f
    val tileScale = zoom / tileZoom

    for (page in viewport.visiblePages) {
        val left = layout.pageLeft(page) * zoom - viewport.offsetX
        val top = layout.pageTop(page) * zoom - viewport.offsetY
        val width = layout.pageWidth(page) * zoom
        val height = layout.pageHeight(page) * zoom

        drawRect(colors.background, Offset(left, top), Size(width, height))
        renderer.base(page)?.let { drawBitmap(it, left, top, width, height, colors) }

        if (PageRenderer.needsTiles(viewport, page)) {
            for (key in PageRenderer.visibleTiles(viewport, page)) {
                val tile = renderer.tile(key) ?: continue
                drawBitmap(
                    tile,
                    left + key.tileX * PageRenderer.TILE_SIZE * tileScale,
                    top + key.tileY * PageRenderer.TILE_SIZE * tileScale,
                    tile.width * tileScale,
                    tile.height * tileScale,
                    colors,
                )
            }
        }
    }
}

private fun DrawScope.drawBitmap(
    bitmap: Bitmap,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    colors: PageColors,
) {
    // Round edges outwards so neighbouring tiles never leave a hairline gap.
    val x = left.roundToInt()
    val y = top.roundToInt()
    drawImage(
        image = bitmap.asImageBitmap(),
        dstOffset = IntOffset(x, y),
        dstSize = IntSize((left + width).roundToInt() - x, (top + height).roundToInt() - y),
        colorFilter = colors.filter,
        filterQuality = FilterQuality.Low,
    )
}
