package io.github.khazens.onlypdf.feature.library

import android.content.ActivityNotFoundException
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.khazens.onlypdf.core.data.AppTheme
import io.github.khazens.onlypdf.core.data.RecentDocument
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LibraryRoute(viewModel: LibraryViewModel, onFilePicked: (Uri) -> Unit, onOpenRecent: (RecentDocument) -> Unit) {
    val recents by viewModel.recentDocuments.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val noPickerMessage = stringResource(R.string.library_no_picker)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onFilePicked(uri)
    }

    LibraryScreen(
        recents = recents,
        theme = settings.theme,
        thumbnailFile = viewModel::thumbnailFile,
        onOpenFile = {
            try {
                picker.launch(arrayOf("application/pdf"))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(context, noPickerMessage, Toast.LENGTH_LONG).show()
            }
        },
        onOpenRecent = onOpenRecent,
        onRemove = viewModel::remove,
        onThemeChange = viewModel::setTheme,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    recents: List<RecentDocument>?,
    theme: AppTheme,
    thumbnailFile: (RecentDocument) -> File?,
    onOpenFile: () -> Unit,
    onOpenRecent: (RecentDocument) -> Unit,
    onRemove: (RecentDocument) -> Unit,
    onThemeChange: (AppTheme) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var themeDialogOpen by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_title)) },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, stringResource(R.string.library_more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_theme)) },
                                onClick = {
                                    menuOpen = false
                                    themeDialogOpen = true
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenFile,
                icon = { Icon(Icons.Filled.FileOpen, contentDescription = null) },
                text = { Text(stringResource(R.string.library_open_file)) },
                modifier = Modifier.testTag("open_file"),
            )
        },
    ) { padding ->
        when {
            recents == null -> Unit
            recents.isEmpty() -> EmptyState(Modifier.padding(padding))
            else -> LazyColumn(
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    // Leave room so the last item is not hidden behind the button.
                    bottom = padding.calculateBottomPadding() + 88.dp,
                ),
                modifier = Modifier.testTag("recent_list"),
            ) {
                item {
                    Text(
                        stringResource(R.string.library_recent),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(recents, key = { it.uri }) { document ->
                    RecentItem(
                        document = document,
                        thumbnail = thumbnailFile(document),
                        onClick = { onOpenRecent(document) },
                        onRemove = { onRemove(document) },
                    )
                }
            }
        }
    }

    if (themeDialogOpen) {
        ThemeDialog(
            current = theme,
            onSelect = {
                onThemeChange(it)
                themeDialogOpen = false
            },
            onDismiss = { themeDialogOpen = false },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentItem(document: RecentDocument, thumbnail: File?, onClick: () -> Unit, onRemove: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(document.displayName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(stringResource(R.string.library_page_of, document.lastPage + 1, document.pageCount))
        },
        leadingContent = { Thumbnail(thumbnail, version = document.lastOpenedAt) },
        trailingContent = {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.library_more))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_remove)) },
                        onClick = {
                            menuOpen = false
                            onRemove()
                        },
                    )
                }
            }
        },
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = { menuOpen = true }),
    )
}

@Composable
private fun Thumbnail(file: File?, version: Long) {
    // Reloaded when the entry changes; reading the file date here would touch the disk on every recomposition.
    val image by produceState<ImageBitmap?>(null, file, version) {
        value = withContext(Dispatchers.IO) {
            file?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
        }
    }
    val shape = RoundedCornerShape(4.dp)
    val modifier = Modifier
        .size(width = 48.dp, height = 64.dp)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
    val current = image
    if (current != null) {
        Image(current, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.PictureAsPdf,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp)
            .testTag("empty_state"),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Filled.Description,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(stringResource(R.string.library_empty_title), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.library_empty_message),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ThemeDialog(current: AppTheme, onSelect: (AppTheme) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_theme)) },
        text = {
            Column {
                AppTheme.entries.forEach { theme ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = theme == current, role = Role.RadioButton) { onSelect(theme) }
                            .padding(vertical = 12.dp),
                    ) {
                        RadioButton(selected = theme == current, onClick = null)
                        Text(stringResource(theme.label()), modifier = Modifier.padding(start = 16.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.library_close)) }
        },
    )
}

private fun AppTheme.label(): Int = when (this) {
    AppTheme.SYSTEM -> R.string.library_theme_system
    AppTheme.LIGHT -> R.string.library_theme_light
    AppTheme.DARK -> R.string.library_theme_dark
}
