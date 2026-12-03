package io.github.khazens.onlypdf.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.khazens.onlypdf.core.data.PageColorMode
import io.github.khazens.onlypdf.core.data.Settings
import io.github.khazens.onlypdf.core.pdf.MarkupStyle
import io.github.khazens.onlypdf.feature.reader.text.SearchState

private val barColors
    @Composable get() = TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTopBar(
    title: String,
    settings: Settings,
    isBookmarked: Boolean,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenContents: () -> Unit,
    onGoToPage: () -> Unit,
    onColorModeChange: (PageColorMode) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onTwoPageViewChange: (Boolean) -> Unit,
    onAnnotate: () -> Unit,
    onFingerDrawingChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onSaveAs: () -> Unit,
    onSharePdf: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_back))
            }
        },
        actions = {
            IconButton(onClick = onSearch) {
                Icon(Icons.Filled.Search, stringResource(R.string.reader_search))
            }
            IconButton(onClick = onToggleBookmark) {
                if (isBookmarked) {
                    Icon(Icons.Filled.Bookmark, stringResource(R.string.reader_bookmark_remove))
                } else {
                    Icon(Icons.Filled.BookmarkBorder, stringResource(R.string.reader_bookmark_add))
                }
            }
            IconButton(onClick = onOpenContents) {
                Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.reader_contents))
            }
            IconButton(onClick = onAnnotate) {
                Icon(Icons.Filled.Draw, stringResource(R.string.reader_annotate))
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.reader_more))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reader_go_to_page)) },
                        onClick = {
                            menuOpen = false
                            onGoToPage()
                        },
                    )
                    HorizontalDivider()
                    Text(
                        stringResource(R.string.reader_page_colors),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    PageColorMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(stringResource(mode.label())) },
                            leadingIcon = { RadioButton(selected = settings.pageColorMode == mode, onClick = null) },
                            onClick = { onColorModeChange(mode) },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reader_two_page_view)) },
                        leadingIcon = { Checkbox(checked = settings.twoPageView, onCheckedChange = null) },
                        onClick = { onTwoPageViewChange(!settings.twoPageView) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reader_keep_screen_on)) },
                        leadingIcon = { Checkbox(checked = settings.keepScreenOn, onCheckedChange = null) },
                        onClick = { onKeepScreenOnChange(!settings.keepScreenOn) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reader_finger_drawing)) },
                        leadingIcon = { Checkbox(checked = settings.fingerDrawing, onCheckedChange = null) },
                        onClick = { onFingerDrawingChange(!settings.fingerDrawing) },
                    )
                    HorizontalDivider()
                    listOf(
                        R.string.reader_save to onSave,
                        R.string.reader_save_as to onSaveAs,
                        R.string.reader_share_pdf to onSharePdf,
                    ).forEach { (label, action) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(label)) },
                            onClick = {
                                menuOpen = false
                                action()
                            },
                        )
                    }
                }
            }
        },
        colors = barColors,
    )
}

/** Replaces the toolbar while searching: query field, match counter and previous/next. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchTopBar(
    state: SearchState,
    onQueryChange: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    // Cursor at the end, so typing continues a query restored after rotation.
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(state.query, TextRange(state.query.length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_search_close))
            }
        },
        title = {
            TextField(
                value = query,
                onValueChange = {
                    val changed = it.text != query.text
                    query = it
                    if (changed) onQueryChange(it.text)
                },
                placeholder = { Text(stringResource(R.string.reader_search_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onNext() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .focusRequester(focus)
                    .testTag("search_field"),
            )
        },
        actions = {
            when {
                state.searching && state.hits.isEmpty() ->
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                state.hits.isNotEmpty() -> Text(
                    stringResource(R.string.reader_search_count, state.current + 1, state.hits.size),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag("search_count"),
                )
                state.query.isNotBlank() -> Text(
                    stringResource(R.string.reader_search_none),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag("search_count"),
                )
            }
            IconButton(onClick = onPrevious, enabled = state.hits.isNotEmpty()) {
                Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.reader_search_previous))
            }
            IconButton(onClick = onNext, enabled = state.hits.isNotEmpty()) {
                Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.reader_search_next))
            }
        },
        colors = barColors,
    )
}

/** Toolbar shown while text is selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionTopBar(
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSelectAll: () -> Unit,
    onClose: () -> Unit,
    onMarkup: (MarkupStyle) -> Unit = {},
    canMarkup: Boolean = false,
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, stringResource(R.string.reader_clear_selection))
            }
        },
        title = {},
        actions = {
            if (canMarkup) {
                IconButton(onClick = { onMarkup(MarkupStyle.HIGHLIGHT) }) {
                    Icon(Icons.Filled.BorderColor, stringResource(R.string.reader_highlight))
                }
                IconButton(onClick = { onMarkup(MarkupStyle.UNDERLINE) }) {
                    Icon(Icons.Filled.FormatUnderlined, stringResource(R.string.reader_underline))
                }
                IconButton(onClick = { onMarkup(MarkupStyle.STRIKE_OUT) }) {
                    Icon(Icons.Filled.FormatStrikethrough, stringResource(R.string.reader_strike_out))
                }
            }
            IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, stringResource(R.string.reader_copy)) }
            IconButton(onClick = onShare) { Icon(Icons.Filled.Share, stringResource(R.string.reader_share)) }
            IconButton(onClick = onSelectAll) {
                Icon(Icons.Filled.SelectAll, stringResource(R.string.reader_select_all))
            }
        },
        colors = barColors,
    )
}

internal fun PageColorMode.label(): Int = when (this) {
    PageColorMode.NORMAL -> R.string.reader_color_normal
    PageColorMode.NIGHT -> R.string.reader_color_night
    PageColorMode.SEPIA -> R.string.reader_color_sepia
}
