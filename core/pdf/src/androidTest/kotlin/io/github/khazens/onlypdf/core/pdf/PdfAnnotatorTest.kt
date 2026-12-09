package io.github.khazens.onlypdf.core.pdf

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfAnnotatorTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val red = Color.RED
    private val line = listOf(listOf(PdfPoint(100f, 400f), PdfPoint(300f, 400f), PdfPoint(300f, 500f)))

    private suspend fun open(name: String, password: String? = null): PdfDocument {
        val target = File(context.cacheDir, "annot-$name")
        InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return (PdfOpener.open(target, password) as OpenResult.Success).document
    }

    private suspend fun reopen(file: File, password: String? = null) =
        (PdfOpener.open(file, password) as OpenResult.Success).document

    @Test
    fun inkIsAddedListedAndHitTested() = runTest {
        open("small.pdf").use { doc ->
            val notes = doc.annotator
            assertTrue(notes.isEditable)
            assertFalse(notes.hasUnsavedChanges)

            assertTrue(notes.addInk(0, line, red, width = 3f))

            val ink = notes.annotations(0).single()
            assertEquals(AnnotationKind.INK, ink.kind)
            assertTrue(notes.hasUnsavedChanges)
            assertEquals(DocumentChange(1, 0), notes.changes.replayCache.last())
            assertEquals(1, notes.revision)
            // On the line: hit. Inside the bounding box but far from the line: no hit.
            assertNotNull(notes.annotationAt(0, PdfPoint(200f, 401f), tolerance = 4f))
            assertNull(notes.annotationAt(0, PdfPoint(150f, 480f), tolerance = 4f))
        }
    }

    @Test
    fun markupFromSearchHitAndNote() = runTest {
        open("small.pdf").use { doc ->
            val rects = doc.search(0, "quick").first().rects
            assertTrue(doc.annotator.addMarkup(0, MarkupStyle.HIGHLIGHT, rects, Color.YELLOW))
            assertTrue(doc.annotator.addMarkup(0, MarkupStyle.UNDERLINE, rects, red))
            assertTrue(doc.annotator.addNote(0, PdfPoint(500f, 50f), "Sınavda çıkar!", red))

            val kinds = doc.annotator.annotations(0).map { it.kind }
            assertEquals(listOf(AnnotationKind.HIGHLIGHT, AnnotationKind.UNDERLINE, AnnotationKind.NOTE), kinds)
            val note = doc.annotator.annotationAt(0, PdfPoint(505f, 55f), 2f)!!
            assertEquals("Sınavda çıkar!", note.text)

            assertTrue(doc.annotator.editNote(note, "Önemli"))
            assertEquals("Önemli", doc.annotator.annotations(0).last().text)
        }
    }

    @Test
    fun emptyInputsAddNothing() = runTest {
        open("small.pdf").use { doc ->
            assertFalse(doc.annotator.addMarkup(0, MarkupStyle.HIGHLIGHT, emptyList(), red))
            assertFalse(doc.annotator.addInk(0, listOf(emptyList()), red, 2f))
            assertFalse(doc.annotator.hasUnsavedChanges)
            assertFalse(doc.annotator.undoState.value.canUndo)
        }
    }

    @Test
    fun eraserDeletesTopmostAnnotation() = runTest {
        open("small.pdf").use { doc ->
            doc.annotator.addInk(0, line, red, 3f)
            doc.annotator.addInk(0, line, Color.BLUE, 3f)
            val top = doc.annotator.annotationAt(0, PdfPoint(200f, 400f), 4f)!!
            assertEquals(1, top.index)

            assertTrue(doc.annotator.delete(top))
            assertEquals(1, doc.annotator.annotations(0).size)
        }
    }

    @Test
    fun undoAndRedo() = runTest {
        open("small.pdf").use { doc ->
            val notes = doc.annotator
            notes.addInk(0, line, red, 3f)
            notes.addInk(1, line, red, 3f)
            assertEquals(UndoState(canUndo = true, canRedo = false), notes.undoState.value)

            notes.undo()
            assertTrue(notes.annotations(1).isEmpty())
            assertEquals(1, notes.annotations(0).size)
            assertEquals(null, notes.changes.replayCache.last().pageIndex) // undo may touch any page

            notes.redo()
            assertEquals(1, notes.annotations(1).size)

            notes.undo()
            notes.undo()
            assertEquals(UndoState(canUndo = false, canRedo = true), notes.undoState.value)
            notes.undo() // nothing left: harmless
            assertTrue(notes.annotations(0).isEmpty())
        }
    }

    @Test
    fun undoBackToTheSavedStateLeavesNothingToSave() = runTest {
        open("small.pdf").use { doc ->
            val notes = doc.annotator
            notes.addInk(0, line, red, 3f)
            notes.undo()
            assertFalse(notes.hasUnsavedChanges)

            notes.redo()
            assertTrue(notes.hasUnsavedChanges)
            notes.markSaved(notes.saveTo(File(context.cacheDir, "undo-saved.pdf"))!!)
            notes.undo()
            assertTrue(notes.hasUnsavedChanges)
            notes.redo()
            assertFalse(notes.hasUnsavedChanges)

            // A new edit after undo drops the saved state from the redo list.
            notes.undo()
            notes.addInk(1, line, red, 3f)
            assertTrue(notes.hasUnsavedChanges)
            assertFalse(notes.undoState.value.canRedo)
        }
    }

    @Test
    fun savedAnnotationsSurviveReopening() = runTest {
        val out = File(context.cacheDir, "saved-small.pdf")
        open("small.pdf").use { doc ->
            doc.annotator.addInk(2, line, red, 3f)
            doc.annotator.addNote(2, PdfPoint(50f, 50f), "Not", red)
            val revision = doc.annotator.saveTo(out)
            assertEquals(2, revision)
            // Writing a file alone does not count as saved: the caller confirms it.
            assertTrue(doc.annotator.hasUnsavedChanges)
            doc.annotator.markSaved(revision!!)
            assertFalse(doc.annotator.hasUnsavedChanges)
            // The open document keeps working after saving.
            assertNotNull(doc.renderPage(2, 200))
        }
        reopen(out).use { saved ->
            assertEquals(3, saved.pageCount)
            assertEquals(
                listOf(AnnotationKind.INK, AnnotationKind.NOTE),
                saved.annotator.annotations(2).map {
                    it.kind
                },
            )
            assertEquals(listOf(2 to 2), saved.annotator.annotatedPages())
        }
    }

    @Test
    fun encryptedPdfStaysEncryptedAfterSaving() = runTest {
        val out = File(context.cacheDir, "saved-encrypted.pdf")
        open("encrypted.pdf", "test123").use { doc ->
            doc.annotator.addInk(0, line, red, 3f)
            assertNotNull(doc.annotator.saveTo(out))
        }
        assertEquals(OpenResult.PasswordRequired(wrongPassword = false), PdfOpener.open(out))
        reopen(out, "test123").use { assertEquals(1, it.annotator.annotations(0).size) }
    }

    @Test
    fun inkIsVisibleWhenRendered() = runTest {
        open("small.pdf").use { doc ->
            // A thick red stroke across the empty lower half of page 1.
            doc.annotator.addInk(0, listOf(listOf(PdfPoint(100f, 700f), PdfPoint(500f, 700f))), red, 10f)
            val bitmap = doc.renderPage(0, 595)!!
            val pixel = bitmap.getPixel(300, 700)
            assertTrue("pixel=${Integer.toHexString(pixel)}", Color.red(pixel) > 200 && Color.green(pixel) < 80)
        }
    }

    @Test
    fun editsAfterCloseAreIgnored() = runTest {
        val doc = open("small.pdf")
        doc.close()
        assertFalse(doc.annotator.addInk(0, line, red, 3f))
        assertNull(doc.annotator.saveTo(File(context.cacheDir, "never.pdf")))
    }

    @Test
    fun quickEditsOnTwoPagesAreBothReported() = runTest {
        open("small.pdf").use { doc ->
            val notes = doc.annotator
            val seen = mutableListOf<DocumentChange>()
            val collector = launch { notes.changes.take(3).toList(seen) }
            runCurrent()
            // A slow collector must still see both pages, not only the last one.
            notes.addInk(0, line, red, 3f)
            notes.addInk(1, line, red, 3f)
            collector.join()
            assertEquals(listOf(null, 0, 1), seen.map { it.pageIndex })
        }
    }

    @Test
    fun deleteFindsTheSameAnnotationAfterTheListChanged() = runTest {
        open("small.pdf").use { doc ->
            val notes = doc.annotator
            val far = listOf(listOf(PdfPoint(100f, 700f), PdfPoint(300f, 700f)))
            notes.addInk(0, line, red, 3f)
            notes.addInk(0, far, red, 3f)
            val (first, second) = notes.annotations(0)
            assertTrue(notes.delete(first))
            assertTrue(notes.addNote(0, PdfPoint(500f, 50f), "Not", red))
            // Index 1 now holds the note, but the stroke is what was asked for.
            assertTrue(notes.delete(second))
            assertEquals(listOf(AnnotationKind.NOTE), notes.annotations(0).map { it.kind })
            // Once it is gone, nothing else is deleted in its place.
            assertFalse(notes.delete(second))
        }
    }

    @Test
    fun eraserMissesTheGapOfAMultiLineHighlight() = runTest {
        open("small.pdf").use { doc ->
            val lines = listOf(PdfRect(300f, 100f, 500f, 112f), PdfRect(50f, 140f, 200f, 152f))
            assertTrue(doc.annotator.addMarkup(0, MarkupStyle.HIGHLIGHT, lines, Color.YELLOW))
            assertNotNull(doc.annotator.annotationAt(0, PdfPoint(400f, 106f), 1f))
            assertNull(doc.annotator.annotationAt(0, PdfPoint(100f, 106f), 1f))
        }
    }
}
