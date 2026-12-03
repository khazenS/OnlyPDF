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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.khazens.onlypdf.core.data.PageColorMode
import io.github.khazens.onlypdf.core.data.Settings
import io.github.khazens.onlypdf.core.pdf.OpenResult
import io.github.khazens.onlypdf.feature.reader.viewer.PdfViewer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter

@Composable
fun ReaderRoute(viewModel: ReaderViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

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
        is ReaderUiState.Ready -> ReaderContent(
            ready = current,
            settings = settings,
            onBack = onBack,
            onPositionChanged = viewModel::onPositionChanged,
            onColorModeChange = viewModel::setPageColorMode,
            onKeepScreenOnChange = viewModel::setKeepScreenOn,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderContent(
    ready: ReaderUiState.Ready,
    settings: Settings,
    onBack: () -> Unit,
    onPositionChanged: (page: Int, zoom: Float) -> Unit,
    onColorModeChange: (PageColorMode) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
) {
    val document = ready.document
    val viewerState = ready.viewerState
    var barsVisible by rememberSaveable { mutableStateOf(true) }
    var showGoToPage by rememberSaveable { mutableStateOf(false) }
    var draggingHandle by remember { mutableStateOf(false) }
    var recentlyScrolled by remember { mutableStateOf(false) }

    // Bar sizes that ignore visibility, so the padding does not jump in full screen.
    val density = LocalDensity.current
    val statusBarHeight = with(density) { WindowInsets.statusBarsIgnoringVisibility.getTop(density).toDp() }
    val navigationBarHeight = with(density) { WindowInsets.navigationBarsIgnoringVisibility.getBottom(density).toDp() }

    BackHandler(onBack = onBack)
    SystemBarsVisible(barsVisible)
    KeepScreenOn(settings.keepScreenOn)

    // Save the position once a scroll or zoom has settled.
    LaunchedEffect(viewerState) {
        snapshotFlow {
            Triple(viewerState.currentPage, viewerState.zoom, viewerState.isScrolling || viewerState.isZooming)
        }
            .filter { (_, _, busy) -> !busy }
            .collect { (page, zoom, _) -> onPositionChanged(page, zoom) }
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
    val showOverlays = barsVisible || recentlyScrolled || draggingHandle

    Box(Modifier.fillMaxSize()) {
        PdfViewer(
            document = document,
            state = viewerState,
            colorMode = settings.pageColorMode,
            onTap = { barsVisible = !barsVisible },
            onScrollStarted = { barsVisible = false },
            // Room for the status bar + toolbar above the first page and the
            // navigation bar below the last one.
            contentPadding = PaddingValues(
                top = statusBarHeight + TOOLBAR_HEIGHT,
                bottom = navigationBarHeight + 8.dp,
            ),
        )

        AnimatedVisibility(
            visible = barsVisible,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopBar(
                title = ready.title,
                settings = settings,
                onBack = onBack,
                onGoToPage = { showGoToPage = true },
                onColorModeChange = onColorModeChange,
                onKeepScreenOnChange = onKeepScreenOnChange,
            )
        }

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
                    fraction = viewerState.viewport?.scrollFraction ?: 0f,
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderTopBar(
    title: String,
    settings: Settings,
    onBack: () -> Unit,
    onGoToPage: () -> Unit,
    onColorModeChange: (PageColorMode) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
) {
    var colorMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }

    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_back))
            }
        },
        actions = {
            IconButton(onClick = onGoToPage) {
                Icon(Icons.Filled.FormatListNumbered, stringResource(R.string.reader_go_to_page))
            }
            Box {
                IconButton(onClick = { colorMenuOpen = true }) {
                    Icon(Icons.Filled.Contrast, stringResource(R.string.reader_page_colors))
                }
                DropdownMenu(expanded = colorMenuOpen, onDismissRequest = { colorMenuOpen = false }) {
                    PageColorMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(stringResource(mode.label())) },
                            leadingIcon = { RadioButton(selected = settings.pageColorMode == mode, onClick = null) },
                            onClick = {
                                onColorModeChange(mode)
                                colorMenuOpen = false
                            },
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { moreMenuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.reader_more))
                }
                DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reader_keep_screen_on)) },
                        leadingIcon = { Checkbox(checked = settings.keepScreenOn, onCheckedChange = null) },
                        onClick = { onKeepScreenOnChange(!settings.keepScreenOn) },
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        ),
    )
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

private fun PageColorMode.label(): Int = when (this) {
    PageColorMode.NORMAL -> R.string.reader_color_normal
    PageColorMode.NIGHT -> R.string.reader_color_night
    PageColorMode.SEPIA -> R.string.reader_color_sepia
}

private fun OpenResult.Reason.message(): Int = when (this) {
    OpenResult.Reason.UNREADABLE -> R.string.reader_error_unreadable
    OpenResult.Reason.INVALID -> R.string.reader_error_invalid
    OpenResult.Reason.EMPTY -> R.string.reader_error_empty
}

private const val FAST_SCROLL_MIN_PAGES = 3
private val TOOLBAR_HEIGHT = 64.dp
