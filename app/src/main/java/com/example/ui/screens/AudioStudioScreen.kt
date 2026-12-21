package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.data.StudioSettings
import com.example.core.media.AudioLevelSnapshot
import com.example.core.model.StudioFormatters
import com.example.core.permissions.PermissionHelper
import com.example.ui.components.AudioVuMeter
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioCard
import com.example.ui.components.StudioTopBar
import com.example.ui.components.TallyIndicatorBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson
import com.example.ui.theme.TimecodeStyle

@Composable
fun AudioStudioScreen(
    settings: StudioSettings,
    isRecording: Boolean,
    isPaused: Boolean,
    durationMs: Long,
    level: AudioLevelSnapshot,
    onUpdateAudio: (sampleRateHz: Int?, channels: Int?, bitrateKbps: Int?) -> Unit,
    onStart: (String) -> Unit,
    onTogglePause: () -> Unit,
    onStop: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var hasMic by remember { mutableStateOf(PermissionHelper.isGranted(context, Manifest.permission.RECORD_AUDIO)) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMic = granted
    }

    Column(modifier = Modifier.fillMaxSize()) {
        StudioTopBar(
            title = "Audio Studio",
            subtitle = "Standalone AAC / M4A voice recorder",
            onBack = onBack,
            trailing = {
                if (isRecording) {
                    TallyIndicatorBadge(
                        label = if (isPaused) "PAUSED" else "ON AIR",
                        active = !isPaused,
                        color = if (isPaused) SignalAmber else TallyCrimson,
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudioSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StudioCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background((if (isRecording) TallyCrimson else SignalAmber).copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = if (isRecording) TallyCrimson else SignalAmber,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        StudioFormatters.formatDuration(durationMs),
                        style = TimecodeStyle,
                        color = if (isPaused) SignalAmber else MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(8.dp))
                    StatusPill(
                        text = "${level.db.toInt()} dBFS • ${level.status}",
                        tint = when {
                            level.isClipping -> TallyCrimson
                            level.isSilent -> SignalAmber
                            else -> FocusTeal
                        },
                    )
                    Spacer(Modifier.height(16.dp))
                    AudioVuMeter(db = level.db, clipping = level.isClipping)
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Track Title (Optional)") },
                singleLine = true,
                enabled = !isRecording,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                TelemetryCard("Sample Rate", "${settings.audioSampleRateHz / 1000} kHz", modifier = Modifier.weight(1f))
                TelemetryCard("Channels", if (settings.audioChannels == 1) "Mono" else "Stereo", modifier = Modifier.weight(1f))
                TelemetryCard("AAC Bitrate", "${settings.audioBitrateKbps} kbps", modifier = Modifier.weight(1f))
            }

            StudioCard {
                Text("Encoding Configuration", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(44_100, 48_000).forEach { sr ->
                        FilterChip(
                            selected = settings.audioSampleRateHz == sr,
                            enabled = !isRecording,
                            onClick = { onUpdateAudio(sr, null, null) },
                            label = { Text("${sr / 1000} kHz") },
                        )
                    }
                    listOf(1 to "Mono", 2 to "Stereo").forEach { (ch, lbl) ->
                        FilterChip(
                            selected = settings.audioChannels == ch,
                            enabled = !isRecording,
                            onClick = { onUpdateAudio(null, ch, null) },
                            label = { Text(lbl) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(128, 192, 256, 320).forEach { kbps ->
                        FilterChip(
                            selected = settings.audioBitrateKbps == kbps,
                            enabled = !isRecording,
                            onClick = { onUpdateAudio(null, null, kbps) },
                            label = { Text("${kbps}k") },
                        )
                    }
                }
            }

            if (!hasMic) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = SignalAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, SignalAmber.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "Microphone permission is required for voice capture.",
                        color = SignalAmber,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                StudioActionButton(
                    text = "Grant Microphone Permission",
                    icon = Icons.Default.Mic,
                    containerColor = SignalAmber,
                    contentColor = MaterialTheme.colorScheme.background,
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (!isRecording) {
                StudioActionButton(
                    text = "Start Audio Recording",
                    icon = Icons.Default.Mic,
                    onClick = { onStart(name.trim()) },
                    modifier = Modifier.fillMaxWidth().testTag("audio_start_btn"),
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StudioActionButton(
                        text = if (isPaused) "Resume" else "Pause",
                        icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        containerColor = SignalAmber,
                        contentColor = MaterialTheme.colorScheme.background,
                        onClick = onTogglePause,
                        modifier = Modifier.weight(1f),
                    )
                    StudioActionButton(
                        text = "Stop & Save",
                        icon = Icons.Default.Stop,
                        containerColor = TallyCrimson,
                        onClick = { onStop(name.trim()) },
                        modifier = Modifier.weight(1f).testTag("audio_stop_btn"),
                    )
                }
            }
            Spacer(Modifier.height(StudioSpacing.xl))
        }
    }
}
