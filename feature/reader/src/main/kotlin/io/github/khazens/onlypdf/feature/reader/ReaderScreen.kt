package io.github.khazens.onlypdf.feature.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.core.pdf.PdfLink
import io.github.khazens.onlypdf.core.pdf.TextSelection
import io.github.khazens.onlypdf.feature.reader.text.SearchState
import io.github.khazens.onlypdf.feature.reader.viewer.Highlight
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

@Composable
fun ReaderRoute(viewModel: ReaderViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    when (val current = state) {
        ReaderUiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        is ReaderUiState.PasswordNeeded -> {
            Box(Modifier.fillMaxSize())
            PasswordDialog(current.wrongPassword, onSubmit = viewModel::submitPassword, onCancel = onBack)
        }
        is ReaderUiState.Error -> ReaderError(
            reason = current.reason,
            onBack = onBack,
            onRemove = {
                viewModel.forgetDocument()
                onBack()
            },
        )
        is ReaderUiState.Ready -> ReaderContent(current, viewModel, onBack)
    }
}

/** What the top of the reader shows. */
private enum class TopBarMode { NORMAL, SEARCH, SELECTION }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderContent(ready: ReaderUiState.Ready, viewModel: ReaderViewModel, onBack: () -> Unit) {
    val document = ready.document
    val viewerState = ready.viewerState
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val search by ready.search.state.collectAsStateWithLifecycle()
    val selection by ready.selection.selection.collectAsStateWithLifecycle()

