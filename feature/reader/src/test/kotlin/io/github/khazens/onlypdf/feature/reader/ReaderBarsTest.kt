package io.github.khazens.onlypdf.feature.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.khazens.onlypdf.core.pdf.OutlineItem
import io.github.khazens.onlypdf.core.pdf.PdfRect
import io.github.khazens.onlypdf.core.pdf.SearchHit
import io.github.khazens.onlypdf.feature.reader.text.SearchState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h200dp-xxhdpi")
class ReaderBarsTest {

    @get:Rule
    val compose = createComposeRule()

    private val hit = SearchHit(0, listOf(PdfRect(0f, 0f, 1f, 1f)))

    @Test
    fun searchBarShowsCounterAndSendsQueries() {
        val queries = mutableListOf<String>()
        var next = 0
        compose.setContent {
            MaterialTheme {
                SearchTopBar(
                    state = SearchState("fox", hits = List(12) { hit }, current = 2),
                    onQueryChange = { queries += it },
                    onPrevious = {},
                    onNext = { next++ },
                    onClose = {},
                )
            }
        }
        compose.onNodeWithText("3 / 12").assertExists()
        // Typing continues the restored query instead of inserting before it.
        compose.onNodeWithTag("search_field").performTextInput("x")
        compose.onNodeWithContentDescription("Next match").performClick()
        assertEquals(listOf("foxx"), queries)
        assertEquals(1, next)
    }

    @Test
    fun searchBarWithoutMatchesDisablesArrows() {
        compose.setContent {
            MaterialTheme { SearchTopBar(SearchState("zebra"), {}, {}, {}, {}) }
        }
        compose.onNodeWithText("No matches").assertExists()
        compose.onNodeWithContentDescription("Next match").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Previous match").assertIsNotEnabled()
    }

    @Test
    fun selectionBarActions() {
        val clicked = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                SelectionTopBar(
                    onCopy = { clicked += "copy" },
                    onShare = { clicked += "share" },
                    onSelectAll = { clicked += "all" },
                    onClose = { clicked += "close" },
                )
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/selection_bar.png")
        compose.onNodeWithContentDescription("Copy").performClick()
        compose.onNodeWithContentDescription("Select all").performClick()
        compose.onNodeWithContentDescription("Share").performClick()
        compose.onNodeWithContentDescription("Clear selection").performClick()
        assertEquals(listOf("copy", "all", "share", "close"), clicked)
    }
}

class OutlineFlattenTest {
    @Test
    fun nestedItemsGetDepth() {
        val outline = listOf(
            OutlineItem("A", 0),
            OutlineItem("B", 2, listOf(OutlineItem("B.1", 3, listOf(OutlineItem("B.1.a", null))))),
            OutlineItem("C", 4),
        )
        assertEquals(
            listOf("A" to 0, "B" to 0, "B.1" to 1, "B.1.a" to 2, "C" to 0),
            flatten(outline).map { (item, depth) -> item.title to depth },
        )
    }
}
