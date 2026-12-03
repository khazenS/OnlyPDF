package io.github.khazens.onlypdf

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.khazens.onlypdf.core.data.Settings
import io.github.khazens.onlypdf.feature.library.LibraryRoute
import io.github.khazens.onlypdf.feature.library.LibraryViewModel
import io.github.khazens.onlypdf.feature.reader.ReaderRoute
import io.github.khazens.onlypdf.feature.reader.ReaderViewModel
import io.github.khazens.onlypdf.ui.OnlyPdfTheme
import io.github.khazens.onlypdf.ui.isDark

class MainActivity : ComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A restored activity already knows its document; don't open the intent twice.
        if (savedInstanceState == null) handleIntent(intent)

        val container = (application as OnlyPdfApplication).container
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(Settings())
            val dark = settings.theme.isDark()
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            OnlyPdfTheme(dark) {
                OnlyPdfApp(container, mainViewModel, onExit = ::finish)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val uri = intent?.data
        if (intent?.action != Intent.ACTION_VIEW || uri == null) return
        val canReopen = contentResolver.tryPersistPermission(uri)
        mainViewModel.open(OpenDocument(uri, canReopen, external = true))
    }
}

@Composable
private fun OnlyPdfApp(container: AppContainer, mainViewModel: MainViewModel, onExit: () -> Unit) {
    val open = mainViewModel.openDocument
    if (open == null) {
        val context = LocalContext.current
        LibraryRoute(
            viewModel = viewModel { LibraryViewModel(container.recentDocuments, container.settings) },
            onFilePicked = { uri: Uri ->
                val canReopen = context.contentResolver.tryPersistPermission(uri)
                mainViewModel.open(OpenDocument(uri, canReopen, external = false))
            },
            onOpenRecent = { recent ->
                mainViewModel.open(OpenDocument(Uri.parse(recent.uri), recent.canReopen, external = false))
            },
        )
    } else {
        CompositionLocalProvider(LocalViewModelStoreOwner provides mainViewModel.readerOwner) {
            val readerViewModel = viewModel(key = open.uri.toString()) {
                ReaderViewModel(
                    uri = open.uri,
                    canReopen = open.canReopen,
                    source = container.documentSource,
                    recents = container.recentDocuments,
                    settingsRepository = container.settings,
                    bookmarksRepository = container.bookmarks,
                    appScope = container.appScope,
                )
            }
            // Documents sent by another app go back to that app, like other viewers do.
            ReaderRoute(readerViewModel, onBack = { if (open.external) onExit() else mainViewModel.close() })
        }
    }
}
