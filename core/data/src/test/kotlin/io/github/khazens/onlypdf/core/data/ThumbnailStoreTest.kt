package io.github.khazens.onlypdf.core.data

import android.graphics.Bitmap
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ThumbnailStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    @Test
    fun savesWithoutLeavingTempFiles() {
        val folder = File(temp.root, "thumbs")
        val store = ThumbnailStore(folder)

        assertTrue(store.save("content://a", bitmap))

        assertEquals(listOf(store.fileFor("content://a")), folder.listFiles()!!.toList())
    }

    @Test
    fun failingDiskDoesNotCrash() {
        // The folder can't be created because a file is in the way, like a full or broken disk.
        val folder = temp.newFile("thumbs")
        val store = ThumbnailStore(folder)

        assertFalse(store.save("content://a", bitmap))
        assertFalse(store.fileFor("content://a").exists())
    }

    @Test
    fun moveLetsAnotherUriUseThePreview() {
        val store = ThumbnailStore(File(temp.root, "thumbs"))
        store.save("content://a", bitmap)

        store.move("content://a", "content://b")

        assertTrue(store.fileFor("content://b").exists())
        assertFalse(store.fileFor("content://a").exists())
    }

    /** WEBP_LOSSY does not exist before Android 11; using it crashed on Android 8 to 10. */
    @Test
    @Config(sdk = [29])
    fun savesOnAndroid10() {
        val store = ThumbnailStore(File(temp.root, "thumbs"))
        assertTrue(store.save("content://a", bitmap))
    }
}
