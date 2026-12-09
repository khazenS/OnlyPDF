package io.github.khazens.onlypdf.core.pdf

/**
 * Knows whether the document differs from its last saved state. Each edit gets a
 * new id; undo and redo move along the list of ids like the undo journal does.
 * So undoing back to the saved state is clean again, while a new edit after an
 * undo (which drops the redo steps) is never mistaken for the saved state.
 *
 * Not thread-safe; [PdfAnnotator] calls it from its single worker thread.
 */
class SavePoint {
    /** States reachable by undo and redo; [position] is the current one. */
    private val states = mutableListOf(0)
    private var position = 0
    private var nextId = 1

    @Volatile
    private var currentId = 0

    @Volatile
    private var savedId = 0

    /** The current state, to hand to [markSaved] once it is written. */
    val current: Int get() = currentId

    val hasUnsavedChanges: Boolean get() = currentId != savedId

    fun onEdit() {
        while (states.size > position + 1) states.removeAt(states.lastIndex)
        states += nextId++
        position++
        currentId = states[position]
    }

    fun onUndo() {
        if (position == 0) return
        position--
        currentId = states[position]
    }

    fun onRedo() {
        if (position == states.lastIndex) return
        position++
        currentId = states[position]
    }

    fun markSaved(state: Int) {
        savedId = state
    }
}
