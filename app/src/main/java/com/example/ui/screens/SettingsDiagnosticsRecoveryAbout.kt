package com.example.ui.screens

import android.os.Build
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.data.DiagnosticEventEntity
import com.example.core.data.StudioSettings
import com.example.core.model.EncoderCapability
import com.example.core.model.LiveTelemetry
import com.example.core.model.RecoverableSession
import com.example.core.model.SegmentStatus
import com.example.core.model.StudioFormatters
import com.example.core.permissions.PermissionHelper
import com.example.core.reliability.BatteryAndOemHelper
import com.example.core.reliability.OemBatteryGuidance
import com.example.ui.components.AfterStartRedirectCard
import com.example.ui.components.FloatingOverlaySettingsCard
import com.example.ui.components.SettingSliderRow
import com.example.ui.components.SettingSwitchRow
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioCard
import com.example.ui.components.StudioSectionHeader
import com.example.ui.components.StudioTopBar
import com.example.ui.components.TelemetryCard
import com.example.ui.components.shareFileViaProvider
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    settings: StudioSettings,
    oemGuidance: OemBatteryGuidance,
    overlayRunning: Boolean,
    onToggleOverlayNow: () -> Unit,
    onUpdateGeneral: (
        countdownSec: Int?,
        floatingEnabled: Boolean?,
        floatingOpacity: Float?,
        floatingScale: Float?,
        floatingShowShot: Boolean?,
        floatingShowPause: Boolean?,
        floatingShowTimer: Boolean?,
        floatingShowMicToggle: Boolean?,
        floatingShowOpenApp: Boolean?,
        floatingShowClose: Boolean?,
        floatingShowFps: Boolean?,
        floatingLayout: String?,
        floatingTheme: String?,
        floatingSnapToEdge: Boolean?,
        floatingAutoDim: Boolean?,
        touchHint: Boolean?,
        namingTemplate: String?,
        themeMode: String?,
        diagnosticLogging: Boolean?,
        notifyCompletion: Boolean?,
    ) -> Unit,
    onUpdateHardwareEncoder: (Boolean) -> Unit,
    onUpdateKeyframe: (Int) -> Unit,
    onUpdateCameraFeatures: (facecamEnabled: Boolean?, cameraModeEnabled: Boolean?) -> Unit,
    onUpdateAfterStart: (action: String, targetPackage: String, targetLabel: String) -> Unit,
    onUpdateQualityEnhancement: (autoOptimize: Boolean?, noiseSuppression: Boolean?, voiceEnhance: Boolean?) -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenAbout: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var nameDraft by remember(settings.namingTemplate) { mutableStateOf(settings.namingTemplate) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Advanced Settings",
            subtitle = "Persisted locally with DataStore",
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StudioSectionHeader("Appearance & Naming")
            StudioCard {
                Text("Theme", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("dark" to "Dark Studio", "light" to "Light Aluminum", "system" to "System").forEach { (id, lbl) ->
                        FilterChip(
                            selected = settings.themeMode == id,
                            onClick = {
                                onUpdateGeneral(
                                    null, null, null, null, null, null, null,
                                    null, null, null, null, null, null, null, null,
                                    null, null, id, null, null,
                                )
                            },
                            label = { Text(lbl) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = {
                        nameDraft = it
                        onUpdateGeneral(
                            null, null, null, null, null, null, null,
                            null, null, null, null, null, null, null, null,
                            null, it, null, null, null,
                        )
                    },
                    label = { Text("Auto-Naming Template") },
                    supportingText = { Text("Tokens: {date}, {time}") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            StudioSectionHeader("Encoder & Reliability")
            StudioCard {
                SettingSwitchRow(
                    title = "Prefer Hardware Encoding",
                    subtitle = "Recommended for 1080p 60 FPS and lower heat",
                    checked = settings.preferHardwareEncoder,
                    onCheckedChange = onUpdateHardwareEncoder,
                )
                Text("Keyframe Interval (I-Frame)", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 3, 5).forEach { sec ->
                        FilterChip(
                            selected = settings.keyframeIntervalSec == sec,
                            onClick = { onUpdateKeyframe(sec) },
                            label = { Text("${sec}s") },
                        )
                    }
                }
                SettingSwitchRow(
                    title = "Diagnostic Event Logging",
                    subtitle = "Privacy-safe error codes (never logs screen or mic content)",
                    checked = settings.diagnosticLoggingEnabled,
                    onCheckedChange = {
                        onUpdateGeneral(
                            null, null, null, null, null, null, null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, it, null,
                        )
                    },
                )
                SettingSwitchRow(
                    title = "Completion Notifications",
                    checked = settings.notifyOnCompletion,
                    onCheckedChange = {
                        onUpdateGeneral(
                            null, null, null, null, null, null, null,
                            null, null, null, null, null, null, null, null,
                            null, null, null, null, it,
                        )
                    },
                )
                SettingSwitchRow(
                    title = "Auto-Optimize After Recording",
                    subtitle = "Automatically verifies sync, merges multi-part clips & smooths pacing",
                    checked = settings.autoOptimizeAfterRecording,
                    onCheckedChange = { onUpdateQualityEnhancement(it, null, null) },
                    testTag = "setting_auto_optimize_switch",
                )
                SettingSwitchRow(
                    title = "Audio Noise Suppression",
                    subtitle = "Reduces background static and fan noise during mic capture",
                    checked = settings.audioNoiseSuppression,
                    onCheckedChange = { onUpdateQualityEnhancement(null, it, null) },
                    testTag = "setting_noise_suppression_switch",
                )
                SettingSwitchRow(
                    title = "Voice Clarity & Soft Limiter",
                    subtitle = "Removes mic DC hum and prevents harsh clipping/cuts",
                    checked = settings.audioVoiceEnhance,
                    onCheckedChange = { onUpdateQualityEnhancement(null, null, it) },
                    testTag = "setting_voice_enhance_switch",
                )
            }

            StudioSectionHeader("Camera & Facecam")
            StudioCard {
                SettingSwitchRow(
                    title = "Facecam / Webcam Overlay",
                    subtitle = "Enable or hide the floating camera preview during screen recording",
                    checked = settings.facecamEnabled,
                    onCheckedChange = { onUpdateCameraFeatures(it, null) },
                    testTag = "setting_facecam_enabled_switch",
                )
                SettingSwitchRow(
                    title = "Camera Recorder Mode",
                    subtitle = "Show or hide the standalone Camera button on the Home screen",
                    checked = settings.cameraModeEnabled,
                    onCheckedChange = { onUpdateCameraFeatures(null, it) },
                    testTag = "setting_camera_mode_switch",
                )
            }

            StudioSectionHeader("Auto-Redirect")
            AfterStartRedirectCard(
                settings = settings,
                onSelect = onUpdateAfterStart,
            )

            StudioSectionHeader("Floating Recording Controls")
            FloatingOverlaySettingsCard(
                settings = settings,
                overlayRunning = overlayRunning,
                onToggleOverlayNow = onToggleOverlayNow,
                onUpdateFloating = { enabled, opacity, scale, showShot, showPause, showTimer,
                                     showMic, showOpenApp, showClose, showFps, layout, theme,
                                     snapToEdge, autoDim ->
                    onUpdateGeneral(
                        null, enabled, opacity, scale, showShot, showPause, showTimer,
                        showMic, showOpenApp, showClose, showFps, layout, theme,
                        snapToEdge, autoDim,
                        null, null, null, null, null,
                    )
                },
            )

            StudioSectionHeader("Touch Indicators", Icons.Default.TouchApp)
            StudioCard {
                Text(
                    "Android restricts third-party apps from drawing system-wide touch taps securely. Enable 'Show taps' in System Developer Options for clean tutorial indicators.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { runCatching { context.startActivity(PermissionHelper.developerOptionsIntent()) } },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open Developer Options")
                }
            }

            StudioSectionHeader(oemGuidance.title, Icons.Default.BatteryAlert)
            StudioCard {
                StatusPill(
                    text = if (oemGuidance.isIgnoringBatteryOptimizations) "UNRESTRICTED BATTERY ACTIVE" else "BATTERY OPTIMIZATION ENABLED",
                    tint = if (oemGuidance.isIgnoringBatteryOptimizations) FocusTeal else SignalAmber,
                )
                Spacer(Modifier.height(8.dp))
                oemGuidance.steps.forEachIndexed { idx, step ->
                    Text("${idx + 1}. $step", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { context.startActivity(BatteryAndOemHelper.openBatterySettingsIntent(context)) },
                        modifier = Modifier.weight(1f),
                    ) { Text("App Battery") }
                    OutlinedButton(
                        onClick = { runCatching { context.startActivity(BatteryAndOemHelper.openGeneralBatterySaverIntent()) } },
                        modifier = Modifier.weight(1f),
                    ) { Text("Power Settings") }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onOpenPermissions, modifier = Modifier.weight(1f)) { Text("Permissions") }
                OutlinedButton(onClick = onOpenAbout, modifier = Modifier.weight(1f)) { Text("About & Privacy") }
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
fun DiagnosticsScreen(
    telemetry: LiveTelemetry,
    encoders: List<EncoderCapability>,
    events: List<DiagnosticEventEntity>,
    onRefreshEncoders: () -> Unit,
    onExportReport: ((File) -> Unit) -> Unit,
    onClearEvents: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val df = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Diagnostics Centre",
            subtitle = "Real encoder telemetry & error history",
            onBack = onBack,
            trailing = {
                OutlinedButton(onClick = onRefreshEncoders) { Text("Probe") }
            },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                TelemetryCard("State", telemetry.state.name, modifier = Modifier.weight(1f))
                TelemetryCard("Obs FPS", String.format("%.1f", telemetry.observedCaptureFps), modifier = Modifier.weight(1f))
                TelemetryCard("Thermal", telemetry.thermalLevel.label, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                TelemetryCard("Dropped", "${telemetry.droppedFrames}", modifier = Modifier.weight(1f))
                TelemetryCard("Free", StudioFormatters.formatBytes(telemetry.availableStorageBytes), modifier = Modifier.weight(1f))
                TelemetryCard("Memory", if (telemetry.memoryPressureWarning) "LOW" else "OK", accent = if (telemetry.memoryPressureWarning) SignalAmber else FocusTeal, modifier = Modifier.weight(1f))
            }

            StudioSectionHeader("Hardware / Software Video Encoders (${encoders.size})")
            StudioCard {
                if (encoders.isEmpty()) {
                    Text("No video encoders reported yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    encoders.take(8).forEach { enc ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(enc.codecName, style = MaterialTheme.typography.labelMedium)
                                Text(
                                    "${enc.mimeType} • max ${enc.maxWidth}×${enc.maxHeight} • ${enc.maxFpsAt1080p} fps @1080p",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusPill(
                                if (enc.isHardwareAccelerated) "HW" else "SW",
                                if (enc.isHardwareAccelerated) FocusTeal else SignalAmber,
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StudioActionButton(
                    text = "Export Report",
                    icon = Icons.Default.Share,
                    containerColor = FocusTeal,
                    contentColor = MaterialTheme.colorScheme.background,
                    onClick = {
                        onExportReport { file ->
                            shareFileViaProvider(context, file, "text/plain", "Export Diagnostic Report")
                        }
                    },
                    modifier = Modifier.weight(1f).testTag("diag_export_btn"),
                )
                OutlinedButton(
                    onClick = onClearEvents,
                    modifier = Modifier.height(50.dp),
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear logs")
                }
            }

            StudioSectionHeader("Diagnostic Events (${events.size})")
            if (events.isEmpty()) {
                StudioCard {
                    Text("No warnings or errors logged.", style = MaterialTheme.typography.bodySmall, color = FocusTeal)
                }
            } else {
                events.take(40).forEach { ev ->
                    val tint = when (ev.severity) {
                        "ERROR" -> TallyCrimson
                        "WARNING" -> SignalAmber
                        else -> FocusTeal
                    }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${ev.errorCode} • ${ev.subsystem}", style = MaterialTheme.typography.labelSmall, color = tint)
                                Text(df.format(Date(ev.timestampMs)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(ev.userMessage, style = MaterialTheme.typography.bodySmall)
                            if (ev.correctiveAction.isNotBlank()) {
                                Text("Action: ${ev.correctiveAction}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
fun RecoveryScreen(
    sessions: List<RecoverableSession>,
    onScan: () -> Unit,
    onRecover: (RecoverableSession) -> Unit,
    onDiscard: (RecoverableSession, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Recovery Centre",
            subtitle = "Strict segment validation & safe salvage",
            onBack = onBack,
            trailing = {
                OutlinedButton(onClick = onScan, modifier = Modifier.testTag("recovery_scan_btn")) {
                    Text("Scan")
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
            if (sessions.isEmpty()) {
                StudioCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = FocusTeal, modifier = Modifier.size(32.dp))
                        Column {
                            Text("All Sessions Healthy", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "No interrupted or unfinalized recording segments were found on disk.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                sessions.forEach { session ->
                    StudioCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Restore, contentDescription = null, tint = SignalAmber)
                            Text(session.title, style = MaterialTheme.typography.titleLarge)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(session.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        session.segments.forEach { seg ->
                            val ok = seg.status == SegmentStatus.FINALIZED
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Segment #${seg.segmentIndex} • ${StudioFormatters.formatBytes(seg.sizeBytes)}", style = MaterialTheme.typography.labelMedium)
                                    Text(seg.detail, style = MaterialTheme.typography.bodySmall, color = if (ok) FocusTeal else TallyCrimson)
                                }
                                Icon(
                                    if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (ok) FocusTeal else TallyCrimson,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            StudioActionButton(
                                text = "Recover Valid (${session.validSegments.size})",
                                enabled = session.validSegments.isNotEmpty(),
                                containerColor = FocusTeal,
                                contentColor = MaterialTheme.colorScheme.background,
                                onClick = { onRecover(session) },
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = { onDiscard(session, true) },
                                modifier = Modifier.height(50.dp),
                            ) {
                                Text("Discard", color = TallyCrimson)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "About & Privacy",
            subtitle = "Red T-Rex Recorder v1.0",
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StudioCard {
                Text("Red T-Rex Recorder", style = MaterialTheme.typography.displayMedium)
                Text("Engineered by Ayush Mondal", style = MaterialTheme.typography.titleMedium, color = FocusTeal)
                Spacer(Modifier.height(8.dp))
                Text(
                    "An independent Android screen recorder, CameraX video studio, AAC audio recorder, Media3 player, and non-destructive video editor built around recording reliability.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            StudioCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = FocusTeal)
                    Text("Privacy-by-Design Pledge", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(8.dp))
                Text("• Zero mandatory account, subscription, or cloud upload.", style = MaterialTheme.typography.bodySmall)
                Text("• Zero watermarks on any recording or export.", style = MaterialTheme.typography.bodySmall)
                Text("• No INTERNET permission required — 100% offline capture & editing.", style = MaterialTheme.typography.bodySmall)
                Text("• No covert microphone, camera, or background recording.", style = MaterialTheme.typography.bodySmall)
                Text("• Fresh Android MediaProjection consent required before every session.", style = MaterialTheme.typography.bodySmall)
                Text("• Diagnostic logs exclude screen frames, audio content, and passwords.", style = MaterialTheme.typography.bodySmall)
                Text("• Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}
