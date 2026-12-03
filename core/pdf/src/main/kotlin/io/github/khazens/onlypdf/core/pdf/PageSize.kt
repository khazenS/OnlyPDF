package io.github.khazens.onlypdf.core.pdf

/** Size of a page in PDF points (1/72 inch). */
data class PageSize(val width: Float, val height: Float) {
    val aspectRatio: Float get() = if (height > 0f) width / height else 1f
}
