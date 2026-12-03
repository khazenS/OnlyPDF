package io.github.khazens.onlypdf.feature.reader.viewer

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import io.github.khazens.onlypdf.core.data.PageColorMode

/** Colors used to draw pages in each [PageColorMode]. */
internal data class PageColors(val background: Color, val filter: ColorFilter?) {
    companion object {
        private val sepiaPaper = Color(0xFFF4ECD8)

        fun of(mode: PageColorMode): PageColors = when (mode) {
            PageColorMode.NORMAL -> PageColors(Color.White, null)
            // Inverts colors: white paper becomes black, black text becomes white.
            PageColorMode.NIGHT -> PageColors(
                Color.Black,
                ColorFilter.colorMatrix(
                    ColorMatrix(
                        floatArrayOf(
                            -1f, 0f, 0f, 0f, 255f,
                            0f, -1f, 0f, 0f, 255f,
                            0f, 0f, -1f, 0f, 255f,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    ),
                ),
            )
            // Tints white paper to a warm sepia; dark text stays dark.
            PageColorMode.SEPIA -> PageColors(
                sepiaPaper,
                ColorFilter.colorMatrix(
                    ColorMatrix().apply { setToScale(sepiaPaper.red, sepiaPaper.green, sepiaPaper.blue, 1f) },
                ),
            )
        }
    }
}
