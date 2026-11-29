package org.vpinball.app.ui.screens.archive

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.vpinball.app.R
import org.vpinball.app.archive.ArchiveBrowserViewModel
import org.vpinball.app.archive.ArchiveOrg
import org.vpinball.app.archive.ArchiveRow
import org.vpinball.app.archive.DownloadUiState

@Composable
fun ArchiveBrowserScreen(viewModel: ArchiveBrowserViewModel, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    BackHandler(enabled = ui.collectionId != null) {
        if (ui.folder.isEmpty()) viewModel.backToCollections() else viewModel.goUp()
    }

    val previewNames: Set<String> = remember(context) {
        runCatching { context.assets.list(ArchiveOrg.PREVIEWS_ASSET_DIR)?.toSet() }.getOrNull() ?: emptySet()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val atRoot = ui.collectionId == null
                    TextButton(onClick = { if (atRoot) onDismiss() else if (ui.folder.isEmpty()) viewModel.backToCollections() else viewModel.goUp() }) {
                        Text(if (atRoot) "Close" else if (ui.folder.isEmpty()) "Collections" else "Up")
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text =
                            ui.collectionId
                                ?.let { id -> ArchiveOrg.COLLECTIONS.firstOrNull { it.id == id }?.label ?: "Archive.org" }
                                ?: "Download Tables",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (ui.collectionId != null) {
                        TextButton(onClick = { viewModel.refresh(context) }) { Text("Refresh") }
                    }
                }

                if (ui.collectionId != null) {
                    TextField(
                        value = ui.query,
                        onValueChange = { viewModel.setQuery(it) },
                        placeholder = { Text("Search this collection") },
                        leadingIcon = {
                            Icon(painterResource(R.drawable.img_sf_magnifyingglass), contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        colors =
                            TextFieldDefaults.colors(
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
        },
    ) { contentPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
            when {
                ui.collectionId == null -> CollectionsList(onOpen = { viewModel.openCollection(context, it) })
                ui.loading -> Column(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearProgressIndicator(modifier = Modifier.width(240.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Loading the listing from archive.org...", style = MaterialTheme.typography.bodyMedium)
                }
                ui.error != null -> Column(modifier = Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Could not load the listing: ${ui.error}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { viewModel.refresh(context) }) { Text("Try again") }
                }
                ui.rows.isEmpty() -> Text(
                    "Nothing here.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(24.dp),
                )
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(ui.rows, key = { it.entry?.path ?: "dir:${it.folderPath}" }) { row ->
                        if (row.entry == null) FolderRow(row, onOpen = { viewModel.openFolder(it) }) else FileRow(row, previewNames, onDownload = { viewModel.download(context, it) })
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun CollectionsList(onOpen: (String) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
        items(ArchiveOrg.COLLECTIONS) { collection ->
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { onOpen(collection.id) }
                        .padding(16.dp),
            ) {
                Text(collection.label, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(collection.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FolderRow(row: ArchiveRow, onOpen: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onOpen(row.folderPath) }.padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(row.folderName, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("${row.count}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Icon(painterResource(R.drawable.img_sf_chevron_right), contentDescription = null, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun FileRow(row: ArchiveRow, previewNames: Set<String>, onDownload: (ArchiveOrg.Entry) -> Unit) {
    val entry = row.entry ?: return
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryThumbnail(entry, previewNames)

        Column(modifier = Modifier.weight(1f)) {
            Text(entry.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            val tag = if (entry.kind == ArchiveOrg.Kind.ROM) "ROM" else "Table"
            Text(
                text = "$tag · ${ArchiveOrg.formatBytes(entry.sizeBytes)}" + if (row.installed && row.download !is DownloadUiState.Running) " · in library" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when (val state = row.download) {
            DownloadUiState.Idle ->
                if (row.installed) {
                    Text("Installed", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                } else {
                    Button(onClick = { onDownload(entry) }) { Text("Download") }
                }
            is DownloadUiState.Queued -> Text("Queued #${state.position}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            is DownloadUiState.Running ->
                Column(Modifier.width(140.dp)) {
                    LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    Text("${state.percent}% ${state.status}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            DownloadUiState.Done -> Text("Added", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            is DownloadUiState.Failed ->
                OutlinedButton(onClick = { onDownload(entry) }) { Text("Retry") }
        }
    }
}

@Composable
private fun EntryThumbnail(entry: ArchiveOrg.Entry, previewNames: Set<String>) {
    val context = LocalContext.current
    val key = remember(entry) { ArchiveOrg.previewKey(entry) }
    val has = previewNames.contains(key)
    var bitmap by remember(key) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(key, has) {
        if (has && bitmap == null) {
            bitmap =
                withContext(Dispatchers.IO) {
                    runCatching { BitmapFactory.decodeStream(context.assets.open("${ArchiveOrg.PREVIEWS_ASSET_DIR}/$key")) }
                        .getOrNull()
                        ?.asImageBitmap()
                }
        }
    }

    Box(modifier = Modifier.size(width = 96.dp, height = 56.dp).clip(RoundedCornerShape(8.dp))) {
        val bmp = bitmap
        if (bmp != null) {
            Image(bitmap = bmp, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Image(painterResource(R.drawable.img_table_placeholder), contentDescription = null, modifier = Modifier.fillMaxSize())
        }
    }
}
