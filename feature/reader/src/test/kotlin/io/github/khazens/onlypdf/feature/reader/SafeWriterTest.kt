package io.github.khazens.onlypdf.feature.reader

import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * File access through `file://` uris with switches to make it fail like a
 * real provider can: disk full in the middle of writing, no truncation, ...
 */
internal class FakeFiles : UriFiles {
    /** The next write throws after this many bytes. */
    var failWritesAfter: Long? = null

    /** Like providers that ignore "t": old bytes past the new end stay. */
    var truncate = true

    /** Every attempt to write throws, e.g. the permission is gone. */
    var refuseWrites = false

    var writes = 0

    private fun file(uri: Uri) = File(requireNotNull(uri.path))

    override fun openInput(uri: Uri): InputStream = FileInputStream(file(uri))

    override fun openOutput(uri: Uri): OutputStream {
        if (refuseWrites) throw SecurityException("No write permission")
        writes++
        val raf = RandomAccessFile(file(uri), "rw")
        if (truncate) raf.setLength(0)
        val limit = failWritesAfter
        failWritesAfter = null
        return object : OutputStream() {
            var written = 0L

            override fun write(b: Int) {
                if (limit != null && written >= limit) throw IOException("No space left on device")
                raf.write(b)
                written++
            }

            override fun close() = raf.close()
        }
    }

    override fun size(uri: Uri): Long = file(uri).length()
}

/** Stands in for the process being killed: an Error, so no catch (e: Exception) stops it. */
private class Killed : Error()

@RunWith(RobolectricTestRunner::class)
class SafeWriterTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val files = FakeFiles()
    private lateinit var backups: File
    private lateinit var original: File
    private lateinit var target: Uri
    private val oldBytes = ByteArray(5_000) { 1 }
    private val newBytes = ByteArray(3_000) { 2 }
    private lateinit var newFile: File

    private val writer get() = SafeWriter(backups, files)

    @Before
    fun setUp() {
        backups = File(temp.root, "backups")
        original = temp.newFile("original.pdf").apply { writeBytes(oldBytes) }
        target = Uri.fromFile(original)
        newFile = temp.newFile("new.pdf").apply { writeBytes(newBytes) }
    }

    private fun backupFiles() = backups.listFiles().orEmpty().toList()

    @Test
    fun replacesContentAndRemovesBackup() {
        assertTrue(writer.replace(target, newFile))
        assertArrayEquals(newBytes, original.readBytes())
        assertTrue(backupFiles().isEmpty())
    }

    @Test
    fun diskFullWhileWritingRestoresOriginal() {
        files.failWritesAfter = 1_000

        assertFalse(writer.replace(target, newFile))

        assertArrayEquals(oldBytes, original.readBytes())
        assertTrue(backupFiles().isEmpty())
    }

    @Test
    fun diskFullWhileMakingBackupLeavesOriginalUntouched() {
        // The backup folder can't be created: a file is in the way.
        backups.writeText("in the way")

        assertFalse(writer.replace(target, newFile))

        assertArrayEquals(oldBytes, original.readBytes())
        assertEquals("The original must not even be opened for writing", 0, files.writes)
    }

    @Test
    fun providerThatCantTruncateIsDetectedAndRestored() {
        // The new file is shorter; old bytes would stay at the end and damage the PDF.
        files.truncate = false

        assertFalse(writer.replace(target, newFile))

        assertArrayEquals(oldBytes, original.readBytes())
    }

    @Test
    fun refusedWriteLeavesOriginal() {
        files.refuseWrites = true
        assertFalse(writer.replace(target, newFile))
        assertArrayEquals(oldBytes, original.readBytes())
        assertTrue(backupFiles().isEmpty())
    }

    @Test
    fun failedRestoreKeepsBackupForNextStart() {
        files.failWritesAfter = 1_000
        // Writing fails, and so does every write after it (e.g. the disk stays full).
        val failing = object : UriFiles by files {
            override fun openOutput(uri: Uri): OutputStream =
                if (files.writes == 0) files.openOutput(uri) else throw IOException("Disk full")
        }

        assertFalse(SafeWriter(backups, failing).replace(target, newFile))
        assertEquals(2, backupFiles().size)

        // Next start: writing works again, the original comes back.
        files.failWritesAfter = null
        writer.recover { _, _ -> error("Restoring should work") }
        assertArrayEquals(oldBytes, original.readBytes())
        assertTrue(backupFiles().isEmpty())
    }

    /** Simulates the app being killed after the backup was made and [written] bytes were written. */
    private fun killedWhileWriting(written: Int) {
        files.failWritesAfter = written.toLong()
        val dying = object : UriFiles by files {
            override fun openOutput(uri: Uri): OutputStream {
                if (files.writes > 0) throw Killed()
                return files.openOutput(uri)
            }
        }
        try {
            SafeWriter(backups, dying).replace(target, newFile)
        } catch (e: Killed) {
            // The "process" died while restoring; the backup is left behind.
        }
        files.failWritesAfter = null
    }

    @Test
    fun leftoverBackupOfUnfinishedWriteRestoresOriginal() {
        killedWhileWriting(written = 1_000)
        assertEquals(1_000L, original.length())

        writer.recover { _, _ -> error("Restoring should work") }

        assertArrayEquals(oldBytes, original.readBytes())
        assertTrue(backupFiles().isEmpty())
    }

    @Test
    fun leftoverBackupOfFinishedWriteKeepsNewContent() {
        // Killed after writing everything but before the backup was deleted.
        val backup = File(backups.apply { mkdirs() }, "1.pdf").apply { writeBytes(oldBytes) }
        File(backups, "1.info").writeText("$target\n${newBytes.size}\n")
        original.writeBytes(newBytes)

        writer.recover { _, _ -> error("Nothing to restore") }

        assertArrayEquals(newBytes, original.readBytes())
        assertFalse(backup.exists())
    }

    @Test
    fun leftoverBackupThatCantBeRestoredIsHandedOver() {
        killedWhileWriting(written = 1_000)
        files.refuseWrites = true
        var kept: ByteArray? = null

        writer.recover { backup, uri ->
            assertEquals(target, uri)
            kept = backup.readBytes()
            true
        }

        assertArrayEquals(oldBytes, kept)
        assertTrue(backupFiles().isEmpty())
    }

    @Test
    fun leftoverBackupStaysIfItCantBeHandedOverEither() {
        killedWhileWriting(written = 1_000)
        files.refuseWrites = true

        writer.recover { _, _ -> false }

        assertEquals(2, backupFiles().size)
    }

    @Test
    fun incompleteBackupWithoutDescriptionIsDeleted() {
        // Killed while copying the backup: the original was never touched.
        File(backups.apply { mkdirs() }, "1.pdf").writeBytes(oldBytes.copyOf(100))

        writer.recover { _, _ -> error("Nothing to restore") }

        assertArrayEquals(oldBytes, original.readBytes())
        assertTrue(backupFiles().isEmpty())
    }
}
