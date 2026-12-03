package io.github.khazens.onlypdf.core.pdf

/** The text features of a document. [PdfDocument] implements it; tests can fake it. */
interface PdfTextSource {
    val pageCount: Int

    suspend fun search(pageIndex: Int, query: String): List<SearchHit>

    suspend fun links(pageIndex: Int): List<PdfLink>

    suspend fun selectText(pageIndex: Int, from: PdfPoint, to: PdfPoint, words: Boolean = false): TextSelection?
}
