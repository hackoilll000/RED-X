package com.example.ui.components

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.data.StudioSettings
import com.example.core.model.FloatingLayoutMode
import com.example.core.model.FloatingThemeStyle
import com.example.core.permissions.PermissionHelper
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.TallyCrimson

/**
 * Rich floating overlay customization card with live visual preview, layout/theme selectors,
 * system behavior toggles, multi-button visibility options, and instant Show/Hide test control.
 */
@Composable
fun FloatingOverlaySettingsCard(
    settings: StudioSettings,
    overlayRunning: Boolean,
    onToggleOverlayNow: () -> Unit,
    onUpdateFloating: (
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
    ) -> Unit,
) {
    val context = LocalContext.current
    val overlayGranted = PermissionHelper.snapshot(context).overlayGranted
    val theme = FloatingThemeStyle.fromId(settings.floatingTheme)
    val layoutMode = FloatingLayoutMode.fromId(settings.floatingLayout)
    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            com.example.service.FacecamOverlayService.toggle(context)
        }
    }

    StudioCard {
        // Live visual preview area
        Text("Live Preview", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .padding(vertical = 18.dp, horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            FloatingToolbarPreview(
                settings = settings,
                theme = theme,
                layoutMode = layoutMode,
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    if (!overlayGranted) {
                        runCatching { context.startActivity(PermissionHelper.overlaySettingsIntent(context)) }
                    } else {
                        onToggleOverlayNow()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (overlayRunning) TallyCrimson else FocusTeal,
                    contentColor = if (overlayRunning) Color.White else MaterialTheme.colorScheme.background,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("toggle_floating_overlay_btn"),
            ) {
                Icon(
                    imageVector = if (overlayRunning) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    when {
                        !overlayGranted -> "Grant Overlay"
                        overlayRunning -> "Hide Overlay"
                        else -> "Show Overlay"
                    },
                )
            }
            OutlinedButton(
                onClick = { runCatching { context.startActivity(PermissionHelper.overlaySettingsIntent(context)) } },
                modifier = Modifier.testTag("overlay_permission_btn"),
            ) {
                Text("Permission")
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { com.example.service.AnnotationOverlayService.toggle(context) },
                modifier = Modifier.weight(1f).testTag("toggle_draw_overlay_btn"),
            ) {
                Text("Draw Tools")
            }
            if (settings.facecamEnabled) {
                OutlinedButton(
                    onClick = {
                        if (!PermissionHelper.isGranted(context, Manifest.permission.CAMERA)) {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        } else {
                            com.example.service.FacecamOverlayService.toggle(context)
                        }
                    },
                    modifier = Modifier.weight(1f).testTag("toggle_facecam_overlay_btn"),
                ) {
                    Text("Facecam")
                }
            }
            OutlinedButton(
                onClick = { com.example.service.FloatingControlService.resetPosition(context) },
                modifier = Modifier.testTag("reset_overlay_pos_btn"),
            ) {
                Text("Reset Pos")
            }
        }

        Spacer(Modifier.height(10.dp))
        SettingSwitchRow(
            title = "Auto-Start With Screen Recording",
            subtitle = "Shows draggable controls over other apps. Notification stays available as backup.",
            checked = settings.floatingControlsEnabled,
            onCheckedChange = {
                onUpdateFloating(it, null, null, null, null, null, null, null, null, null, null, null, null, null)
            },
        )

        Spacer(Modifier.height(8.dp))
        Text("Layout Style", style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FloatingLayoutMode.entries.forEach { mode ->
                FilterChip(
                    selected = layoutMode == mode,
                    onClick = {
                        onUpdateFloating(null, null, null, null, null, null, null, null, null, null, mode.id, null, null, null)
                    },
                    label = { Text(mode.label) },
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text("Theme", style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FloatingThemeStyle.entries.forEach { style ->
                FilterChip(
                    selected = theme == style,
                    onClick = {
                        onUpdateFloating(null, null, null, null, null, null, null, null, null, null, null, style.id, null, null)
                    },
                    label = { Text(style.label) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        SettingSliderRow(
            title = "Toolbar Opacity",
            valueLabel = "${(settings.floatingOpacity * 100).toInt()}%",
            value = settings.floatingOpacity,
            valueRange = 0.40f..1.0f,
            onValueChange = {
                onUpdateFloating(null, it, null, null, null, null, null, null, null, null, null, null, null, null)
            },
        )
        SettingSliderRow(
            title = "Toolbar Size",
            valueLabel = String.format(java.util.Locale.US, "%.2fx", settings.floatingSizeScale),
            value = settings.floatingSizeScale,
            valueRange = 0.80f..1.35f,
            onValueChange = {
                onUpdateFloating(null, null, it, null, null, null, null, null, null, null, null, null, null, null)
            },
        )

        Spacer(Modifier.height(6.dp))
        Text("System Behavior", style = MaterialTheme.typography.titleSmall)
        SettingSwitchRow(
            title = "Snap to Screen Edge",
            subtitle = "Glides cleanly to nearest left or right edge after dragging",
            checked = settings.floatingSnapToEdge,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, null, null, null, null, null, null, null, null, it, null)
            },
        )
        SettingSwitchRow(
            title = "Auto-Dim While Recording",
            subtitle = "Fades toolbar softly after 4s idle; brightens on touch",
            checked = settings.floatingAutoDim,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, null, null, null, null, null, null, null, null, null, it)
            },
        )

        Spacer(Modifier.height(6.dp))
        Text("Overlay Buttons", style = MaterialTheme.typography.titleSmall)
        SettingSwitchRow(
            title = "Elapsed Timer",
            checked = settings.floatingShowTimer,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, null, it, null, null, null, null, null, null, null, null)
            },
        )
        SettingSwitchRow(
            title = "Live FPS Badge",
            checked = settings.floatingShowFps,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, null, null, null, null, null, it, null, null, null, null)
            },
        )
        SettingSwitchRow(
            title = "Pause / Resume",
            checked = settings.floatingShowPause,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, it, null, null, null, null, null, null, null, null, null)
            },
        )
        SettingSwitchRow(
            title = "Mic Mute / Unmute",
            checked = settings.floatingShowMicToggle,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, null, null, it, null, null, null, null, null, null, null)
            },
        )
        SettingSwitchRow(
            title = "Instant Screenshot",
            checked = settings.floatingShowScreenshot,
            onCheckedChange = {
                onUpdateFloating(null, null, null, it, null, null, null, null, null, null, null, null, null, null)
            },
        )
        SettingSwitchRow(
            title = "Open Red T-Rex Recorder Shortcut",
            subtitle = "Available inside the expanded More menu",
            checked = settings.floatingShowOpenApp,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, null, null, null, it, null, null, null, null, null, null)
            },
        )
        SettingSwitchRow(
            title = "Hide Overlay Button (×)",
            subtitle = "Hides only the toolbar without stopping recording",
            checked = settings.floatingShowClose,
            onCheckedChange = {
                onUpdateFloating(null, null, null, null, null, null, null, null, it, null, null, null, null, null)
            },
        )
    }
}

