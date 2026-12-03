package io.github.khazens.onlypdf.feature.reader

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import io.github.khazens.onlypdf.core.pdf.OutlineItem
import io.github.khazens.onlypdf.core.pdf.PdfDocument

private enum class PanelTab(val label: Int) {
    CONTENTS(R.string.reader_tab_contents),
    PAGES(R.string.reader_tab_pages),
    BOOKMARKS(R.string.reader_tab_bookmarks),
    NOTES(R.string.reader_tab_notes),
}

/** Full screen panel with the table of contents, page thumbnails and bookmarks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NavigationPanel(
    document: PdfDocument,
    currentPage: Int,
    bookmarks: List<Int>,
    loadAnnotatedPages: suspend () -> List<Pair<Int, Int>>,
    onGoToPage: (Int) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val outline by produceState<List<OutlineItem>?>(null, document) { value = document.outline() }
    // -1 until the user picks a tab: then open Contents if the document has one, else Pages.
    var chosenTab by rememberSaveable { mutableIntStateOf(-1) }
    val tab = when {
        chosenTab >= 0 -> PanelTab.entries[chosenTab]
        outline.isNullOrEmpty() -> PanelTab.PAGES
        else -> PanelTab.CONTENTS
    }
    val thumbnails = remember(document) { ThumbnailCache(document) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        LightStatusBarIcons(light = MaterialTheme.colorScheme.surface.luminance() > 0.5f)
        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = { Text(stringResource(R.string.reader_contents)) },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, stringResource(R.string.reader_close))
                            }
                        },
                    )
                    PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 0.dp) {
                        PanelTab.entries.forEach { entry ->
                            Tab(
                                selected = entry == tab,
                                onClick = { chosenTab = entry.ordinal },
                                text = { Text(stringResource(entry.label)) },
                            )
                        }
                    }
                }
            },
            modifier = Modifier.testTag("navigation_panel"),
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (tab) {
                    PanelTab.CONTENTS -> OutlineList(outline, onGoToPage)
                    PanelTab.PAGES -> PageGrid(document.pageCount, currentPage, bookmarks, thumbnails, onGoToPage)
                    PanelTab.BOOKMARKS -> BookmarkList(bookmarks, thumbnails, onGoToPage, onRemoveBookmark)
                    PanelTab.NOTES -> AnnotatedPageList(loadAnnotatedPages, thumbnails, onGoToPage)
                }
            }
        }
    }
}

@Composable
private fun OutlineList(outline: List<OutlineItem>?, onGoToPage: (Int) -> Unit) {
    if (outline == null) return
    if (outline.isEmpty()) {
        EmptyMessage(stringResource(R.string.reader_no_outline))
        return
    }
    val rows = remember(outline) { flatten(outline) }
    LazyColumn(Modifier.testTag("outline_list")) {
        items(rows) { (item, depth) ->
            val page = item.pageIndex
            ListItem(
                headlineContent = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                trailingContent = page?.let { { Text((it + 1).toString()) } },
                modifier = Modifier
                    .padding(start = (depth * 16).dp)
                    .clickable(enabled = page != null) { page?.let(onGoToPage) },
            )
        }
    }
}

/** Turns the outline tree into a list of (item, depth) rows. */
internal fun flatten(items: List<OutlineItem>, depth: Int = 0): List<Pair<OutlineItem, Int>> =
    items.flatMap { listOf(it to depth) + flatten(it.children, depth + 1) }

@Composable
private fun PageGrid(
    pageCount: Int,
    currentPage: Int,
    bookmarks: List<Int>,
    thumbnails: ThumbnailCache,
    onGoToPage: (Int) -> Unit,
) {
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = currentPage)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        state = gridState,
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.testTag("page_grid"),
    ) {
        itemsIndexed(List(pageCount) { it }, key = { _, page -> page }) { _, page ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onGoToPage(page) },
            ) {
                PageThumbnail(
                    page,
                    thumbnails,
                    highlighted = page == currentPage,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text((page + 1).toString(), style = MaterialTheme.typography.labelMedium)
                    if (page in bookmarks) {
                        Icon(
                            Icons.Filled.Bookmark,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarkList(
    bookmarks: List<Int>,
    thumbnails: ThumbnailCache,
    onGoToPage: (Int) -> Unit,
    onRemove: (Int) -> Unit,
) {
    if (bookmarks.isEmpty()) {
        EmptyMessage(stringResource(R.string.reader_no_bookmarks))
        return
    }
    LazyColumn(Modifier.testTag("bookmark_list")) {
        items(bookmarks, key = { it }) { page ->
            ListItem(
                leadingContent = {
                    PageThumbnail(page, thumbnails, modifier = Modifier.size(width = 44.dp, height = 60.dp))
                },
                headlineContent = { Text(stringResource(R.string.reader_page_n, page + 1)) },
                trailingContent = {
                    IconButton(onClick = { onRemove(page) }) {
                        Icon(Icons.Filled.Delete, stringResource(R.string.reader_delete_bookmark))
                    }
                },
                modifier = Modifier.clickable { onGoToPage(page) },
            )
        }
    }
}

/** Pages that have notes, with how many. Loaded when the tab opens. */
@Composable
private fun AnnotatedPageList(
    load: suspend () -> List<Pair<Int, Int>>,
    thumbnails: ThumbnailCache,
    onGoToPage: (Int) -> Unit,
) {
    val pages by produceState<List<Pair<Int, Int>>?>(null) { value = load() }
    val list = pages ?: return
    if (list.isEmpty()) {
        EmptyMessage(stringResource(R.string.reader_no_notes))
        return
    }
    LazyColumn(Modifier.testTag("notes_list")) {
        items(list, key = { it.first }) { (page, count) ->
            ListItem(
                leadingContent = {
                    PageThumbnail(page, thumbnails, modifier = Modifier.size(width = 44.dp, height = 60.dp))
                },
                headlineContent = { Text(stringResource(R.string.reader_page_n, page + 1)) },
                supportingContent = { Text(pluralStringResource(R.plurals.reader_notes_on_page, count, count)) },
                modifier = Modifier.clickable { onGoToPage(page) },
            )
        }
    }
}

@Composable
private fun EmptyMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PageThumbnail(
    page: Int,
    thumbnails: ThumbnailCache,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    val widthPx = with(LocalDensity.current) { THUMBNAIL_WIDTH.roundToPx() }
    val bitmap by produceState(thumbnails.cached(page), page) { value = thumbnails.load(page, widthPx) }
    val size = thumbnails.pageSize(page)
    val border = if (highlighted) {
        BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    Box(
        modifier
            .aspectRatio(size.aspectRatio)
            .background(Color.White)
            .border(border),
    ) {
        bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}

/** A dialog has its own window, so its status bar icon color must be set separately. */
@Composable
private fun LightStatusBarIcons(light: Boolean) {
    val view = LocalView.current
    LaunchedEffect(light) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = light
    }
}

private val THUMBNAIL_WIDTH = 104.dp

/** Small page images for the panel, kept while the panel is open. */
internal class ThumbnailCache(private val document: PdfDocument) {
    private val cache = object : LruCache<Int, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    fun pageSize(page: Int) = document.pageSizes[page]

    fun cached(page: Int): Bitmap? = cache.get(page)

    suspend fun load(page: Int, widthPx: Int): Bitmap? =
        cache.get(page) ?: document.renderPage(page, widthPx)?.also { cache.put(page, it) }
}
