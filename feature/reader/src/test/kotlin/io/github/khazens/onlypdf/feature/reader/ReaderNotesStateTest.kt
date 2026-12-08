package io.github.khazens.onlypdf.feature.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import io.github.khazens.onlypdf.core.pdf.AnnotationInfo
import io.github.khazens.onlypdf.core.pdf.AnnotationKind
import io.github.khazens.onlypdf.core.pdf.PdfPoint
import io.github.khazens.onlypdf.core.pdf.PdfRect
import io.github.khazens.onlypdf.feature.reader.annotate.AnnotationController
import io.github.khazens.onlypdf.feature.reader.annotate.AnnotationTool
import io.github.khazens.onlypdf.feature.reader.annotate.FakeEditor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReaderNotesStateTest {

    @get:Rule
    val compose = createComposeRule()

    private val existing = AnnotationInfo(1, 3, AnnotationKind.NOTE, PdfRect(10f, 20f, 30f, 40f), "Sınav")

    @Test
    fun newNoteBeingWrittenSurvivesRotation() = assertSurvivesRotation(NoteEdit(2, PdfPoint(5f, 6f), existing = null))

    @Test
    fun existingNoteBeingEditedSurvivesRotation() = assertSurvivesRotation(NoteEdit(1, PdfPoint(15f, 25f), existing))

    private fun assertSurvivesRotation(edit: NoteEdit) {
        val restorer = StateRestorationTester(compose)
        var created = 0
        var restored: NoteEdit? = null
        restorer.setContent {
            // Only the first composition opens the dialog; after rotation it must come back by itself.
            val noteEdit by rememberSaveable(stateSaver = NoteEdit.Saver) {
                mutableStateOf(
                    if (created++ ==
                        0
                    ) {
                        edit
                    } else {
                        null
                    },
                )
            }
            restored = noteEdit
            Text(noteEdit.toString())
        }
        compose.waitForIdle()
        restored = null
        restorer.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(edit, restored)
    }

    @Test
    fun noDialogStaysClosedAfterRotation() {
        val restorer = StateRestorationTester(compose)
        var restored: NoteEdit? = NoteEdit(0, PdfPoint(0f, 0f), null)
        restorer.setContent {
            val noteEdit by rememberSaveable(stateSaver = NoteEdit.Saver) { mutableStateOf<NoteEdit?>(null) }
            restored = noteEdit
        }
        restorer.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertNull(restored)
    }

    @Test
    fun passwordIsNotKeptInSavedState() {
        val restorer = StateRestorationTester(compose)
        restorer.setContent { MaterialTheme { PasswordDialog(wrongPassword = false, onSubmit = {}, onCancel = {}) } }
        compose.onNodeWithTag("password_field").performTextInput("secret")
        restorer.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Open").assertIsNotEnabled()
    }

    @Test
    fun noteToolTapOnAnExistingNoteOpensIt() = runTest {
        val editor = FakeEditor()
        val notes = AnnotationController(editor, backgroundScope)
        editor.addNote(0, PdfPoint(100f, 100f), "Eski", AnnotationController.NOTE_COLOR)
        notes.setTool(AnnotationTool.NOTE)

        val open = noteEditForTap(notes, 0, PdfPoint(105f, 105f), tolerance = 2f)!!
        assertEquals("Eski", open.existing?.text)

        val new = noteEditForTap(notes, 0, PdfPoint(300f, 300f), tolerance = 2f)!!
        assertNull(new.existing)
        assertEquals(PdfPoint(300f, 300f), new.point)
    }

    @Test
    fun tapWithoutTheNoteToolOnlyOpensNotes() = runTest {
        val editor = FakeEditor()
        val notes = AnnotationController(editor, backgroundScope)
        editor.addNote(0, PdfPoint(100f, 100f), "Eski", AnnotationController.NOTE_COLOR)

        assertEquals("Eski", noteEditForTap(notes, 0, PdfPoint(105f, 105f), 2f)?.existing?.text)
        assertNull(noteEditForTap(notes, 0, PdfPoint(300f, 300f), 2f)) // links and bars handle it
    }
}
