package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.data.MediaItemEntity
import com.example.core.media.EditExportRequest
import com.example.core.media.EditExportState
import com.example.core.model.StudioFormatters
import com.example.core.model.VideoCodecType
import com.example.core.storage.StorageManager
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioCard
import com.example.ui.components.StudioTopBar
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson
import java.io.File

@Composable
fun EditorScreen(
    sourceItem: MediaItemEntity?,
    allVideoItems: List<MediaItemEntity>,
    storageManager: StorageManager,
    exportState: EditExportState,
    onExport: (MediaItemEntity, EditExportRequest, String) -> Unit,
    onCancel: () -> Unit,
    onResetState: () -> Unit,
    onBack: () -> Unit,
) {
    if (sourceItem == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            StudioTopBar(title = "Video Editor", onBack = onBack)
            Text("Select a video clip from the Media Library to edit.", modifier = Modifier.padding(StudioSpacing.lg))
        }
        return
    }

    val totalMs = sourceItem.durationMs.coerceAtLeast(1000L)
    var trimRange by remember(sourceItem.id) { mutableStateOf(0f..1f) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var targetHeight by remember { mutableIntStateOf(0) } // 0 = original
    var targetFps by remember { mutableIntStateOf(0) } // 0 = original
    var speed by remember { mutableFloatStateOf(1.0f) }
    var removeAudio by remember { mutableStateOf(false) }
    var extractAudioOnly by remember { mutableStateOf(false) }
    var codec by remember { mutableStateOf(VideoCodecType.H264) }
    var overlayText by remember { mutableStateOf("") }
    var outputName by remember(sourceItem.id) { mutableStateOf("${sourceItem.title}_edit") }
    var mergeClip by remember { mutableStateOf<MediaItemEntity?>(null) }

    val startMs = (trimRange.start * totalMs).toLong()
    val endMs = (trimRange.endInclusive * totalMs).toLong()

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Video Studio Editor",
            subtitle = "Media3 Transformer • Non-destructive export",
            onBack = {
                onResetState()
                onBack()
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = FocusTeal.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, FocusTeal.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Original preserved safely: ${sourceItem.title} (${StudioFormatters.formatDuration(sourceItem.durationMs)})",
                    style = MaterialTheme.typography.bodySmall,
                    color = FocusTeal,
                    modifier = Modifier.padding(12.dp),
                )
            }

            OutlinedTextField(
                value = outputName,
                onValueChange = { outputName = it },
                label = { Text("Export Output Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Trim
            StudioCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Trim Range", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${StudioFormatters.formatDuration(startMs)} → ${StudioFormatters.formatDuration(endMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = FocusTeal,
                    )
                }
                RangeSlider(
                    value = trimRange,
                    onValueChange = { trimRange = it },
                    valueRange = 0f..1f,
                )
            }

            // Rotation & Resolution
            StudioCard {
                Text("Transform & Resize", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("Rotate", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0f, 90f, 180f, 270f).forEach { deg ->
                        FilterChip(
                            selected = rotation == deg,
                            onClick = { rotation = deg },
                            label = { Text("${deg.toInt()}°") },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Output Resolution", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0 to "Original", 1080 to "1080p", 720 to "720p", 480 to "480p").forEach { (h, lbl) ->
                        FilterChip(
                            selected = targetHeight == h,
                            enabled = !extractAudioOnly,
                            onClick = { targetHeight = h },
                            label = { Text(lbl) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Frame Rate Conversion", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Original", 60 to "60 FPS", 30 to "30 FPS", 24 to "24 FPS").forEach { (fps, lbl) ->
                        FilterChip(
                            selected = targetFps == fps,
                            enabled = !extractAudioOnly,
                            onClick = { targetFps = fps },
                            label = { Text(lbl) },
                        )
                    }
                }
            }

            // Speed & Codec
            StudioCard {
                Text("Speed & Compression Codec", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(0.5f, 1.0f, 1.5f, 2.0f).forEach { sp ->
                        FilterChip(
                            selected = speed == sp,
                            onClick = { speed = sp },
                            label = { Text("${sp}x") },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoCodecType.entries.forEach { c ->
                        FilterChip(
                            selected = codec == c,
                            enabled = !extractAudioOnly,
                            onClick = { codec = c },
                            label = { Text(c.label) },
                        )
                    }
                }
            }

            // Audio & Text Annotation Overlay
            StudioCard {
                Text("Audio & Annotation Overlay", style = MaterialTheme.typography.titleMedium)
                SettingSwitchRow(
                    title = "Remove Audio Track",
                    subtitle = "Export video silently",
                    checked = removeAudio,
                    onCheckedChange = {
                        removeAudio = it
                        if (it) extractAudioOnly = false
                    },
                )
                SettingSwitchRow(
                    title = "Extract Audio Only (M4A)",
                    subtitle = "Saves AAC audio track without video",
                    checked = extractAudioOnly,
                    onCheckedChange = {
                        extractAudioOnly = it
                        if (it) removeAudio = false
                    },
                )
                OutlinedTextField(
                    value = overlayText,
                    onValueChange = { overlayText = it },
                    label = { Text("Text Annotation / Title Overlay") },
                    placeholder = { Text("Optional caption burned into video") },
                    enabled = !extractAudioOnly,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            }

            // Optional Merge Second Clip
            val mergeCandidates = allVideoItems.filter { it.id != sourceItem.id && it.mimeType.startsWith("video/") }
            if (mergeCandidates.isNotEmpty() && !extractAudioOnly) {
                StudioCard {
                    Text("Merge With Next Clip (Optional)", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = mergeClip == null,
                            onClick = { mergeClip = null },
                            label = { Text("None") },
                        )
                        mergeCandidates.take(6).forEach { cand ->
                            FilterChip(
                                selected = mergeClip?.id == cand.id,
                                onClick = { mergeClip = cand },
                                label = { Text(cand.title.take(16)) },
                            )
                        }
                    }
                }
            }

            // Export Progress / Status
            when (exportState) {
                is EditExportState.Running -> {
                    StudioCard {
                        Text(exportState.statusText, style = MaterialTheme.typography.titleSmall, color = FocusTeal)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { exportState.progressPercent / 100f },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                            color = FocusTeal,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Cancel, contentDescription = null)
                            Text("  Cancel Export")
                        }
                    }
                }
                is EditExportState.Success -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = FocusTeal.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, FocusTeal.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = FocusTeal)
                            Column {
                                Text("Export Verified & Saved", style = MaterialTheme.typography.titleSmall, color = FocusTeal)
                                Text(
                                    "${exportState.outputFile.name} • ${StudioFormatters.formatDuration(exportState.durationMs)} • ${StudioFormatters.formatBytes(exportState.sizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
                is EditExportState.Error -> {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = TallyCrimson.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, TallyCrimson.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Export failed: ${exportState.message}", color = TallyCrimson, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(14.dp))
                    }
                }
                EditExportState.Cancelled -> {
                    Text("Export cancelled. Original recording untouched.", color = SignalAmber, style = MaterialTheme.typography.bodySmall)
                }
                EditExportState.Idle -> Unit
            }

            if (exportState !is EditExportState.Running) {
                StudioActionButton(
                    text = if (extractAudioOnly) "Export Audio (M4A)" else "Export Edited Video",
                    icon = Icons.Default.MovieFilter,
                    containerColor = FocusTeal,
                    contentColor = MaterialTheme.colorScheme.background,
                    onClick = {
                        val ext = if (extractAudioOnly) "m4a" else "mp4"
                        val outFile = storageManager.createExportFile(outputName.ifBlank { "export" }, ext)
                        onExport(
                            sourceItem,
                            EditExportRequest(
                                sourceFile = File(sourceItem.filePath),
                                outputFile = outFile,
                                trimStartMs = startMs,
                                trimEndMs = endMs,
                                rotationDegrees = rotation,
                                targetHeight = targetHeight,
                                targetFps = targetFps,
                                playbackSpeed = speed,
                                removeAudio = removeAudio,
                                extractAudioOnly = extractAudioOnly,
                                targetCodec = codec,
                                overlayText = overlayText,
                                mergeSecondFile = mergeClip?.let { File(it.filePath) },
                            ),
                            outputName.ifBlank { "${sourceItem.title}_edit" },
                        )
                    },
                    modifier = Modifier.fillMaxWidth().testTag("editor_export_btn"),
                )
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}
