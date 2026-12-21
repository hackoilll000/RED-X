package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.model.StudioFormatters
import com.example.core.permissions.PermissionHelper
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioActionButton
import com.example.ui.components.StudioTopBar
import com.example.ui.components.TallyIndicatorBadge
import com.example.ui.theme.FocusTeal
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.StudioSpacing
import com.example.ui.theme.TallyCrimson
import java.io.File
import java.util.UUID

@SuppressLint("MissingPermission")
@Composable
fun CameraRecordScreen(
    recordingsDir: File,
    onRecordingSaved: (File, String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPerm by remember { mutableStateOf(PermissionHelper.isGranted(context, Manifest.permission.CAMERA)) }
    var hasAudioPerm by remember { mutableStateOf(PermissionHelper.isGranted(context, Manifest.permission.RECORD_AUDIO)) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { map ->
        hasCameraPerm = map[Manifest.permission.CAMERA] == true || PermissionHelper.isGranted(context, Manifest.permission.CAMERA)
        hasAudioPerm = map[Manifest.permission.RECORD_AUDIO] == true || PermissionHelper.isGranted(context, Manifest.permission.RECORD_AUDIO)
    }

    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var selectedQuality by remember { mutableStateOf(Quality.FHD) }
    var supportedQualities by remember { mutableStateOf<List<Quality>>(emptyList()) }
    var videoStabilizationSupported by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(1f) }
    var exposureIndex by remember { mutableIntStateOf(0) }
    var exposureRange by remember { mutableStateOf(0..0) }
    var afAeLocked by remember { mutableStateOf(false) }
    var stabilizationEnabled by remember { mutableStateOf(true) }
    var liveCamAudioDb by remember { mutableFloatStateOf(-60f) }

    var camera by remember { mutableStateOf<Camera?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var recordedDurationNs by remember { mutableLongStateOf(0L) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    val previewView = remember { PreviewView(context) }

    LaunchedEffect(hasCameraPerm, lensFacing, selectedQuality, stabilizationEnabled) {
        if (!hasCameraPerm) return@LaunchedEffect
        cameraError = null
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            runCatching {
                val provider = providerFuture.get()
                val selector = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(selectedQuality))
                    .build()
                val vcBuilder = VideoCapture.Builder(recorder)
                if (stabilizationEnabled) {
                    vcBuilder.setVideoStabilizationEnabled(true)
                }
                val vc = vcBuilder.build()

                provider.unbindAll()
                val bound = provider.bindToLifecycle(lifecycleOwner, selector, preview, vc)
                camera = bound
                videoCapture = vc

                val info = bound.cameraInfo
                hasFlash = info.hasFlashUnit()
                maxZoom = info.zoomState.value?.maxZoomRatio ?: 1f
                zoomRatio = info.zoomState.value?.zoomRatio ?: 1f
                val er = info.exposureState.exposureCompensationRange
                exposureRange = er.lower..er.upper
                exposureIndex = info.exposureState.exposureCompensationIndex
                val caps = Recorder.getVideoCapabilities(info)
                val qList = caps.getSupportedQualities(androidx.camera.core.DynamicRange.SDR)
                supportedQualities = qList
                videoStabilizationSupported = caps.isStabilizationSupported
            }.onFailure { err ->
                cameraError = "Camera initialization failed: ${err.message}"
            }
        }, ContextCompat.getMainExecutor(context))
    }

    DisposableEffect(Unit) {
        onDispose {
            activeRecording?.stop()
            runCatching {
                ProcessCameraProvider.getInstance(context).get().unbindAll()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        StudioTopBar(
            title = "Camera Studio",
            subtitle = if (videoStabilizationSupported) "CameraX • Stabilization Ready" else "CameraX Video Engine",
            onBack = {
                activeRecording?.stop()
                onBack()
            },
            trailing = {
                if (isRecording) {
                    TallyIndicatorBadge(
                        label = if (isPaused) "PAUSED" else StudioFormatters.formatDuration(recordedDurationNs / 1_000_000L),
                        active = !isPaused,
                        color = if (isPaused) SignalAmber else TallyCrimson,
                    )
                }
            },
        )

        if (!hasCameraPerm) {
            Box(modifier = Modifier.fillMaxSize().padding(StudioSpacing.xl), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Camera Permission Needed", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Text(
                        "Grant Camera (and optional Microphone) access to preview hardware capabilities and record video.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.75f),
                    )
                    StudioActionButton(
                        text = "Grant Camera & Mic",
                        onClick = {
                            permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                        },
                        modifier = Modifier.testTag("camera_grant_btn"),
                    )
                }
            }
            return
        }

        // Camera Viewfinder with Tap-to-Focus
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(camera) {
                        detectTapGestures { offset ->
                            val cam = camera ?: return@detectTapGestures
                            val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    },
            )

            // Supported Quality Selector + AF/AE Lock & Stabilization Overlay
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val labels = listOf(Quality.UHD to "4K", Quality.FHD to "1080p", Quality.HD to "720p", Quality.SD to "480p")
                    labels.filter { supportedQualities.isEmpty() || it.first in supportedQualities }.forEach { (q, lbl) ->
                        FilterChip(
                            selected = selectedQuality == q,
                            onClick = { if (!isRecording) selectedQuality = q },
                            label = { Text(lbl) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = afAeLocked,
                        onClick = {
                            val cam = camera ?: return@FilterChip
                            afAeLocked = !afAeLocked
                            if (afAeLocked) {
                                val center = previewView.meteringPointFactory.createPoint(previewView.width / 2f, previewView.height / 2f)
                                val action = FocusMeteringAction.Builder(center, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                    .disableAutoCancel()
                                    .build()
                                cam.cameraControl.startFocusAndMetering(action)
                            } else {
                                cam.cameraControl.cancelFocusAndMetering()
                            }
                        },
                        label = { Text(if (afAeLocked) "AF/AE Locked" else "Lock AF/AE") },
                    )
                    if (videoStabilizationSupported) {
                        FilterChip(
                            selected = stabilizationEnabled,
                            onClick = { if (!isRecording) stabilizationEnabled = !stabilizationEnabled },
                            label = { Text(if (stabilizationEnabled) "Stabilizer ON" else "Stabilizer OFF") },
                        )
                    }
                }
            }

            cameraError?.let { err ->
                Surface(
                    color = TallyCrimson.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                ) {
                    Text(err, color = Color.White, modifier = Modifier.padding(12.dp))
                }
            }

            // Zoom & EV Sliders
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                if (maxZoom > 1.05f) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("ZOOM ${String.format("%.1fx", zoomRatio)}", style = MaterialTheme.typography.labelSmall, color = FocusTeal)
                        Slider(
                            value = zoomRatio,
                            onValueChange = {
                                zoomRatio = it
                                camera?.cameraControl?.setZoomRatio(it)
                            },
                            valueRange = 1f..maxZoom.coerceAtLeast(1.1f),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (exposureRange.first < exposureRange.last) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("EV $exposureIndex", style = MaterialTheme.typography.labelSmall, color = SignalAmber)
                        Slider(
                            value = exposureIndex.toFloat(),
                            onValueChange = {
                                val idx = it.toInt()
                                exposureIndex = idx
                                camera?.cameraControl?.setExposureCompensationIndex(idx)
                            },
                            valueRange = exposureRange.first.toFloat()..exposureRange.last.toFloat(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (isRecording && hasAudioPerm) {
                    com.example.ui.components.AudioVuMeter(
                        db = liveCamAudioDb,
                        clipping = liveCamAudioDb > -2f,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }

        // Bottom Camera Shutter Deck
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(
                    onClick = {
                        if (hasFlash) {
                            torchOn = !torchOn
                            camera?.cameraControl?.enableTorch(torchOn)
                        }
                    },
                    enabled = hasFlash,
                ) {
                    Icon(
                        if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = "Toggle torch",
                        tint = if (torchOn) SignalAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (isRecording) {
                    IconButton(
                        onClick = {
                            if (isPaused) activeRecording?.resume() else activeRecording?.pause()
                            isPaused = !isPaused
                        },
                        modifier = Modifier.size(52.dp).clip(CircleShape).background(SignalAmber.copy(alpha = 0.2f)),
                    ) {
                        Icon(
                            if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            contentDescription = "Pause or resume",
                            tint = SignalAmber,
                        )
                    }
                }

                // Shutter button
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(if (isRecording) TallyCrimson.copy(alpha = 0.22f) else TallyCrimson)
                        .clickable {
                            if (isRecording) {
                                activeRecording?.stop()
                                activeRecording = null
                            } else {
                                val vc = videoCapture ?: return@clickable
                                val folder = File(recordingsDir, "cam_${UUID.randomUUID().toString().take(6)}").apply { mkdirs() }
                                val file = File(folder, "cam_clip.mp4")
                                val opts = FileOutputOptions.Builder(file).build()
                                val pending = vc.output.prepareRecording(context, opts).apply {
                                    if (hasAudioPerm) withAudioEnabled()
                                }
                                activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
                                    when (event) {
                                        is VideoRecordEvent.Start -> {
                                            isRecording = true
                                            isPaused = false
                                            recordedDurationNs = 0L
                                        }
                                        is VideoRecordEvent.Status -> {
                                            recordedDurationNs = event.recordingStats.recordedDurationNanos
                                            val amp = event.recordingStats.audioStats.audioAmplitude
                                            liveCamAudioDb = if (amp <= 0.0001) -60f else (20.0 * kotlin.math.log10(amp)).toFloat().coerceIn(-60f, 0f)
                                        }
                                        is VideoRecordEvent.Finalize -> {
                                            isRecording = false
                                            isPaused = false
                                            if (!event.hasError()) {
                                                onRecordingSaved(file, "Camera_${System.currentTimeMillis() % 100000}")
                                            } else {
                                                cameraError = "Capture ended with error code ${event.error}"
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .testTag("camera_shutter_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                        contentDescription = if (isRecording) "Stop recording" else "Start recording",
                        tint = if (isRecording) TallyCrimson else Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                }

                IconButton(
                    onClick = {
                        if (!isRecording) {
                            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                                CameraSelector.LENS_FACING_FRONT
                            } else {
                                CameraSelector.LENS_FACING_BACK
                            }
                        }
                    },
                    enabled = !isRecording,
                ) {
                    Icon(Icons.Default.Cameraswitch, contentDescription = "Switch camera", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
