package io.github.khazens.onlypdf.feature.reader.viewer

import android.graphics.Bitmap
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.khazens.onlypdf.core.data.PageColorMode
import io.github.khazens.onlypdf.core.pdf.PdfDocument
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import kotlin.math.roundToInt

const val PDF_VIEWER_TAG = "pdf_viewer"

/** A colored area drawn over a page, e.g. a search hit or selected text. */
data class Highlight(val page: Int, val rect: PdfRect, val color: Color)

/**
 * A pen stroke drawn by the viewer until the page's own rendering shows it.
 * [revision] is the document revision that contains the stroke, or null while
 * it is still being saved into the document. [width] is in PDF points.
 */
data class InkPreview(
    val page: Int,
    val points: List<PdfPoint>,
    val color: Color,
    val width: Float,
    val revision: Int? = null,
)

/**
 * Shows all pages of [document] in a vertical strip (or rows of [columns] pages)
 * with pinch zoom, fling scrolling and double tap zoom. [onTap] and [onLongPress]
 * get the position on screen.
 */
@Composable
fun PdfViewer(
    document: PdfDocument,
    state: PdfViewerState,
    colorMode: PageColorMode,
    modifier: Modifier = Modifier,
    columns: Int = 1,
    highlights: List<Highlight> = emptyList(),
    backgroundColor: Color = Color(0xFF3A3A3A),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onTap: (Offset) -> Unit = {},
    onLongPress: (Offset) -> Unit = {},
    onScrollStarted: () -> Unit = {},
    inkPreviews: List<InkPreview> = emptyList(),
    /**
     * Sees every touch before scrolling and zooming do (initial pass). Touches it
     * consumes, e.g. pen strokes, are ignored by the viewer's own gestures.
     */
    drawingInput: (suspend PointerInputScope.() -> Unit)? = null,
    /** Drawn above the pages, e.g. the live pen stroke layer. */
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    // The gesture handlers below live across recompositions; always call the latest callbacks.
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnScrollStarted by rememberUpdatedState(onScrollStarted)

    val scope = rememberCoroutineScope()
    val renderer = remember(document) {
        PageRenderer(scope) { page, bitmap, scale, left, top -> document.renderInto(page, bitmap, scale, left, top) }
    }
    DisposableEffect(renderer) { onDispose { renderer.clear() } }

    val density = LocalDensity.current
    val pageGap = with(density) { 8.dp.toPx() }
    val topPadding = with(density) { contentPadding.calculateTopPadding().toPx() }
    val bottomPadding = with(density) { contentPadding.calculateBottomPadding().toPx() }
    val decay = remember(density) { splineBasedDecay<Float>(density) }
    val colors = remember(colorMode) { PageColors.of(colorMode) }

    var size by remember { mutableStateOf(IntSize.Zero) }
    // Keyed on state too: a new document can arrive while the viewer keeps its size.
    LaunchedEffect(state, size, pageGap, topPadding, bottomPadding, columns) {
        state.onLayoutChanged(size.width.toFloat(), size.height.toFloat(), pageGap, topPadding, bottomPadding, columns)
    }

    // Redraw pages whose notes changed (new stroke, eraser, undo...).
    LaunchedEffect(renderer, document) {
        document.annotator.changes.collect { change ->
            renderer.invalidate(change.pageIndex, change.revision)
            state.viewport?.let { renderer.update(it, state.isZooming) }
        }
    }

    // Start and cancel renders as the visible area changes.
    LaunchedEffect(renderer, state) {
        snapshotFlow { state.viewport to state.isZooming }
            .collect { (viewport, zooming) -> if (viewport != null) renderer.update(viewport, zooming) }
    }

    // Ink paths are built once per preview in page coordinates, not on every frame.
    val inkPaths = remember(inkPreviews) { inkPreviews.map { it to inkPath(it) } }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .testTag(PDF_VIEWER_TAG)
            .onSizeChanged { size = it }
            .then(if (drawingInput != null) Modifier.pointerInput(drawingInput) { drawingInput() } else Modifier)
            // Taps are detected first so that drags (consumed below) cancel them.
            .pointerInput(state) {
                detectTapGestures(
                    onTap = { currentOnTap(it) },
                    onLongPress = { currentOnLongPress(it) },
                    onDoubleTap = { position -> state.toggleZoom(scope, position) },
                )
            }
            .pointerInput(state) {
                detectViewerGestures(
                    onGestureStart = {
                        state.stopZoomAnimation()
                        // A touch that only stops a fling is no tap.
                        state.stopFling()
                    },
                    onPan = { pan ->
                        state.isTouching = true
                        currentOnScrollStarted()
                        state.scrollBy(-pan.x, -pan.y)
                    },
                    onZoom = { factor, centroid ->
                        state.isTouching = true
                        state.isZooming = true
                        state.zoomBy(factor, centroid)
                    },
                    onGestureEnd = { velocity, wasPinch ->
                        state.isZooming = false
                        state.isTouching = false
                        if (!wasPinch) {
                            state.startFling(scope, velocity, decay, viewConfiguration.maximumFlingVelocity)
                        }
                    },
                )
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(backgroundColor)
            // Reading version makes the canvas redraw when new bitmaps arrive.
            renderer.version
            val viewport = state.viewport ?: return@Canvas
            drawPages(viewport, renderer, colors)
            for (highlight in highlights) {
                if (highlight.page !in viewport.visiblePages) continue
                val rect = viewport.pageToScreen(highlight.page, highlight.rect)
                drawRect(highlight.color, rect.topLeft, rect.size)
            }
            val visiblePages = viewport.visiblePages
            for ((ink, path) in inkPaths) {
                val revision = ink.revision
                if (ink.page !in visiblePages) continue
                if (revision != null && renderer.isShowing(ink.page, revision)) continue
                drawInk(viewport, ink, path)
            }
        }
        overlay()
    }
}