@Composable
private fun FloatingToolbarPreview(
    settings: StudioSettings,
    theme: FloatingThemeStyle,
    layoutMode: FloatingLayoutMode,
) {
    val bg = Color(theme.bgArgb)
    val border = Color(theme.borderArgb)
    val btnBg = Color(theme.buttonBgArgb)
    val fg = Color(theme.fgArgb)
    val accent = Color(theme.accentArgb)
    val isVertical = layoutMode == FloatingLayoutMode.VERTICAL
    val isCompact = layoutMode == FloatingLayoutMode.COMPACT
    val scale = settings.floatingSizeScale.coerceIn(0.8f, 1.15f)
    val iconSize = ((if (isCompact) 26f else 28f) * scale).dp

    Surface(
        shape = RoundedCornerShape(if (isVertical) 22.dp else 28.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier.alpha(settings.floatingOpacity.coerceIn(0.4f, 1.0f)),
    ) {
        val content: @Composable () -> Unit = {
            Icon(
                imageVector = Icons.Default.DragIndicator,
                contentDescription = null,
                tint = fg.copy(alpha = 0.55f),
                modifier = Modifier.size((14f * scale).dp),
            )
            Box(
                modifier = Modifier
                    .size((8f * scale).dp)
                    .clip(CircleShape)
                    .background(TallyCrimson),
            )
            if (settings.floatingShowTimer) {
                Text(
                    text = "01:24",
                    color = fg,
                    fontSize = (11f * scale).sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (settings.floatingShowFps && !isCompact) {
                Text(
                    text = "${settings.fps} FPS",
                    color = accent,
                    fontSize = (9f * scale).sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
            PreviewDot(Icons.Default.Stop, TallyCrimson, Color.White, iconSize + 2.dp)
            if (settings.floatingShowPause) PreviewDot(Icons.Default.Pause, btnBg, fg, iconSize)
            if (settings.floatingShowScreenshot) PreviewDot(Icons.Default.CameraAlt, btnBg, accent, iconSize)
            PreviewDot(Icons.Default.Draw, btnBg, fg, iconSize)
            if (settings.floatingShowMicToggle) PreviewDot(Icons.Default.Mic, btnBg, fg, iconSize)
            PreviewDot(Icons.Default.MoreHoriz, btnBg, fg, iconSize)
            Icon(
                imageVector = Icons.Default.ChevronLeft,
                contentDescription = null,
                tint = fg.copy(alpha = 0.7f),
                modifier = Modifier.size((14f * scale).dp),
            )
        }

        if (isVertical) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) { content() }
        } else {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) { content() }
        }
    }
}

@Composable
private fun PreviewDot(
    icon: ImageVector,
    bg: Color,
    tint: Color,
    size: androidx.compose.ui.unit.Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}
