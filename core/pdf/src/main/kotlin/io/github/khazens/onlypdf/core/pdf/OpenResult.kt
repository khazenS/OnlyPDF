package io.github.khazens.onlypdf.core.pdf

/** Outcome of trying to open a document. */
sealed interface OpenResult {
    data class Success(val document: PdfDocument) : OpenResult

    /** The document is encrypted and needs a password (or the given one was wrong). */
    data class PasswordRequired(val wrongPassword: Boolean) : OpenResult

    data class Failure(val reason: Reason, val cause: Throwable? = null) : OpenResult

    enum class Reason {
        /** The file could not be read (missing, revoked permission, I/O error). */
        UNREADABLE,

        /** The file was read but is not a valid PDF. */
        INVALID,

        /** The PDF has no pages. */
        EMPTY,
    }
}
