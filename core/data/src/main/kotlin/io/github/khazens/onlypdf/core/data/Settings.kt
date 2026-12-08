package io.github.khazens.onlypdf.core.data

enum class AppTheme { SYSTEM, LIGHT, DARK }

/** How page colors are shown while reading. */
enum class PageColorMode { NORMAL, NIGHT, SEPIA }

data class Settings(
    val theme: AppTheme = AppTheme.SYSTEM,
    val pageColorMode: PageColorMode = PageColorMode.NORMAL,
    val keepScreenOn: Boolean = false,
    /** Show two pages side by side when the screen is wider than tall. */
    val twoPageView: Boolean = false,
    /** In pen mode, a finger draws too. Turned off once a stylus is used. */
    val fingerDrawing: Boolean = true,
    /** A stylus has been used once, so finger drawing is not turned off again by itself. */
    val stylusSeen: Boolean = false,
)
