package io.github.khazens.onlypdf.feature.reader

/**
 * Parses a page number typed by the user (1-based) into a zero-based index.
 * Returns null when the text is not a page of the document.
 */
fun parsePageNumber(text: String, pageCount: Int): Int? {
    val number = text.trim().toIntOrNull() ?: return null
    return if (number in 1..pageCount) number - 1 else null
}
