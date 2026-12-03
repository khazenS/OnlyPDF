package io.github.khazens.onlypdf.feature.reader.annotate

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.khazens.onlypdf.core.pdf.UndoState
import io.github.khazens.onlypdf.feature.reader.R

/** Bottom toolbar of note mode: tools, color, thickness, undo/redo and done. */
@Composable
internal fun AnnotationToolbar(
    state: AnnotationUiState,
    undo: UndoState,
    onToolChange: (AnnotationTool) -> Unit,
    onStyleChange: (AnnotationTool, PenStyle) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tool = state.tool
    val drawing = tool == AnnotationTool.PEN || tool == AnnotationTool.HIGHLIGHTER
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth().testTag("annotation_toolbar"),
    ) {
        Column(Modifier.navigationBarsPadding()) {
            if (drawing && tool != null) {
                StyleRow(tool, state.styleFor(tool), onStyleChange)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                ToolButton(AnnotationTool.PEN, Icons.Filled.Edit, R.string.reader_tool_pen, tool, onToolChange)
                ToolButton(
                    AnnotationTool.HIGHLIGHTER,
                    Icons.Filled.BorderColor,
                    R.string.reader_tool_highlighter,
                    tool,
                    onToolChange,
                )
                ToolButton(
                    AnnotationTool.ERASER,
                    ImageVector.vectorResource(R.drawable.ic_eraser),
                    R.string.reader_tool_eraser,
                    tool,
                    onToolChange,
                )
                ToolButton(
                    AnnotationTool.NOTE,
                    Icons.AutoMirrored.Filled.StickyNote2,
                    R.string.reader_tool_note,
                    tool,
                    onToolChange,
                )
                VerticalDivider(Modifier.height(32.dp).padding(horizontal = 8.dp))
                IconButton(onClick = onUndo, enabled = undo.canUndo) {
                    Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.reader_undo))
                }
                IconButton(onClick = onRedo, enabled = undo.canRedo) {
                    Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.reader_redo))
                }
                IconButton(onClick = onDone) {
                    Icon(Icons.Filled.Check, stringResource(R.string.reader_done))
                }
            }
        }
    }
}

@Composable
private fun ToolButton(
    tool: AnnotationTool,
    icon: ImageVector,
    label: Int,
    selected: AnnotationTool?,
    onSelect: (AnnotationTool) -> Unit,
) {
    FilledIconToggleButton(checked = tool == selected, onCheckedChange = { onSelect(tool) }) {
        Icon(icon, stringResource(label))
    }
}

/** Color dots and thickness dots for the pen or highlighter. */
@Composable
private fun StyleRow(tool: AnnotationTool, style: PenStyle, onStyleChange: (AnnotationTool, PenStyle) -> Unit) {
    val colors = if (tool == AnnotationTool.HIGHLIGHTER) HIGHLIGHTER_COLORS else PEN_COLORS
    val widths = if (tool == AnnotationTool.HIGHLIGHTER) HIGHLIGHTER_WIDTHS else PEN_WIDTHS
    val colorLabel = stringResource(R.string.reader_tool_color)
    val widthLabel = stringResource(R.string.reader_tool_width)
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
    ) {
        colors.forEachIndexed { i, color ->
            val selected = color == style.color
            Box(
                Modifier
                    .size(28.dp)
                    .background(Color(color).copy(alpha = 1f), CircleShape)
                    .border(if (selected) 3.dp else 1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    .semantics {
                        contentDescription = "$colorLabel ${i + 1}"
                        this.selected = selected
                    }
                    .clickable { onStyleChange(tool, style.copy(color = color)) },
            )
        }
        Box(Modifier.width(8.dp))
        widths.forEachIndexed { i, width ->
            val selected = width == style.width
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp)
                    .border(if (selected) 2.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    .semantics {
                        contentDescription = "$widthLabel ${i + 1}"
                        this.selected = selected
                    }
                    .clickable { onStyleChange(tool, style.copy(width = width)) },
            ) {
                Box(Modifier.size((6 + i * 5).dp).background(MaterialTheme.colorScheme.onSurface, CircleShape))
            }
        }
    }
}

/** Writes a new sticky note or shows, edits and deletes an existing one. */
@Composable
internal fun NoteDialog(
    initialText: String,
    isNew: Boolean,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initialText) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.reader_note_new else R.string.reader_note_edit)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.reader_note_hint)) },
                minLines = 3,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier
                    .focusRequester(focus)
                    .testTag("note_field"),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(R.string.reader_save))
            }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onClick = onDelete) { Text(stringResource(R.string.reader_delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.reader_cancel)) }
            }
        },
    )
}
