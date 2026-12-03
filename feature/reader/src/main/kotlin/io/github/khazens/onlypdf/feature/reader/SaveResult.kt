package io.github.khazens.onlypdf.feature.reader

import android.net.Uri

/** Outcome of saving notes into a PDF. */
sealed interface SaveResult {
    /** Written back to the file that was opened (or the last "save as" target). */
    data object Saved : SaveResult

    /** The original could not be changed, so a copy was written to [location]. */
    data class SavedCopy(val uri: Uri, val location: String) : SaveResult

    data object Failed : SaveResult
}
