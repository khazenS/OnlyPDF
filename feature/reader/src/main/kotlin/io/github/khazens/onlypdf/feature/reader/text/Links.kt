package io.github.khazens.onlypdf.feature.reader.text

import io.github.khazens.onlypdf.core.pdf.PdfLink
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfTextSource

/** Finds the link under a tap. Links are read once per page and cached. */
class LinkFinder(private val source: PdfTextSource) {

    private val cache = HashMap<Int, List<PdfLink>>()

    suspend fun linkAt(page: Int, point: PdfPoint): PdfLink? {
        val links = cache.getOrPut(page) { source.links(page) }
        // A small margin makes thin links easier to hit with a finger.
        return links.firstOrNull { link ->
            val b = link.bounds
            point.x in b.left - TOUCH_MARGIN..b.right + TOUCH_MARGIN &&
                point.y in b.top - TOUCH_MARGIN..b.bottom + TOUCH_MARGIN
        }
    }

    private companion object {
        const val TOUCH_MARGIN = 4f
    }
}

/**
 * Only these link types are opened. Others (javascript:, file:, intent:, ...)
 * could do something the user does not expect, so they are ignored.
 */
fun isSafeExternalLink(uri: String): Boolean {
    val scheme = uri.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme in setOf("http", "https", "mailto", "tel")
}
