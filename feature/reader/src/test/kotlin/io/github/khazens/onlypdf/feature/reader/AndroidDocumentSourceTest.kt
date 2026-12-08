package io.github.khazens.onlypdf.feature.reader

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.khazens.onlypdf.core.data.ThumbnailStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AndroidDocumentSourceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val thumbnails = ThumbnailStore(File(context.filesDir, "thumbs"))
    private val workingFolder = File(context.cacheDir, "working")

    private fun source(files: UriFiles = ResolverFiles(context.contentResolver)) =
        AndroidDocumentSource(context, thumbnails, files)

    private fun pdfFile(name: String, bytes: ByteArray) = File(context.filesDir, name).apply { writeBytes(bytes) }

    @Test
    fun workingCopyFailingMidwayLeavesNoPartialFile() {
        val files = object : UriFiles by FakeFiles() {
            override fun openInput(uri: Uri): InputStream = object : InputStream() {
                var count = 0

                override fun read(): Int = if (count++ < 10_000) 7 else throw IOException("No space left on device")
            }
        }

        assertNull(source(files).copyToWorkingFile(Uri.parse("content://x/doc.pdf")))
        assertTrue(workingFolder.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun providerCrashWhileCopyingIsNotFatal() {
        val files = object : UriFiles by FakeFiles() {
            override fun openInput(uri: Uri): InputStream = throw IllegalStateException("Provider bug")
        }
        assertNull(source(files).copyToWorkingFile(Uri.parse("content://x/doc.pdf")))
    }

    @Test
    fun workingCopyHasTheFileContent() {
        val original = pdfFile("a.pdf", ByteArray(1234) { it.toByte() })
        val copy = source().copyToWorkingFile(Uri.fromFile(original))
        assertNotNull(copy)
        assertArrayEquals(original.readBytes(), copy!!.readBytes())
    }

    @Test
    fun startUpRestoresOriginalOfAnInterruptedSave() = runTest {
        val oldBytes = ByteArray(4_000) { 3 }
        val target = pdfFile("interrupted.pdf", oldBytes.copyOf(500))
        val backups = File(context.filesDir, "save-backup").apply { mkdirs() }
        File(backups, "1.pdf").writeBytes(oldBytes)
        File(backups, "1.info").writeText("${Uri.fromFile(target)}\n9999\n")

        source().startUp()

        assertArrayEquals(oldBytes, target.readBytes())
        assertTrue(backups.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun startUpDeletesLeftoverTempFilesAndOldSharedCopies() = runTest {
        val now = System.currentTimeMillis()
        val working = File(context.cacheDir, "working/1.pdf").apply { parentFile!!.mkdirs() }.apply { writeText("x") }
        val pipe = File(context.cacheDir, "pipe/2.pdf").apply { parentFile!!.mkdirs() }.apply { writeText("x") }
        val share = File(context.cacheDir, "share").apply { mkdirs() }
        val oldShare = File(share, "old.pdf").apply {
            writeText("x")
            setLastModified(now - 2 * 24 * 60 * 60 * 1000L)
        }
        val newShare = File(share, "new.pdf").apply { writeText("x") }

        source().startUp()

        assertFalse(working.exists())
        assertFalse(pipe.exists())
        assertFalse(oldShare.exists())
        assertTrue("A copy shared just now may still be read", newShare.exists())
        assertEquals(listOf(newShare), share.listFiles()!!.toList())
    }
}