/** The stroke of [ink] in PDF points of its page; null if it has no points. */
private fun inkPath(ink: InkPreview): Path? {
    if (ink.points.isEmpty()) return null
    return Path().apply {
        ink.points.forEachIndexed { i, point -> if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) }
    }
}

private fun DrawScope.drawInk(viewport: Viewport, ink: InkPreview, path: Path?) {
    if (path == null) return
    // Same mapping as Viewport.pageToScreen: page points -> screen pixels.
    val scale = viewport.layout.baseScale * viewport.zoom
    val left = viewport.layout.pageLeft(ink.page) * viewport.zoom - viewport.offsetX
    val top = viewport.layout.pageTop(ink.page) * viewport.zoom - viewport.offsetY
    withTransform({
        translate(left, top)
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        // The width is in PDF points too, so the transform scales it.
        drawPath(path, ink.color, style = Stroke(width = ink.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawPages(viewport: Viewport, renderer: PageRenderer, colors: PageColors) {
    val layout = viewport.layout
    val zoom = viewport.zoom

    for (page in viewport.visiblePages) {
        val left = layout.pageLeft(page) * zoom - viewport.offsetX
        val top = layout.pageTop(page) * zoom - viewport.offsetY
        val width = layout.pageWidth(page) * zoom
        val height = layout.pageHeight(page) * zoom

        drawRect(colors.background, Offset(left, top), Size(width, height))
        renderer.base(page)?.let { drawBitmap(it, left, top, width, height, colors) }

        if (PageRenderer.needsTiles(viewport, page)) {
            val tiles = PageRenderer.visibleTiles(viewport, page)
            // Until all sharp tiles are ready (e.g. right after a pinch), show the
            // tiles of the nearest cached zoom below them instead of a blurry base.
            if (tiles.any { renderer.tile(it, layout) == null }) {
                val fallback = tiles.firstOrNull()?.let { renderer.fallbackZoomKey(it.zoomKey) }
                if (fallback != null) {
                    val fallbackTiles = PageRenderer.visibleTiles(viewport, page, fallback)
                    drawTiles(viewport, renderer, fallbackTiles, left, top, colors)
                }
            }
            drawTiles(viewport, renderer, tiles, left, top, colors)
        }
    }
}

/** Draws the cached ones of [tiles] (all of one zoom key) of a page whose corner is at [left], [top]. */
private fun DrawScope.drawTiles(
    viewport: Viewport,
    renderer: PageRenderer,
    tiles: List<PageRenderer.Key>,
    left: Float,
    top: Float,
    colors: PageColors,
) {
    val first = tiles.firstOrNull() ?: return
    // Tiles are rendered at their rounded zoom; scale them to the current one.
    val tileScale = viewport.zoom / (first.zoomKey / PageRenderer.ZOOM_KEY_SCALE)
    for (key in tiles) {
        val tile = renderer.tile(key, viewport.layout) ?: continue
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