    var barsVisible by rememberSaveable { mutableStateOf(true) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var showGoToPage by rememberSaveable { mutableStateOf(false) }
    var showPanel by rememberSaveable { mutableStateOf(false) }
    var draggingHandle by remember { mutableStateOf(false) }
    var recentlyScrolled by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val mode = when {
        selection != null -> TopBarMode.SELECTION
        searchOpen -> TopBarMode.SEARCH
        else -> TopBarMode.NORMAL
    }
    // Search and selection need their toolbar, so it never hides then.
    val topBarVisible = barsVisible || mode != TopBarMode.NORMAL

    // Bar sizes that ignore visibility, so the padding does not jump in full screen.
    val density = LocalDensity.current
    val statusBarHeight = with(density) { WindowInsets.statusBarsIgnoringVisibility.getTop(density).toDp() }
    val navigationBarHeight = with(density) { WindowInsets.navigationBarsIgnoringVisibility.getBottom(density).toDp() }
    val toolbarBottomPx = with(density) { (statusBarHeight + TOOLBAR_HEIGHT).toPx() }

    val closeSearch = {
        searchOpen = false
        ready.search.clear()
    }
    BackHandler {
        when (mode) {
            TopBarMode.SELECTION -> ready.selection.clear()
            TopBarMode.SEARCH -> closeSearch()
            TopBarMode.NORMAL -> onBack()
        }
    }
    SystemBarsVisible(topBarVisible)
    KeepScreenOn(settings.keepScreenOn)

    // Save the position once a scroll or zoom has settled.
    LaunchedEffect(viewerState) {
        snapshotFlow {
            Triple(viewerState.currentPage, viewerState.zoom, viewerState.isScrolling || viewerState.isZooming)
        }
            .filter { (_, _, busy) -> !busy }
            .collect { (page, zoom, _) -> viewModel.onPositionChanged(page, zoom) }
    }

    // Keep the page indicator visible for a moment after scrolling stops.
    LaunchedEffect(viewerState.isScrolling) {
        if (viewerState.isScrolling) {
            recentlyScrolled = true
        } else {
            delay(1500)
            recentlyScrolled = false
        }
    }

    // Bring the current search hit into view whenever it changes. The app draws
    // edge to edge, so the keyboard covers the viewer instead of shrinking it.
    val currentHit = search.currentHit
    val keyboardHeight = WindowInsets.ime.getBottom(density).toFloat()
    LaunchedEffect(currentHit) {
        currentHit?.let { viewerState.showRect(it.pageIndex, it.rects.first(), toolbarBottomPx, keyboardHeight) }
    }

    val onTap: (Offset) -> Unit = { position ->
        if (selection != null) {
            ready.selection.clear()
        } else {
            val target = viewerState.viewport?.screenToPage(position.x, position.y)
            scope.launch {
                when (val link = target?.let { ready.links.linkAt(it.first, it.second) }) {
                    is PdfLink.Internal -> viewerState.goToPage(link.pageIndex)
                    is PdfLink.External -> ReaderActions.openLink(context, link.uri)
                    null -> barsVisible = !barsVisible
                }
            }
        }
    }
    val onLongPress: (Offset) -> Unit = { position ->
        viewerState.viewport?.screenToPage(position.x, position.y)?.let { (page, point) ->
            ready.selection.selectWord(page, point)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        PdfViewer(
            document = document,
            state = viewerState,
            colorMode = settings.pageColorMode,
            columns = if (settings.twoPageView && landscape) 2 else 1,
            highlights = remember(search, selection) { highlightsOf(search, selection) },
            onTap = onTap,
            onLongPress = onLongPress,
            onScrollStarted = { if (mode == TopBarMode.NORMAL) barsVisible = false },
            // Room for the status bar + toolbar above the first page and the
            // navigation bar below the last one.
            contentPadding = PaddingValues(
                top = statusBarHeight + TOOLBAR_HEIGHT,
                bottom = navigationBarHeight + 8.dp,
            ),
        )

        val viewport = viewerState.viewport
        val currentSelection = selection
        if (currentSelection != null && viewport != null) {
            SelectionHandles(currentSelection, viewport, onMove = ready.selection::moveHandle)
        }

        AnimatedVisibility(
            visible = topBarVisible,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            when (mode) {
                TopBarMode.SELECTION -> SelectionTopBar(
                    onCopy = {
                        currentSelection?.let { ReaderActions.copy(context, it.text) }
                        ready.selection.clear()
                    },
                    onShare = {
                        currentSelection?.let { ReaderActions.share(context, it.text) }
                        ready.selection.clear()
                    },
                    onSelectAll = {
                        currentSelection?.let {
                            ready.selection.selectAll(it.pageIndex, document.pageSizes[it.pageIndex])
                        }
                    },
                    onClose = ready.selection::clear,
                )
                TopBarMode.SEARCH -> SearchTopBar(
                    state = search,
                    onQueryChange = { ready.search.search(it, viewerState.currentPage) },
                    onPrevious = ready.search::previous,
                    onNext = ready.search::next,
                    onClose = closeSearch,
                )
                TopBarMode.NORMAL -> ReaderTopBar(
                    title = ready.title,
                    settings = settings,
                    isBookmarked = viewerState.currentPage in bookmarks,
                    onBack = onBack,
                    onSearch = { searchOpen = true },
                    onToggleBookmark = { viewModel.toggleBookmark(viewerState.currentPage) },
                    onOpenContents = { showPanel = true },
                    onGoToPage = { showGoToPage = true },
                    onColorModeChange = viewModel::setPageColorMode,
                    onKeepScreenOnChange = viewModel::setKeepScreenOn,
                    onTwoPageViewChange = viewModel::setTwoPageView,
                )
            }
        }

        val showOverlays = barsVisible || recentlyScrolled || draggingHandle
        AnimatedVisibility(
            visible = showOverlays,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            PageIndicator(viewerState.currentPage, document.pageCount)
        }

        if (document.pageCount > FAST_SCROLL_MIN_PAGES) {
            AnimatedVisibility(
                visible = showOverlays,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(top = 64.dp, bottom = 64.dp),
            ) {
                FastScrollHandle(
                    fraction = viewport?.scrollFraction ?: 0f,
                    onScrollTo = viewerState::scrollToFraction,
                    onDragStateChanged = { draggingHandle = it },
                )
            }
        }
    }

    if (showGoToPage) {
        GoToPageDialog(
            pageCount = document.pageCount,
            onGo = {
                viewerState.goToPage(it)
                showGoToPage = false
            },
            onDismiss = { showGoToPage = false },
        )
    }

    if (showPanel) {
        NavigationPanel(
            document = document,
            currentPage = viewerState.currentPage,
            bookmarks = bookmarks,
            onGoToPage = {
                viewerState.goToPage(it)
                showPanel = false
            },
            onRemoveBookmark = viewModel::removeBookmark,
            onDismiss = { showPanel = false },
        )
    }
}

private val SearchHitColor = Color(0x66FFEB3B)
private val CurrentHitColor = Color(0x99FF9800)
private val SelectionColor = Color(0x553F7FFF)

/** Search hits (current one stronger) and selected text, drawn over the pages. */
private fun highlightsOf(search: SearchState, selection: TextSelection?) = buildList {
    search.hits.forEachIndexed { index, hit ->
        val color = if (index == search.current) CurrentHitColor else SearchHitColor
        hit.rects.forEach { add(Highlight(hit.pageIndex, it, color)) }
    }
    selection?.rects?.forEach { add(Highlight(selection.pageIndex, it, SelectionColor)) }
}

@Composable
private fun ReaderError(reason: OpenResult.Reason, onBack: () -> Unit, onRemove: () -> Unit) {
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .testTag("reader_error"),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text(stringResource(reason.message()), textAlign = TextAlign.Center)
            if (reason == OpenResult.Reason.UNREADABLE) {
                OutlinedButton(onClick = onRemove) { Text(stringResource(R.string.reader_remove_from_recent)) }
            }
            Button(onClick = onBack) { Text(stringResource(R.string.reader_back)) }
        }
    }
}

/** Hides the status and navigation bars while reading in full screen. */
@Composable
private fun SystemBarsVisible(visible: Boolean) {
    val view = LocalView.current
    DisposableEffect(visible) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun OpenResult.Reason.message(): Int = when (this) {
    OpenResult.Reason.UNREADABLE -> R.string.reader_error_unreadable
    OpenResult.Reason.INVALID -> R.string.reader_error_invalid
    OpenResult.Reason.EMPTY -> R.string.reader_error_empty
}

private const val FAST_SCROLL_MIN_PAGES = 3
private val TOOLBAR_HEIGHT = 64.dp
