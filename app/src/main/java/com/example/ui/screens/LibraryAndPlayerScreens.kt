package com.example.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.R
import com.example.core.data.MediaCollectionEntity
import com.example.core.data.MediaItemEntity
import com.example.core.model.StudioFormatters
import com.example.ui.components.ConfirmDialog
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.StudioTopBar
import com.example.ui.components.TelemetryCard
import com.example.ui.components.shareFileViaProvider
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson
import java.io.File

private enum class LibrarySort(val label: String) {
    NEWEST("Newest"),
    NAME("Name"),
    SIZE("Size"),
    DURATION("Duration"),
}

@Composable
fun LibraryScreen(
    mediaItems: List<MediaItemEntity>,
    collections: List<MediaCollectionEntity>,
    onPlay: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onRename: (Long, String) -> Unit,
    onToggleFavorite: (MediaItemEntity) -> Unit,
    onMoveToFolder: (Long, String) -> Unit,
    onCreateCollection: (String) -> Unit,
    onExport: (MediaItemEntity) -> Unit,
    onDelete: (MediaItemEntity, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var isGrid by remember { mutableStateOf(true) }
    var selectedFilter by remember { mutableStateOf("All") }
    var sortMode by remember { mutableStateOf(LibrarySort.NEWEST) }
    val selectedIds = remember { mutableStateListOf<Long>() }

    var renameTarget by remember { mutableStateOf<MediaItemEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MediaItemEntity?>(null) }
    var moveTarget by remember { mutableStateOf<MediaItemEntity?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var infoTarget by remember { mutableStateOf<MediaItemEntity?>(null) }

    val dupSignatures = remember(mediaItems) {
        mediaItems
            .filter { it.sizeBytes > 0 && it.durationMs > 0 }
            .groupBy { "${it.sizeBytes}_${it.durationMs / 1000L}" }
            .filter { it.value.size > 1 }
            .keys
    }

    val filtered = remember(mediaItems, search, selectedFilter, sortMode) {
        mediaItems
            .filter { item ->
                val matchesSearch = search.isBlank() || item.title.contains(search, ignoreCase = true)
                val matchesFilter = when (selectedFilter) {
                    "All" -> true
                    "Favorites" -> item.isFavorite
                    "Screen", "Camera", "Audio", "Export", "Screenshot" -> item.captureMode.equals(selectedFilter, ignoreCase = true)
                    else -> item.folderName.equals(selectedFilter, ignoreCase = true)
                }
                matchesSearch && matchesFilter
            }
            .let { list ->
                when (sortMode) {
                    LibrarySort.NEWEST -> list.sortedByDescending { it.createdAtMs }
                    LibrarySort.NAME -> list.sortedBy { it.title.lowercase() }
                    LibrarySort.SIZE -> list.sortedByDescending { it.sizeBytes }
                    LibrarySort.DURATION -> list.sortedByDescending { it.durationMs }
                }
            }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Media Library",
            subtitle = "${filtered.size} clip(s) • Safe private vault",
            trailing = {
                IconButton(onClick = { showNewFolderDialog = true }) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "New collection")
                }
                IconButton(
                    onClick = { isGrid = !isGrid },
                    modifier = Modifier.testTag("library_toggle_view"),
                ) {
                    Icon(
                        if (isGrid) Icons.Default.ViewList else Icons.Default.GridView,
                        contentDescription = "Toggle grid or list view",
                    )
                }
            },
        )

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Search recordings...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = StudioSpacing.lg)
                .testTag("library_search_input"),
        )

        Spacer(Modifier.height(8.dp))

        // Filter & Sort Chips
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val filters = listOf("All", "Favorites", "Screen", "Camera", "Audio", "Export", "Screenshot") +
                collections.map { it.name }
            filters.distinct().forEach { f ->
                FilterChip(
                    selected = selectedFilter == f,
                    onClick = { selectedFilter = f },
                    label = { Text(f) },
                )
            }
        }
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibrarySort.entries.forEach { s ->
                FilterChip(
                    selected = sortMode == s,
                    onClick = { sortMode = s },
                    label = { Text("Sort: ${s.label}") },
                )
            }
        }

        if (selectedIds.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = StudioSpacing.lg, vertical = 6.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${selectedIds.size} selected", style = MaterialTheme.typography.titleSmall, color = FocusTeal)
                    Row {
                        TextButton(onClick = {
                            val items = mediaItems.filter { it.id in selectedIds }
                            items.forEach { onExport(it) }
                            selectedIds.clear()
                        }) { Text("Export All") }
                        TextButton(onClick = { selectedIds.clear() }) { Text("Clear") }
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(StudioSpacing.xl), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(
                        painter = painterResource(id = R.drawable.img_empty_vault),
                        contentDescription = "No recordings found",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(160.dp).clip(MaterialTheme.shapes.large),
                    )
                    Text("No Recordings Found", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Capture a screen, camera, or audio session, or clear your search filter.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (isGrid) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                contentPadding = PaddingValues(StudioSpacing.lg),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(filtered, key = { it.id }) { item ->
                    val isDup = "${item.sizeBytes}_${item.durationMs / 1000L}" in dupSignatures
                    MediaGridCard(
                        item = item,
                        isDuplicate = isDup,
                        selected = item.id in selectedIds,
                        onToggleSelect = {
                            if (item.id in selectedIds) selectedIds.remove(item.id) else selectedIds.add(item.id)
                        },
                        onPlay = { onPlay(item.id) },
                        onEdit = { onEdit(item.id) },
                        onFavorite = { onToggleFavorite(item) },
                        onRename = {
                            renameTarget = item
                            renameText = item.title
                        },
                        onMoveFolder = { moveTarget = item },
                        onInfo = { infoTarget = item },
                        onExport = { onExport(item) },
                        onShare = { shareFileViaProvider(context, File(item.filePath), item.mimeType, "Share ${item.title}") },
                        onDelete = { deleteTarget = item },
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(StudioSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(filtered, key = { it.id }) { item ->
                    val isDup = "${item.sizeBytes}_${item.durationMs / 1000L}" in dupSignatures
                    MediaListRow(
                        item = item,
                        isDuplicate = isDup,
                        onPlay = { onPlay(item.id) },
                        onEdit = { onEdit(item.id) },
                        onFavorite = { onToggleFavorite(item) },
                        onRename = {
                            renameTarget = item
                            renameText = item.title
                        },
                        onMoveFolder = { moveTarget = item },
                        onInfo = { infoTarget = item },
                        onExport = { onExport(item) },
                        onShare = { shareFileViaProvider(context, File(item.filePath), item.mimeType, "Share ${item.title}") },
                        onDelete = { deleteTarget = item },
                    )
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Recording") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Title") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(target.id, renameText)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = "Delete '${target.title}'?",
            body = "This removes the database entry and deletes only this specific file (${StudioFormatters.formatBytes(target.sizeBytes)}) inside Capture Studio private storage. Any previously exported Gallery copy stays intact.",
            confirmText = "Delete File",
            isDestructive = true,
            onConfirm = {
                onDelete(target, true)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("New Collection") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Collection Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onCreateCollection(newFolderName)
                    newFolderName = ""
                    showNewFolderDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            },
        )
    }

    infoTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { infoTarget = null },
            title = { Text(item.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Mode: ${item.captureMode}", style = MaterialTheme.typography.bodySmall)
                    Text("Folder: ${item.folderName}", style = MaterialTheme.typography.bodySmall)
                    Text("Duration: ${StudioFormatters.formatDuration(item.durationMs)}", style = MaterialTheme.typography.bodySmall)
                    Text("Resolution: ${if (item.width > 0) "${item.width}×${item.height}" else "Audio / Image"}", style = MaterialTheme.typography.bodySmall)
                    Text("Codec: ${item.codec} • Audio: ${if (item.hasAudio) "Yes" else "No"}", style = MaterialTheme.typography.bodySmall)
                    Text("Size: ${StudioFormatters.formatBytes(item.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                    Text("Integrity: ${if (item.isValidated) "Verified playable" else "Unchecked"}", style = MaterialTheme.typography.bodySmall)
                    Text("Exported: ${if (item.exportedUri != null) "Yes (MediaStore)" else "Private only"}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { infoTarget = null }) { Text("Close") }
            },
        )
    }

    moveTarget?.let { item ->
        val folderOptions = (listOf("Default", "Screen", "Camera", "Audio", "Exports", "Recovered") + collections.map { it.name }).distinct()
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text("Move '${item.title}'") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    folderOptions.forEach { folder ->
                        FilterChip(
                            selected = item.folderName.equals(folder, ignoreCase = true),
                            onClick = {
                                onMoveToFolder(item.id, folder)
                                moveTarget = null
                            },
                            label = { Text(folder) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { moveTarget = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun MediaGridCard(
    item: MediaItemEntity,
    isDuplicate: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onFavorite: () -> Unit,
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    onInfo: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) FocusTeal else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable { onPlay() },
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(106.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (!item.thumbnailPath.isNullOrBlank() && File(item.thumbnailPath).exists()) {
                    AsyncImage(
                        model = File(item.thumbnailPath),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        if (item.captureMode == "AUDIO") Icons.Default.GraphicEq else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = FocusTeal,
                        modifier = Modifier.size(34.dp),
                    )
                }
                IconButton(
                    onClick = onFavorite,
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Icon(
                        if (item.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (item.isFavorite) TallyCrimson else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (item.durationMs > 0) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                    ) {
                        Text(
                            StudioFormatters.formatDuration(item.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                if (isDuplicate) {
                    StatusPill(
                        text = "DUP",
                        tint = SignalAmber,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${item.codec} • ${StudioFormatters.formatBytes(item.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More actions", modifier = Modifier.size(18.dp))
                    }
                    MediaOverflowMenu(
                        expanded = menuOpen,
                        isVideo = item.mimeType.startsWith("video/"),
                        onDismiss = { menuOpen = false },
                        onSelect = { onToggleSelect(); menuOpen = false },
                        onEdit = { onEdit(); menuOpen = false },
                        onRename = { onRename(); menuOpen = false },
                        onMoveFolder = { onMoveFolder(); menuOpen = false },
                        onInfo = { onInfo(); menuOpen = false },
                        onExport = { onExport(); menuOpen = false },
                        onShare = { onShare(); menuOpen = false },
                        onDelete = { onDelete(); menuOpen = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaListRow(
    item: MediaItemEntity,
    isDuplicate: Boolean,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onFavorite: () -> Unit,
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    onInfo: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable { onPlay() },
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = 88.dp, height = 56.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (!item.thumbnailPath.isNullOrBlank() && File(item.thumbnailPath).exists()) {
                    AsyncImage(
                        model = File(item.thumbnailPath),
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        if (item.captureMode == "AUDIO") Icons.Default.GraphicEq else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = FocusTeal,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${StudioFormatters.formatDuration(item.durationMs)} • ${StudioFormatters.formatBytes(item.sizeBytes)} • ${item.codec}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isDuplicate) StatusPill("POSSIBLE DUPLICATE", SignalAmber, modifier = Modifier.padding(top = 4.dp))
            }
            IconButton(onClick = onFavorite) {
                Icon(
                    if (item.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (item.isFavorite) TallyCrimson else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                }
                MediaOverflowMenu(
                    expanded = menuOpen,
                    isVideo = item.mimeType.startsWith("video/"),
                    onDismiss = { menuOpen = false },
                    onSelect = { menuOpen = false },
                    onEdit = { onEdit(); menuOpen = false },
                    onRename = { onRename(); menuOpen = false },
                    onMoveFolder = { onMoveFolder(); menuOpen = false },
                    onInfo = { onInfo(); menuOpen = false },
                    onExport = { onExport(); menuOpen = false },
                    onShare = { onShare(); menuOpen = false },
                    onDelete = { onDelete(); menuOpen = false },
                )
            }
        }
    }
}

@Composable
private fun MediaOverflowMenu(
    expanded: Boolean,
    isVideo: Boolean,
    onDismiss: () -> Unit,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onMoveFolder: () -> Unit,
    onInfo: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (isVideo) {
            DropdownMenuItem(text = { Text("Edit / Export") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = onEdit)
        }
        DropdownMenuItem(text = { Text("Select") }, leadingIcon = { Icon(Icons.Default.CheckCircle, null) }, onClick = onSelect)
        DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = onRename)
        DropdownMenuItem(text = { Text("Move to Folder") }, leadingIcon = { Icon(Icons.Default.CreateNewFolder, null) }, onClick = onMoveFolder)
        DropdownMenuItem(text = { Text("Export to Gallery") }, leadingIcon = { Icon(Icons.Default.SaveAlt, null) }, onClick = onExport)
        DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Default.Share, null) }, onClick = onShare)
        DropdownMenuItem(text = { Text("Details") }, leadingIcon = { Icon(Icons.Default.Info, null) }, onClick = onInfo)
        DropdownMenuItem(text = { Text("Delete", color = TallyCrimson) }, leadingIcon = { Icon(Icons.Default.Delete, null, tint = TallyCrimson) }, onClick = onDelete)
    }
}

@Composable
fun PlayerScreen(
    item: MediaItemEntity?,
    onEdit: (Long) -> Unit,
    onExport: (MediaItemEntity) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    if (item == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            StudioTopBar(title = "Player", onBack = onBack)
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Media item unavailable.")
            }
        }
        return
    }

    var speed by remember { mutableFloatStateOf(1.0f) }
    var volume by remember { mutableFloatStateOf(1.0f) }
    var brightness by remember { mutableFloatStateOf(0.8f) }
    var fullscreen by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }

    val exoPlayer = remember(item.filePath) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(item.filePath))))
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    playerError = "Playback error: ${error.localizedMessage ?: "corrupted or unsupported media"}"
                }
            })
            prepare()
            playWhenReady = true
        }
    }

    LaunchedEffect(speed) { exoPlayer.setPlaybackSpeed(speed) }
    LaunchedEffect(volume) { exoPlayer.volume = volume }
    LaunchedEffect(brightness) {
        val act = context as? Activity ?: return@LaunchedEffect
        val lp = act.window.attributes
        lp.screenBrightness = brightness.coerceIn(0.05f, 1f)
        act.window.attributes = lp
    }

    DisposableEffect(Unit) {
        onDispose {
            exoPlayer.release()
            val act = context as? Activity
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            act?.window?.attributes?.let { lp ->
                lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                act.window.attributes = lp
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (!fullscreen) {
            StudioTopBar(
                title = item.title,
                subtitle = "${item.codec} • ${StudioFormatters.formatDuration(item.durationMs)}",
                onBack = onBack,
                trailing = {
                    IconButton(onClick = {
                        val act = context as? Activity ?: return@IconButton
                        act.requestedOrientation = if (act.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        }
                    }) {
                        Icon(Icons.Default.ScreenRotation, contentDescription = "Rotate player", tint = Color.White)
                    }
                    IconButton(onClick = { fullscreen = true }) {
                        Icon(Icons.Default.Fullscreen, contentDescription = "Enter fullscreen", tint = Color.White)
                    }
                },
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (playerError != null) {
                Surface(color = TallyCrimson.copy(alpha = 0.2f), shape = MaterialTheme.shapes.large, modifier = Modifier.padding(24.dp)) {
                    Text(playerError!!, color = TallyCrimson, modifier = Modifier.padding(16.dp))
                }
            } else {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = true
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (fullscreen) {
                IconButton(
                    onClick = { fullscreen = false },
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                ) {
                    Icon(Icons.Default.FullscreenExit, contentDescription = "Exit fullscreen", tint = Color.White)
                }
            }
        }

        if (!fullscreen) {
            Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(StudioSpacing.lg), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Step", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(-1000L to "-1s", -100L to "-100ms", 100L to "+100ms", 1000L to "+1s").forEach { (delta, lbl) ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    exoPlayer.pause()
                                    exoPlayer.seekTo((exoPlayer.currentPosition + delta).coerceIn(0L, exoPlayer.duration.coerceAtLeast(0L)))
                                },
                                label = { Text(lbl) },
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Speed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                            FilterChip(
                                selected = speed == sp,
                                onClick = { speed = sp },
                                label = { Text("${sp}x") },
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Default.VolumeUp, contentDescription = "Volume", modifier = Modifier.size(18.dp), tint = FocusTeal)
                        Slider(value = volume, onValueChange = { volume = it }, modifier = Modifier.weight(1f))
                        Icon(Icons.Default.Brightness6, contentDescription = "Brightness", modifier = Modifier.size(18.dp), tint = SignalAmber)
                        Slider(value = brightness, onValueChange = { brightness = it }, valueRange = 0.05f..1f, modifier = Modifier.weight(1f))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        TelemetryCard("Resolution", if (item.width > 0) "${item.width}×${item.height}" else "Audio", modifier = Modifier.weight(1f))
                        TelemetryCard("Size", StudioFormatters.formatBytes(item.sizeBytes), modifier = Modifier.weight(1f))
                        TelemetryCard("Audio", if (item.hasAudio) "AAC" else "None", modifier = Modifier.weight(1f))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (item.mimeType.startsWith("video/")) {
                            OutlinedButton(onClick = { onEdit(item.id) }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Edit, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Edit")
                            }
                        }
                        OutlinedButton(onClick = { onExport(item) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.SaveAlt, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export")
                        }
                        OutlinedButton(
                            onClick = { shareFileViaProvider(context, File(item.filePath), item.mimeType, "Share ${item.title}") },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Share, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share")
                        }
                    }
                }
            }
        }
    }
}
