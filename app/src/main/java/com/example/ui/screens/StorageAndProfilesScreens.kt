package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.data.StudioSettings
import com.example.core.media.DeviceCapabilityInspector
import com.example.core.model.EncoderCapability
import com.example.core.model.RecordingProfileId
import com.example.core.model.StorageMode
import com.example.core.model.StorageStats
import com.example.core.model.StudioFormatters
import com.example.core.model.VideoConfig
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioCard
import com.example.ui.components.StudioTopBar
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson

@Composable
fun StorageScreen(
    settings: StudioSettings,
    stats: StorageStats,
    onRefresh: () -> Unit,
    onUpdateStorageMode: (StorageMode) -> Unit,
    onUpdateSegmentDuration: (Int) -> Unit,
    onUpdateSafetyThreshold: (Int) -> Unit,
    onCleanTemp: () -> Unit,
    onBack: () -> Unit,
) {
    LaunchedEffect(Unit) { onRefresh() }
    val usedFrac = if (stats.totalBytes > 0L) {
        ((stats.totalBytes - stats.freeBytes).toFloat() / stats.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Storage Manager",
            subtitle = "Durable private vault & MediaStore export",
            onBack = onBack,
            trailing = {
                OutlinedButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh storage")
                }
            },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StudioCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Device Storage", style = MaterialTheme.typography.titleMedium)
                    Text("${StudioFormatters.formatBytes(stats.freeBytes)} free", style = MaterialTheme.typography.labelMedium, color = FocusTeal)
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { usedFrac },
                    color = if (usedFrac > 0.88f) TallyCrimson else FocusTeal,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    TelemetryCard("Recordings", StudioFormatters.formatBytes(stats.appPrivateRecordingsBytes), modifier = Modifier.weight(1f))
                    TelemetryCard("Exports", StudioFormatters.formatBytes(stats.exportsBytes), modifier = Modifier.weight(1f))
                    TelemetryCard("Shots", StudioFormatters.formatBytes(stats.screenshotsBytes), modifier = Modifier.weight(1f))
                }
            }

            StudioCard {
                Text("Storage Mode", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StorageMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.storageMode == mode,
                            onClick = { onUpdateStorageMode(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (settings.storageMode == StorageMode.PRIVATE) {
                        "Private mode stores files safely inside durable app-private storage (hidden from Gallery). Note: uninstalling Capture Studio removes private recordings unless exported first."
                    } else {
                        "Public mode automatically exports a verified copy to Movies/CaptureStudio via Android MediaStore while keeping originals safe."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            StudioCard {
                Text("Segmented Reliability & Safety Reserve", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("Segment Duration", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(60 to "1m", 180 to "3m", 300 to "5m", 600 to "10m").forEach { (sec, lbl) ->
                        FilterChip(
                            selected = settings.segmentDurationSec == sec,
                            onClick = { onUpdateSegmentDuration(sec) },
                            label = { Text(lbl) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Minimum Free-Space Safety Stop", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(256, 512, 1024, 2048).forEach { mb ->
                        FilterChip(
                            selected = settings.minFreeSpaceMb == mb,
                            onClick = { onUpdateSafetyThreshold(mb) },
                            label = { Text(if (mb >= 1024) "${mb / 1024} GB" else "$mb MB") },
                        )
                    }
                }
            }

            StudioCard {
                Text("Storage Analytics & Cleanup", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("• Indexed recordings: ${stats.recordingCount}", style = MaterialTheme.typography.bodySmall)
                Text("• Unindexed orphan files: ${stats.orphanFilesCount} (${StudioFormatters.formatBytes(stats.orphanFilesBytes)})", style = MaterialTheme.typography.bodySmall, color = if (stats.orphanFilesCount > 0) SignalAmber else MaterialTheme.colorScheme.onSurfaceVariant)
                Text("• Possible duplicate groups: ${stats.duplicateGroupsCount}", style = MaterialTheme.typography.bodySmall)
                Text("• Temporary export cache: ${StudioFormatters.formatBytes(stats.tempBytes)}", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                StudioActionButton(
                    text = "Clean Temporary Files Only",
                    icon = Icons.Default.CleaningServices,
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                    onClick = onCleanTemp,
                    modifier = Modifier.fillMaxWidth().testTag("storage_clean_temp_btn"),
                )
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
fun ProfilesScreen(
    activeProfile: RecordingProfileId,
    encoders: List<EncoderCapability>,
    onApplyProfile: (RecordingProfileId) -> Unit,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Recording Profiles",
            subtitle = "Validated against device MediaCodecList",
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RecordingProfileId.entries.filter { it != RecordingProfileId.CUSTOM }.forEach { profile ->
                val result = DeviceCapabilityInspector.validateConfig(
                    VideoConfig(
                        width = profile.width,
                        height = profile.height,
                        fps = profile.fps,
                        bitrateBps = profile.videoBitrateMbps * 1_000_000,
                        codec = profile.codec,
                        keyframeIntervalSec = profile.keyframeIntervalSec,
                    ),
                    encoders,
                )
                val isSelected = activeProfile == profile
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) FocusTeal else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().clickable { onApplyProfile(profile) },
                ) {
                    Column(modifier = Modifier.padding(StudioSpacing.lg)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(profile.displayName, style = MaterialTheme.typography.titleLarge)
                                Text(profile.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (isSelected) {
                                StatusPill("ACTIVE", FocusTeal)
                            } else if (result.isSupported && result.issues.isEmpty()) {
                                Icon(Icons.Default.CheckCircle, contentDescription = "Supported", tint = FocusTeal)
                            } else {
                                Icon(Icons.Default.Warning, contentDescription = "Capability note", tint = SignalAmber)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill("${profile.width}×${profile.height}", MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusPill("${profile.fps} FPS", MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusPill("${profile.videoBitrateMbps} Mbps", MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusPill("AAC ${profile.audioBitrateKbps}k", MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (result.issues.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                result.issues.first().message,
                                style = MaterialTheme.typography.labelSmall,
                                color = SignalAmber,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}
