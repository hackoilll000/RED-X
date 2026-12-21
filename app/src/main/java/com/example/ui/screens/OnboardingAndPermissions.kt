package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.permissions.PermissionHelper
import com.example.core.permissions.PermissionSnapshot
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioCard
import com.example.ui.components.StudioTopBar
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson

@Composable
fun OnboardingScreen(
    onContinue: () -> Unit,
    onSetupPermissions: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(310.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_onboarding_reliability),
                contentDescription = "Segmented recording reliability illustration",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.7f),
                                MaterialTheme.colorScheme.background,
                            ),
                        ),
                    ),
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = StudioSpacing.xl, vertical = StudioSpacing.lg),
            ) {
                StatusPill(text = "ZERO WATERMARK • OFFLINE FIRST", tint = FocusTeal)
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Red T-Rex Recorder",
                    style = MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Broadcast-grade screen, camera, and audio production built around never losing a recording.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = StudioSpacing.xl, vertical = StudioSpacing.md),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OnboardingPillar(
                icon = Icons.Default.Shield,
                title = "Segmented Crash Recovery",
                desc = "Writes independent finalized MP4 segments with persistent manifests to survive interruptions.",
                accent = FocusTeal,
            )
            OnboardingPillar(
                icon = Icons.Default.Speed,
                title = "Truthful 1080p 60 FPS Pipeline",
                desc = "Hardware-accelerated MediaCodec inspection reports real capabilities and observed frame rates.",
                accent = TallyCrimson,
            )
            OnboardingPillar(
                icon = Icons.Default.Storage,
                title = "Private Vault + Safe Export",
                desc = "Saves directly to durable app-private storage. Optional one-tap export to Gallery keeps originals intact.",
                accent = SignalAmber,
            )

            Spacer(Modifier.height(StudioSpacing.md))

            StudioActionButton(
                text = "Configure Permissions",
                icon = Icons.Default.Shield,
                onClick = onSetupPermissions,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("onboarding_permissions_btn"),
            )
            OutlinedButton(
                onClick = onContinue,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("onboarding_skip_btn"),
            ) {
                Text("Enter Studio Dashboard")
            }
            Spacer(Modifier.height(StudioSpacing.sm))
            Text(
                text = "Crafted by Ayush Mondal • No accounts, ads, or subscriptions",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
private fun OnboardingPillar(
    icon: ImageVector,
    title: String,
    desc: String,
    accent: Color,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(StudioSpacing.lg),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun PermissionSetupScreen(
    permissions: PermissionSnapshot,
    onRefresh: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { onRefresh() }

    val batchLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onRefresh()
    }
    val audioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }
    val legacyStorageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Permission Setup",
            subtitle = "Grant everything once for smooth recording",
            onBack = onDone,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!permissions.allRuntimeGranted) {
                StudioActionButton(
                    text = "Grant All Permissions Upfront",
                    icon = Icons.Default.Shield,
                    onClick = { batchLauncher.launch(PermissionHelper.requiredRuntimePermissions()) },
                    modifier = Modifier.fillMaxWidth().testTag("perm_grant_all_btn"),
                )
            }
            PermissionRowCard(
                icon = Icons.Default.Mic,
                title = "Microphone Audio",
                description = "Required to capture voice narration or standalone AAC audio recordings.",
                granted = permissions.audioGranted,
                onRequest = { audioLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                testTag = "perm_mic_btn",
            )
            PermissionRowCard(
                icon = Icons.Default.CameraAlt,
                title = "Camera Hardware",
                description = "Required only for CameraX video recording. Optional for screen capture.",
                granted = permissions.cameraGranted,
                onRequest = { cameraLauncher.launch(Manifest.permission.CAMERA) },
                testTag = "perm_cam_btn",
            )
            if (permissions.requiresNotificationPermission) {
                PermissionRowCard(
                    icon = Icons.Default.Notifications,
                    title = "Recording Notifications",
                    description = "Provides persistent Pause, Resume, Screenshot, and Stop controls during capture.",
                    granted = permissions.notificationsGranted,
                    onRequest = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    testTag = "perm_notif_btn",
                )
            }
            PermissionRowCard(
                icon = Icons.Default.Layers,
                title = "Floating Controls Overlay",
                description = "Enables draggable floating Start/Pause/Stop/Screenshot toolbar over any app.",
                granted = permissions.overlayGranted,
                onRequest = { runCatching { context.startActivity(PermissionHelper.overlaySettingsIntent(context)) } },
                testTag = "perm_overlay_btn",
            )
            PermissionRowCard(
                icon = Icons.Default.Speed,
                title = "Unrestricted Battery",
                description = "Prevents Android & MIUI/One UI from killing Capture Studio mid-recording.",
                granted = permissions.batteryUnrestricted,
                onRequest = {
                    runCatching {
                        context.startActivity(PermissionHelper.ignoreBatteryOptimizationsIntent(context))
                    }.onFailure {
                        context.startActivity(PermissionHelper.appDetailsIntent(context))
                    }
                },
                testTag = "perm_battery_btn",
            )
            if (permissions.requiresLegacyStorage) {
                PermissionRowCard(
                    icon = Icons.Default.Storage,
                    title = "Legacy Public Storage",
                    description = "Android 9 and lower only: required to export recordings to the public Movies folder.",
                    granted = permissions.legacyStorageGranted,
                    onRequest = { legacyStorageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) },
                    testTag = "perm_storage_btn",
                )
            }

            StudioCard {
                Text("Platform Capabilities", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "• Internal Playback Audio: ${if (permissions.internalAudioSupported) "Supported (Android 10+ policy applies per app)" else "Requires Android 10+"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "• Single-App Screen Capture: ${if (permissions.singleAppCaptureSupported) "Supported in system prompt (Android 14+)" else "Full-screen capture mode"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "• Screen Capture Consent: Android requires fresh user consent before every session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(8.dp))
            StudioActionButton(
                text = "Continue to Studio",
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().testTag("perm_done_btn"),
            )
            TextButton(
                onClick = { context.startActivity(PermissionHelper.appDetailsIntent(context)) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("Open System App Info")
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}

@Composable
private fun PermissionRowCard(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    onRequest: () -> Unit,
    testTag: String,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (granted) FocusTeal.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(StudioSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.CheckCircle else icon,
                contentDescription = null,
                tint = if (granted) FocusTeal else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(26.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (granted) {
                StatusPill(text = "GRANTED", tint = FocusTeal)
            } else {
                OutlinedButton(
                    onClick = onRequest,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.secondary),
                    modifier = Modifier.height(48.dp).testTag(testTag),
                ) {
                    Text("Allow")
                }
            }
        }
    }
}
