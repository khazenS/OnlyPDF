package io.github.khazens.onlypdf.feature.reader.viewer

import android.graphics.Bitmap
import io.github.khazens.onlypdf.core.pdf.PageSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageRendererCacheTest {

    private data class Call(val page: Int, val scale: Float, val width: Int, val left: Int, val top: Int)

    private val calls = mutableListOf<Call>()
    private var gate: CompletableDeferred<Unit>? = null
    private var failing = false

    private suspend fun fakeRender(page: Int, bitmap: Bitmap, scale: Float, left: Int, top: Int): Boolean {
        gate?.await()
        if (failing) error("damaged page")
        calls += Call(page, scale, bitmap.width, left, top)
        return true
    }

    private fun renderer(scope: CoroutineScope) = PageRenderer(scope, 200 * 1024 * 1024, ::fakeRender)

    private val sizes = List(4) { PageSize(100f, 200f) }

    // One column: 1000 px wide pages. Two columns: two 500 px wide pages per row.
    private val single = DocumentLayout(sizes, 1000f, pageGap = 0f)
    private val twoPage = DocumentLayout(sizes, 1000f, pageGap = 0f, columns = 2)

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(5_000) {
        while (!condition()) delay(5)
    }

    @Test
    fun changingTheLayoutScaleRendersTheBaseAgain() = runBlocking {
        val renderer = renderer(this)
        renderer.update(Viewport(single, 1000f), zooming = false)
        waitFor { renderer.base(0) != null }
        val singleBase = renderer.base(0)!!
        assertEquals(1000, singleBase.width)

        // Toggling two-page view in landscape halves the scale with the same renderer.
        renderer.update(Viewport(twoPage, 1000f), zooming = false)
        // The old base stays visible until the new one is ready.
        assertSame(singleBase, renderer.base(0))
        waitFor { renderer.base(0) !== singleBase }

        assertEquals(500, renderer.base(0)!!.width)
        assertTrue(calls.any { it.page == 0 && it.scale == twoPage.baseScale })
        renderer.clear()
    }

    @Test
    fun tilesOfTheOldLayoutAreNotUsed() = runBlocking {
        val renderer = renderer(this)
        val zoomed = Viewport(single, 1000f).zoomTo(2f, 0f, 0f)
        renderer.update(zoomed, zooming = false)
        val tile = PageRenderer.visibleTiles(zoomed, 0).first()
        waitFor { renderer.tile(tile, single) != null }

        renderer.update(Viewport(twoPage, 1000f).zoomTo(2f, 0f, 0f), zooming = false)
        assertNull(renderer.tile(tile, twoPage))
        assertNull(renderer.fallbackZoomKey(250))
        renderer.clear()
    }

    @Test
    fun renderStartedForTheOldLayoutIsNotKept() = runBlocking {
        gate = CompletableDeferred()
        val renderer = renderer(this)
        renderer.update(Viewport(single, 1000f), zooming = false)
        renderer.update(Viewport(twoPage, 1000f), zooming = false)
        gate!!.complete(Unit)
        waitFor { renderer.base(0) != null }

        assertEquals(500, renderer.base(0)!!.width)
        assertTrue(calls.none { it.scale == single.baseScale })
        renderer.clear()
    }

    @Test
    fun nearestCachedZoomIsTheFallbackWhileNewTilesRender() = runBlocking {
        val renderer = renderer(this)
        val atTwo = Viewport(single, 1000f).zoomTo(2f, 0f, 0f)
        renderer.update(atTwo, zooming = false)
        waitFor { PageRenderer.visibleTiles(atTwo, 0).all { renderer.tile(it, single) != null } }
        val atFour = atTwo.zoomTo(4f, 0f, 0f)
        renderer.update(atFour, zooming = false)
        waitFor { PageRenderer.visibleTiles(atFour, 0).all { renderer.tile(it, single) != null } }

        // Pinching to 2.6: zoom 2 is closer (by ratio) than zoom 4.
        assertEquals(200, renderer.fallbackZoomKey(260))
        assertEquals(400, renderer.fallbackZoomKey(350))
        // Zoomed far out: zoom 4 tiles would be tiny and many, so zoom 2 is used.
        assertEquals(200, renderer.fallbackZoomKey(150))
        // The fallback tiles map onto the same screen area as the visible ones.
        val pinched = atTwo.zoomTo(2.6f, 0f, 0f)
        val fallbackTiles = PageRenderer.visibleTiles(pinched, 0, zoomKey = 200)
        assertTrue(fallbackTiles.isNotEmpty())
        assertTrue(fallbackTiles.all { renderer.tile(it, single) != null })
        renderer.clear()
    }

    @Test
    fun noFallbackWithoutOtherTiles() = runBlocking {
        val renderer = renderer(this)
        assertNull(renderer.fallbackZoomKey(200))
    }

    @Test
    fun failingRenderIsSkippedInsteadOfCrashing() = runBlocking {
        failing = true
        val renderer = renderer(this)
        renderer.update(Viewport(single, 1000f), zooming = false)
        delay(200)
        assertNull(renderer.base(0))

        // Rendering works again once the page can be drawn.
        failing = false
        renderer.update(Viewport(single, 1000f).scrollBy(0f, 1f), zooming = false)
        waitFor { renderer.base(0) != null }
        assertNotNull(renderer.base(0))
        renderer.clear()
    }

    @Test
    fun tilesAreRenderedAtTheirZoomAndPosition() = runBlocking {
        val renderer = renderer(this)
        val zoomed = Viewport(single, 1000f).zoomTo(2f, 0f, 0f).scrollBy(600f, 0f)
        renderer.update(zoomed, zooming = false)
        waitFor { PageRenderer.visibleTiles(zoomed, 0).all { renderer.tile(it, single) != null } }

        val tileCall = calls.first { it.left == 512 && it.top == 0 }
        assertEquals(single.baseScale * 2f, tileCall.scale)
        assertEquals(PageRenderer.TILE_SIZE, tileCall.width)
        renderer.clear()
    }
}
