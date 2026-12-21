package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.data.MediaItemEntity
import com.example.core.data.StudioSettings
import com.example.core.model.AudioSourceType
import com.example.core.model.ConfigValidationResult
import com.example.core.model.IssueSeverity
import com.example.core.model.LiveTelemetry
import com.example.core.model.OrientationLock
import com.example.core.model.RecordingProfileId
import com.example.core.model.RecordingState
import com.example.core.model.StorageStats
import com.example.core.model.StudioFormatters
import com.example.core.model.VideoCodecType
import com.example.core.permissions.PermissionHelper
import com.example.ui.components.AfterStartRedirectCard
import com.example.ui.components.AudioVuMeter
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioCard
import com.example.ui.components.StudioSectionHeader
import com.example.ui.components.StudioTopBar
import com.example.ui.components.TallyIndicatorBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.components.shareFileViaProvider
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.TallyCrimson
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TimecodeStyle
import java.io.File

@Composable
fun ScreenSetupScreen(
    settings: StudioSettings,
    validation: ConfigValidationResult,
    storageStats: StorageStats,
    recommendedPreset: com.example.core.reliability.RecommendedDevicePreset,
    onApplyRecommended: () -> Unit,
    onApplyProfile: (RecordingProfileId) -> Unit,
    onUpdateVideo: (Int?, Int?, Int?, Int?, VideoCodecType?, OrientationLock?) -> Unit,
    onUpdateAudioSource: (AudioSourceType) -> Unit,
    onUpdateCountdown: (Int) -> Unit,
    onUpdateAfterStart: (action: String, targetPackage: String, targetLabel: String) -> Unit,
    onUpdateQualityEnhancement: (autoOptimize: Boolean?, noiseSuppression: Boolean?, voiceEnhance: Boolean?) -> Unit,
    onStartCapture: (Int, android.content.Intent, String, Int) -> Unit,
    onNavigateLive: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var customName by remember { mutableStateOf("") }
    var micNotice by remember { mutableStateOf<String?>(null) }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            onStartCapture(result.resultCode, result.data!!, customName.trim(), settings.countdownSec)
            onNavigateLive()
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            micNotice = "Microphone denied. Switching to muted or grant mic access in Settings."
        }
    }

    val usableBytes = (storageStats.freeBytes - settings.minFreeSpaceMb * 1_048_576L).coerceAtLeast(0L)
    val bytesPerSec = ((settings.videoBitrateMbps * 1_000_000L) + (settings.audioBitrateKbps * 1000L)) / 8L
    val estSec = if (bytesPerSec > 0) usableBytes / bytesPerSec else 0L

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Screen Recording Setup",
            subtitle = "MediaProjection • Honest capability validation",
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Recording Name
            OutlinedTextField(
                value = customName,
                onValueChange = { customName = it },
                label = { Text("Recording Name (Optional)") },
                placeholder = { Text("Auto: ${settings.namingTemplate}") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("screen_name_input"),
            )

            // Low-End / Low-Storage Smart Device Optimizer
            Surface(
                shape = MaterialTheme.shapes.large,
                color = (if (recommendedPreset.isLowEndDevice || recommendedPreset.isLowStorage) SignalAmber else FocusTeal).copy(alpha = 0.12f),
                border = BorderStroke(1.dp, (if (recommendedPreset.isLowEndDevice || recommendedPreset.isLowStorage) SignalAmber else FocusTeal).copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(StudioSpacing.md), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Recommended: ${recommendedPreset.tierName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (recommendedPreset.isLowEndDevice || recommendedPreset.isLowStorage) SignalAmber else FocusTeal,
                    )
                    Text(
                        recommendedPreset.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onApplyRecommended,
                        modifier = Modifier.testTag("apply_recommended_preset_btn"),
                    ) {
                        Text("Apply ${recommendedPreset.height}p${recommendedPreset.fps} • ${recommendedPreset.bitrateMbps} Mbps")
                    }
                }
            }

            // Quick Profile Chips
            StudioSectionHeader("Profile")
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    RecordingProfileId.HIGH_QUALITY,
                    RecordingProfileId.BALANCED,
                    RecordingProfileId.SMOOTH,
                    RecordingProfileId.TUTORIAL,
                    RecordingProfileId.GAMING,
                    RecordingProfileId.LOW_STORAGE,
                ).forEach { profile ->
                    FilterChip(
                        selected = settings.profileId == profile,
                        onClick = { onApplyProfile(profile) },
                        label = { Text(profile.displayName) },
                    )
                }
            }

            // Video Config Card
            StudioCard {
                Text("Video Pipeline", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Text("Resolution", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        Triple("1080p", 1920, 1080),
                        Triple("720p", 1280, 720),
                        Triple("540p", 960, 540),
                    ).forEach { (label, w, h) ->
                        FilterChip(
                            selected = settings.height == h || settings.width == w,
                            onClick = { onUpdateVideo(w, h, null, null, null, null) },
                            label = { Text(label) },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("Frame Rate", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(60, 30, 24).forEach { fps ->
                        FilterChip(
                            selected = settings.fps == fps,
                            onClick = { onUpdateVideo(null, null, fps, null, null, null) },
                            label = { Text("$fps FPS") },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("Bitrate (Mbps)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(4, 6, 8, 10, 12, 14, 18).forEach { mbps ->
                        FilterChip(
                            selected = settings.videoBitrateMbps == mbps,
                            onClick = { onUpdateVideo(null, null, null, mbps, null, null) },
                            label = { Text("${mbps}M") },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text("Codec & Orientation", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VideoCodecType.entries.forEach { codec ->
                        FilterChip(
                            selected = settings.codec == codec,
                            onClick = { onUpdateVideo(null, null, null, null, codec, null) },
                            label = { Text(codec.label) },
                        )
                    }
                    OrientationLock.entries.forEach { lock ->
                        FilterChip(
                            selected = settings.orientationLock == lock,
                            onClick = { onUpdateVideo(null, null, null, null, null, lock) },
                            label = { Text(lock.label) },
                        )
                    }
                }
            }

            // Audio Source Card
            StudioCard {
                Text("Audio Source", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AudioSourceType.entries.forEach { src ->
                        FilterChip(
                            selected = settings.audioSource == src,
                            onClick = {
                                if ((src == AudioSourceType.MIC || src == AudioSourceType.MIC_AND_INTERNAL) &&
                                    !PermissionHelper.isGranted(context, Manifest.permission.RECORD_AUDIO)
                                ) {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                                onUpdateAudioSource(src)
                            },
                            label = { Text(src.label) },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    settings.audioSource.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                micNotice?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = SignalAmber)
                }
            }

            // Countdown + Segment Summary
            StudioCard {
                Text("Countdown Before Start", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 3, 5, 10).forEach { sec ->
                        FilterChip(
                            selected = settings.countdownSec == sec,
                            onClick = { onUpdateCountdown(sec) },
                            label = { Text(if (sec == 0) "Off" else "${sec}s") },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Est. runtime: ${StudioFormatters.formatEstimatedTime(estSec)} • Segments: every ${settings.segmentDurationSec / 60} min",
                    style = MaterialTheme.typography.labelMedium,
                    color = FocusTeal,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Android 14+: Choose 'Entire screen' or 'Single app' inside the system consent sheet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AfterStartRedirectCard(
                settings = settings,
                onSelect = onUpdateAfterStart,
            )

            StudioCard {
                Text("Auto-Optimize & Clear Audio", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Automatically smooths pacing, aligns A/V sync, merges parts, and protects voice clarity.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                SettingSwitchRow(
                    title = "Auto-Optimize After Recording",
                    subtitle = "Lossless sync check, seamless merge & smoothness pass",
                    checked = settings.autoOptimizeAfterRecording,
                    onCheckedChange = { onUpdateQualityEnhancement(it, null, null) },
                    testTag = "setup_auto_optimize_switch",
                )
                SettingSwitchRow(
                    title = "Noise Suppression",
                    subtitle = "Hardware filter reduces background hiss & hum",
                    checked = settings.audioNoiseSuppression,
                    onCheckedChange = { onUpdateQualityEnhancement(null, it, null) },
                    testTag = "setup_noise_suppression_switch",
                )
                SettingSwitchRow(
                    title = "Voice Clarity & Soft Limiter",
                    subtitle = "Prevents clipping, pops & sudden volume cuts",
                    checked = settings.audioVoiceEnhance,
                    onCheckedChange = { onUpdateQualityEnhancement(null, null, it) },
                    testTag = "setup_voice_enhance_switch",
                )
            }

            // Honest Encoder Validation Panel
            if (validation.issues.isNotEmpty()) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = (if (validation.isSupported) SignalAmber else TallyCrimson).copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, (if (validation.isSupported) SignalAmber else TallyCrimson).copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(StudioSpacing.lg), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        validation.issues.forEach { issue ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                                Icon(
                                    imageVector = if (issue.severity == IssueSeverity.ERROR) Icons.Default.ErrorOutline else Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = if (issue.severity == IssueSeverity.ERROR) TallyCrimson else SignalAmber,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column {
                                    Text("${issue.field}: ${issue.message}", style = MaterialTheme.typography.titleSmall)
                                    Text(issue.suggestion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        validation.recommendedAlternative?.let { alt ->
                            OutlinedButton(
                                onClick = {
                                    onUpdateVideo(alt.width, alt.height, alt.fps, alt.bitrateBps / 1_000_000, alt.codec, null)
                                },
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Text("Apply Compatible Alternative (${alt.height}p${alt.fps} ${alt.codec.label})")
                            }
                        }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = FocusTeal, modifier = Modifier.size(18.dp))
                    Text(
                        "Encoder Ready: ${validation.selectedEncoder?.codecName ?: "Hardware Auto"}",
                        style = MaterialTheme.typography.labelMedium,
                        color = FocusTeal,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            StudioActionButton(
                text = "Start Screen Recording",
                icon = Icons.Default.FiberManualRecord,
                enabled = validation.isSupported,
                onClick = {
                    val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(mpm.createScreenCaptureIntent())
                },
                modifier = Modifier.fillMaxWidth().testTag("start_screen_record_btn"),
            )
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
fun LiveRecordingScreen(
    telemetry: LiveTelemetry,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onScreenshot: () -> Unit,
    onCompleted: (Long?) -> Unit,
    onBack: () -> Unit,
) {
    LaunchedEffect(telemetry.state) {
        if (telemetry.state == RecordingState.COMPLETED) {
            onCompleted(telemetry.lastCompletedMediaId)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        StudioTopBar(
            title = "Live Monitor",
            subtitle = telemetry.sessionName.ifBlank { "Screen Capture" },
            onBack = onBack,
            trailing = {
                val (label, col) = when (telemetry.state) {
                    RecordingState.RECORDING -> "REC" to TallyCrimson
                    RecordingState.PAUSED -> "PAUSED" to SignalAmber
                    RecordingState.FINALIZING -> "SAVING" to FocusTeal
                    RecordingState.ERROR -> "ERROR" to TallyCrimson
                    else -> telemetry.state.name to FocusTeal
                }
                TallyIndicatorBadge(label = label, active = telemetry.state == RecordingState.RECORDING, color = col)
            },
        )

        Column(
            modifier = Modifier.padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Giant Studio Timecode Deck
            StudioCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (telemetry.countdownRemainingSec > 0) {
                        Text(
                            text = "${telemetry.countdownRemainingSec}",
                            style = MaterialTheme.typography.displayLarge,
                            color = SignalAmber,
                        )
                        Text("Starting capture...", style = MaterialTheme.typography.bodyMedium, color = SignalAmber)
                    } else {
                        Text(
                            text = StudioFormatters.formatDuration(telemetry.elapsedMs),
                            style = TimecodeStyle,
                            color = if (telemetry.state == RecordingState.PAUSED) SignalAmber else MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPill("${telemetry.configuredWidth}×${telemetry.configuredHeight}", FocusTeal)
                            StatusPill("${telemetry.configuredFps} FPS target", MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusPill("SEG #${telemetry.currentSegmentIndex.coerceAtLeast(1)}", SignalAmber)
                        }
                    }
                }
            }

            // Live Telemetry Grid
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                TelemetryCard(
                    label = "Observed FPS",
                    value = String.format("%.1f", telemetry.observedCaptureFps),
                    accent = if (telemetry.observedCaptureFps >= telemetry.configuredFps * 0.85f || telemetry.observedCaptureFps == 0f) FocusTeal else SignalAmber,
                    modifier = Modifier.weight(1f),
                )
                TelemetryCard(
                    label = "Dropped",
                    value = "${telemetry.droppedFrames}",
                    accent = if (telemetry.droppedFrames > 5) SignalAmber else FocusTeal,
                    modifier = Modifier.weight(1f),
                )
                TelemetryCard(
                    label = "Written",
                    value = StudioFormatters.formatBytes(telemetry.totalBytesWritten),
                    modifier = Modifier.weight(1f),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                TelemetryCard(
                    label = "Thermal",
                    value = telemetry.thermalLevel.label,
                    accent = when (telemetry.thermalLevel.name) {
                        "SEVERE", "CRITICAL" -> TallyCrimson
                        "MODERATE" -> SignalAmber
                        else -> FocusTeal
                    },
                    modifier = Modifier.weight(1f),
                )
                TelemetryCard(
                    label = "Free Space",
                    value = StudioFormatters.formatBytes(telemetry.availableStorageBytes),
                    modifier = Modifier.weight(1f),
                )
                TelemetryCard(
                    label = "Time Left",
                    value = StudioFormatters.formatEstimatedTime(telemetry.estimatedRemainingSeconds),
                    modifier = Modifier.weight(1f),
                )
            }

            // Live Audio VU Meter
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Audio Level", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${telemetry.audioLevelDb.toInt()} dBFS • ${telemetry.audioStatus}",
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            telemetry.audioClipping -> TallyCrimson
                            telemetry.audioSilenceDetected -> SignalAmber
                            else -> FocusTeal
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                AudioVuMeter(db = telemetry.audioLevelDb, clipping = telemetry.audioClipping)
            }

            // Error notice if any
            telemetry.lastErrorMessage?.let { msg ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = TallyCrimson.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, TallyCrimson.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = TallyCrimson,
                        modifier = Modifier.padding(StudioSpacing.md),
                    )
                }
            }

            // Primary Controls
            if (telemetry.state == RecordingState.RECORDING || telemetry.state == RecordingState.PAUSED) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StudioActionButton(
                        text = if (telemetry.state == RecordingState.PAUSED) "Resume" else "Pause",
                        icon = if (telemetry.state == RecordingState.PAUSED) Icons.Default.PlayArrow else Icons.Default.Pause,
                        containerColor = SignalAmber,
                        contentColor = MaterialTheme.colorScheme.background,
                        onClick = { if (telemetry.state == RecordingState.PAUSED) onResume() else onPause() },
                        modifier = Modifier.weight(1f).testTag("live_pause_resume_btn"),
                    )
                    OutlinedButton(
                        onClick = onScreenshot,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.height(50.dp).testTag("live_screenshot_btn"),
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = "Screenshot", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Shot")
                    }
                }
                StudioActionButton(
                    text = "Stop & Finalize MP4",
                    icon = Icons.Default.Stop,
                    containerColor = TallyCrimson,
                    onClick = onStop,
                    modifier = Modifier.fillMaxWidth().testTag("live_stop_btn"),
                )
            } else if (telemetry.state == RecordingState.FINALIZING) {
                StudioCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Optimizing & Verifying Recording",
                            style = MaterialTheme.typography.titleMedium,
                            color = FocusTeal,
                        )
                        LinearProgressIndicator(
                            progress = { (telemetry.postProcessProgress.coerceIn(0, 100)) / 100f },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = FocusTeal,
                        )
                        Text(
                            telemetry.postProcessStatus.ifBlank { "Syncing audio & video..." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (telemetry.state == RecordingState.IDLE) {
                Text(
                    "No active capture session. Start a new recording from Screen Recording Setup.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                "Encoder: ${telemetry.encoderName} • Persistent notification controls active when app is backgrounded.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
fun RecordingCompleteScreen(
    mediaItem: MediaItemEntity?,
    qualitySummary: String,
    errorMessage: String?,
    onPlay: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onExport: (MediaItemEntity) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = if (mediaItem != null) "Recording Verified" else "Session Summary",
            subtitle = qualitySummary.ifBlank { "Integrity check completed" },
            onBack = onDone,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (mediaItem != null) {
                StudioCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = FocusTeal, modifier = Modifier.size(36.dp))
                        Column {
                            Text(mediaItem.title, style = MaterialTheme.typography.headlineMedium)
                            Text(
                                qualitySummary.ifBlank {
                                    if (mediaItem.isValidated) "Playable MP4 validated via MediaExtractor" else "Saved"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = FocusTeal,
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        TelemetryCard("Duration", StudioFormatters.formatDuration(mediaItem.durationMs), modifier = Modifier.weight(1f))
                        TelemetryCard("Size", StudioFormatters.formatBytes(mediaItem.sizeBytes), modifier = Modifier.weight(1f))
                        TelemetryCard("Spec", if (mediaItem.height > 0) "${mediaItem.height}p" else mediaItem.codec, modifier = Modifier.weight(1f))
                    }
                    if (!errorMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text("Note: $errorMessage", style = MaterialTheme.typography.bodySmall, color = SignalAmber)
                    }
                }

                StudioActionButton(
                    text = "Play Recording",
                    icon = Icons.Default.PlayArrow,
                    containerColor = FocusTeal,
                    contentColor = MaterialTheme.colorScheme.background,
                    onClick = { onPlay(mediaItem.id) },
                    modifier = Modifier.fillMaxWidth().testTag("complete_play_btn"),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onEdit(mediaItem.id) },
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit")
                    }
                    OutlinedButton(
                        onClick = { onExport(mediaItem) },
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export")
                    }
                }
                OutlinedButton(
                    onClick = {
                        shareFileViaProvider(context, File(mediaItem.filePath), mediaItem.mimeType, "Share Recording")
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share Recording")
                }
            } else {
                StudioCard {
                    Text(
                        errorMessage ?: "No playable recording was finalized.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TallyCrimson,
                    )
                }
            }

            OutlinedButton(
                onClick = onDone,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("complete_done_btn"),
            ) {
                Text("Back to Studio")
            }
        }
    }
}
