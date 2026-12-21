package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.core.data.MediaItemEntity
import com.example.core.data.StudioSettings
import com.example.core.model.LiveTelemetry
import com.example.core.model.RecoverableSession
import com.example.core.model.RecordingState
import com.example.core.model.StorageStats
import com.example.core.model.StudioFormatters
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson
import java.io.File

/**
 * Ultra-minimalist home deck for Red T-Rex Recorder.
 * Generous negative space, single iconic crimson shutter button, whisper-thin dividers,
 * and zero visual clutter while preserving every real capture and recovery shortcut.
 */
@Composable
fun HomeScreen(
    settings: StudioSettings,
    telemetry: LiveTelemetry,
    storageStats: StorageStats,
    recentMedia: List<MediaItemEntity>,
    recoverableSessions: List<RecoverableSession>,
    onStartScreenRecord: () -> Unit,
    onOpenLiveControls: () -> Unit,
    onOpenCameraRecord: () -> Unit,
    onOpenAudioStudio: () -> Unit,
    onOpenLibrary: () -> Unit,
    onPlayMedia: (Long) -> Unit,
    onOpenStorage: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenRecovery: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val isActive = telemetry.state == RecordingState.RECORDING ||
        telemetry.state == RecordingState.PAUSED ||
        telemetry.state == RecordingState.INITIALIZING

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = StudioSpacing.xxl),
    ) {
        // Minimal Wordmark Top Bar
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = StudioSpacing.lg, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    telemetry.state == RecordingState.RECORDING -> TallyCrimson
                                    telemetry.state == RecordingState.PAUSED -> SignalAmber
                                    else -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.25f)
                                },
                            ),
                    )
                    Text(
                        text = "Red T-Rex Recorder",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Row {
                    IconButton(
                        onClick = onOpenDiagnostics,
                        modifier = Modifier.testTag("home_diagnostics_btn"),
                    ) {
                        Icon(
                            Icons.Outlined.MedicalServices,
                            contentDescription = "Diagnostics",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("home_settings_btn"),
                    ) {
                        Icon(
                            Icons.Outlined.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Centered Minimalist Shutter Control
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 28.dp, bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(144.dp)
                        .clip(CircleShape)
                        .border(
                            width = 1.dp,
                            color = if (isActive) TallyCrimson.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        )
                        .clickable { if (isActive) onOpenLiveControls() else onStartScreenRecord() }
                        .testTag("home_screen_record_card"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(108.dp)
                            .clip(CircleShape)
                            .background(TallyCrimson),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.White),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.FiberManualRecord,
                                contentDescription = "Start screen recording",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    text = if (isActive) {
                        StudioFormatters.formatDuration(telemetry.elapsedMs)
                    } else {
                        "Tap to record"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = if (isActive) FontFamily.Monospace else null,
                    color = if (isActive) TallyCrimson else MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (isActive) {
                        "Seg ${telemetry.currentSegmentIndex}  ·  ${telemetry.observedCaptureFps.toInt()} fps  ·  Open controls"
                    } else {
                        "${settings.height}p  ·  ${settings.fps} fps  ·  ${settings.videoBitrateMbps} Mbps"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .clickable { if (isActive) onOpenLiveControls() else onOpenProfiles() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        // Conditional Interrupted Session Alert (hidden when clean)
        if (recoverableSessions.isNotEmpty()) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = SignalAmber.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, SignalAmber.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = StudioSpacing.lg, vertical = 6.dp)
                        .clickable { onOpenRecovery() }
                        .testTag("home_recovery_banner"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Restore,
                            contentDescription = null,
                            tint = SignalAmber,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "${recoverableSessions.size} unfinished session(s) — tap to recover",
                            style = MaterialTheme.typography.bodySmall,
                            color = SignalAmber,
                        )
                    }
                }
            }
        }

        // Quiet Mode Row (Camera optional / Audio)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = StudioSpacing.lg, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (settings.cameraModeEnabled) {
                    MinimalModeButton(
                        label = "Camera",
                        icon = Icons.Outlined.CameraAlt,
                        onClick = onOpenCameraRecord,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_camera_card"),
                    )
                }
                MinimalModeButton(
                    label = "Audio",
                    icon = Icons.Outlined.GraphicEq,
                    onClick = onOpenAudioStudio,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_audio_card"),
                )
            }
        }

        // Minimal Storage Line
        item {
            val usedFrac = if (storageStats.totalBytes > 0L) {
                ((storageStats.totalBytes - storageStats.freeBytes).toFloat() / storageStats.totalBytes.toFloat()).coerceIn(0f, 1f)
            } else 0f

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenStorage() }
                    .padding(horizontal = StudioSpacing.lg, vertical = 18.dp)
                    .testTag("home_storage_card"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Storage",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${StudioFormatters.formatBytes(storageStats.freeBytes)} free",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = if (usedFrac > 0.88f) TallyCrimson else MaterialTheme.colorScheme.onBackground,
                    )
                }
                LinearProgressIndicator(
                    progress = { usedFrac },
                    color = if (usedFrac > 0.88f) TallyCrimson else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = StudioSpacing.lg),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }

        // Quiet Recent Recordings Strip
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = StudioSpacing.lg, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recent",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Library",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .clickable { onOpenLibrary() }
                        .padding(vertical = 4.dp, horizontal = 6.dp)
                        .testTag("home_see_all_library"),
                )
            }

            if (recentMedia.isEmpty()) {
                Text(
                    text = "No recordings yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.padding(horizontal = StudioSpacing.lg, vertical = 6.dp),
                )
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = StudioSpacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(recentMedia.take(8), key = { it.id }) { item ->
                        MinimalMediaTile(item = item, onClick = { onPlayMedia(item.id) })
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = StudioSpacing.lg),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }

        // Quiet 4-Item Utility Strip
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = StudioSpacing.lg, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MinimalUtilityItem("Profiles", Icons.Outlined.Tune, onOpenProfiles, Modifier.weight(1f))
                MinimalUtilityItem("Recovery", Icons.Outlined.Restore, onOpenRecovery, Modifier.weight(1f))
                MinimalUtilityItem("Health", Icons.Outlined.MedicalServices, onOpenDiagnostics, Modifier.weight(1f))
                MinimalUtilityItem("About", Icons.Outlined.Info, onOpenAbout, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MinimalModeButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.clickable { onClick() },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MinimalMediaTile(item: MediaItemEntity, onClick: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .width(148.dp)
            .clickable { onClick() },
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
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
                        imageVector = if (item.captureMode == "AUDIO") Icons.Outlined.GraphicEq else Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = FocusTeal,
                        modifier = Modifier.size(26.dp),
                    )
                }
                if (item.durationMs > 0L) {
                    Text(
                        text = StudioFormatters.formatDuration(item.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(5.dp)
                            .background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun MinimalUtilityItem(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(19.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
