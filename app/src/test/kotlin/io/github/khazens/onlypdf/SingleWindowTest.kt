package io.github.khazens.onlypdf

import android.content.ComponentName
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SingleWindowTest {

    /**
     * Two windows would each hold their own copy of a document, and the one that
     * saves last would overwrite the other's notes. "Open with" must reuse the window.
     */
    @Test
    fun mainActivityRunsAsOneInstance() {
        val context = ApplicationProvider.getApplicationContext<OnlyPdfApplication>()
        val info = context.packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
    }
}
