package io.github.khazens.onlypdf.feature.reader.text

import io.github.khazens.onlypdf.core.pdf.PdfLink
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import io.github.khazens.onlypdf.core.pdf.PdfTextSource
import io.github.khazens.onlypdf.core.pdf.SearchHit
import io.github.khazens.onlypdf.core.pdf.TextSelection

/** A document whose pages contain the given words, one word per 10 pt row. */
class FakeTextSource(private val pages: List<List<String>>) : PdfTextSource {
    val searchedPages = mutableListOf<Int>()
    var linkRequests = 0
    var links: Map<Int, List<PdfLink>> = emptyMap()

    override val pageCount: Int get() = pages.size

    override suspend fun search(pageIndex: Int, query: String): List<SearchHit> {
        searchedPages += pageIndex
        return pages[pageIndex].withIndex()
            .filter { it.value.contains(query, ignoreCase = true) }
            .map { SearchHit(pageIndex, listOf(rowRect(it.index))) }
    }

    override suspend fun links(pageIndex: Int): List<PdfLink> {
        linkRequests++
        return links[pageIndex].orEmpty()
    }

    override suspend fun selectText(pageIndex: Int, from: PdfPoint, to: PdfPoint, words: Boolean): TextSelection? {
        val rows = pages[pageIndex].indices.filter { row ->
            val y = row * 10f + 5f
            y in minOf(from.y, to.y) - 5f..maxOf(from.y, to.y) + 5f
        }
        if (rows.isEmpty()) return null
        return TextSelection(pageIndex, rows.joinToString(" ") { pages[pageIndex][it] }, rows.map(::rowRect))
    }

    private fun rowRect(row: Int) = PdfRect(0f, row * 10f, 100f, row * 10f + 10f)
}
