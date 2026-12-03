package io.github.khazens.onlypdf.feature.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ReaderDialogsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun goToPageAcceptsOnlyPagesOfTheDocument() {
        var target: Int? = null
        compose.setContent { MaterialTheme { GoToPageDialog(pageCount = 20, onGo = { target = it }, onDismiss = {}) } }

        compose.onNodeWithText("Go").assertIsNotEnabled()
        compose.onNodeWithTag("page_field").performTextInput("25")
        compose.onNodeWithText("Enter a number from 1 to 20").assertExists()
        compose.onNodeWithText("Go").assertIsNotEnabled()
        compose.onNodeWithText("Go").performClick()
        assertNull(target)
    }

    @Test
    fun goToPageReturnsZeroBasedIndex() {
        var target: Int? = null
        compose.setContent { MaterialTheme { GoToPageDialog(pageCount = 20, onGo = { target = it }, onDismiss = {}) } }

        compose.onNodeWithTag("page_field").performTextInput("7")
        compose.onNodeWithText("Go").assertIsEnabled().performClick()
        assertEquals(6, target)
    }

    @Test
    fun goToPageIgnoresLettersAndSigns() {
        var target: Int? = null
        compose.setContent { MaterialTheme { GoToPageDialog(pageCount = 20, onGo = { target = it }, onDismiss = {}) } }

        compose.onNodeWithTag("page_field").performTextInput("-1a2")
        compose.onNodeWithText("Go").performClick()
        assertEquals(11, target) // only "12" is kept
    }

    @Test
    fun passwordDialogShowsWrongPasswordAndBlocksEmptySubmit() {
        var submitted: String? = null
        compose.setContent {
            MaterialTheme { PasswordDialog(wrongPassword = true, onSubmit = { submitted = it }, onCancel = {}) }
        }

        compose.onNodeWithText("Wrong password, try again").assertExists()
        compose.onNodeWithText("Open").assertIsNotEnabled()
        compose.onNodeWithTag("password_field").performTextInput("secret")
        compose.onRoot().captureRoboImage("src/test/screenshots/password_dialog.png")
        compose.onNodeWithText("Open").performClick()
        assertEquals("secret", submitted)
    }
}
