package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.CaptureStudioApp
import com.example.MainActivity
import com.example.R
import com.example.core.data.MediaItemEntity
import com.example.core.data.RecordingSegmentEntity
import com.example.core.data.RecordingSessionEntity
import com.example.core.media.MediaValidator
import com.example.core.media.RecordingPostProcessor
import com.example.core.media.ScreenCapturePipeline
import com.example.core.model.CaptureMode
import com.example.core.model.LiveTelemetry
import com.example.core.model.RecordingState
import com.example.core.model.SegmentStatus
import com.example.core.model.SessionStatus
import com.example.core.model.StudioFormatters
import com.example.core.storage.ManifestSegment
import com.example.core.storage.SessionManifest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

class ScreenRecordService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pipeline: ScreenCapturePipeline? = null
    private var mediaProjection: MediaProjection? = null
    private var healthMonitorJob: Job? = null
    private var startJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var activeSessionId: String? = null
    private var activeTitle: String = "Recording"
    private val finalizedSegmentFiles = java.util.concurrent.CopyOnWriteArrayList<Pair<Int, File>>()
    private val manifestSegments = mutableListOf<ManifestSegment>()
    private var lastNotificationUpdateMs = 0L
    @Volatile
    private var lastKnownAvailableBytes = 0L

    private val app get() = application as CaptureStudioApp

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            if (action == ACTION_START) {
                handleStart(intent)
            } else {
                executeAction(action)
            }
        }
        return START_NOT_STICKY
    }

    private fun executeAction(action: String) {
        when (action) {
            ACTION_PAUSE -> handlePause()
            ACTION_RESUME -> handleResume()
            ACTION_STOP -> handleStop("Stopped by user")
            ACTION_SCREENSHOT -> handleScreenshot()
            ACTION_TOGGLE_MIC -> handleToggleMic()
        }
    }

    private fun handleStart(intent: Intent) {
        if (pipeline != null) {
            app.diagnosticsLogger.log(
                errorCode = "SVC-DUP-001",
                severity = "WARNING",
                subsystem = "PROJECTION",
                userMessage = "A recording session is already running.",
                correctiveAction = "Stop the current session before starting a new one.",
            )
            return
        }

        val consent = app.consumePendingProjectionConsent()
        if (consent == null) {
            app.stateMachine.transition(RecordingState.ERROR)
            app.updateTelemetry {
                it.copy(
                    state = RecordingState.ERROR,
                    lastErrorCode = "PROJ-CONSENT-001",
                    lastErrorMessage = "Missing MediaProjection permission token. Request fresh consent for each session.",
                )
            }
            stopSelf()
            return
        }

        val customName = intent.getStringExtra(EXTRA_CUSTOM_NAME).orEmpty()
        val countdownSec = intent.getIntExtra(EXTRA_COUNTDOWN_SEC, 0)

        createNotificationChannels()
        startForegroundCompat(buildNotification("Preparing recording...", RecordingState.INITIALIZING))

        app.stateMachine.transition(RecordingState.INITIALIZING)
        app.updateTelemetry {
            it.copy(
                state = RecordingState.INITIALIZING,
                mode = CaptureMode.SCREEN,
                lastErrorMessage = null,
                lastErrorCode = null,
                countdownRemainingSec = countdownSec,
                postProcessProgress = 0,
                postProcessStatus = "",
                lastQualitySummary = "",
            )
        }

        startJob?.cancel()
        startJob = scope.launch {
            val settings = app.settingsRepository.settingsFlow.first()
            val minSpaceOk = app.storageManager.hasSufficientSpace(settings.minFreeSpaceMb)
            if (!minSpaceOk) {
                failStart("STR-LOW-001", "Insufficient storage space (${StudioFormatters.formatBytes(app.storageManager.getAvailableBytes())} free).")
                return@launch
            }

            // Optional countdown before capturing frames
            if (countdownSec > 0) {
                for (c in countdownSec downTo 1) {
                    app.updateTelemetry { it.copy(countdownRemainingSec = c) }
                    updateNotification("Starting in ${c}s...", RecordingState.INITIALIZING)
                    delay(1000L)
                }
                app.updateTelemetry { it.copy(countdownRemainingSec = 0) }
            }

            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = runCatching {
                mpm.getMediaProjection(consent.resultCode, consent.data)
            }.getOrNull()

            if (projection == null) {
                failStart("PROJ-INIT-001", "Android denied MediaProjection initialization. Try granting consent again.")
                return@launch
            }

            mediaProjection = projection
            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (pipeline != null) {
                        app.diagnosticsLogger.log(
                            errorCode = "PROJ-REVOKED-001",
                            severity = "WARNING",
                            subsystem = "PROJECTION",
                            userMessage = "Screen capture permission was revoked or ended by the system.",
                            correctiveAction = "Finalizing completed segments safely.",
                        )
                        handleStop("Capture ended by system or permission revoked")
                    }
                }
            }, Handler(Looper.getMainLooper()))

            val sessionId = "CS_${UUID.randomUUID().toString().take(8)}"
            activeSessionId = sessionId
            activeTitle = customName.ifBlank {
                app.storageManager.buildRecordingName(settings.namingTemplate, "Screen")
            }
            finalizedSegmentFiles.clear()
            manifestSegments.clear()

            val videoConfig = settings.toVideoConfig()
            val audioConfig = settings.toAudioConfig()
            val nowMs = System.currentTimeMillis()

            app.database.sessionDao().upsertSession(
                RecordingSessionEntity(
                    sessionId = sessionId,
                    title = activeTitle,
                    mode = CaptureMode.SCREEN.name,
                    status = SessionStatus.ACTIVE.name,
                    startedAtMs = nowMs,
                    updatedAtMs = nowMs,
                    targetWidth = videoConfig.width,
                    targetHeight = videoConfig.height,
                    targetFps = videoConfig.fps,
                    targetBitrateBps = videoConfig.bitrateBps,
                    codec = videoConfig.codec.label,
                    audioSource = audioConfig.source.label,
                    encoderName = "Auto",
                    segmentDurationSec = settings.segmentDurationSec,
                ),
            )
            persistManifest(SessionStatus.ACTIVE.name, videoConfig.width, videoConfig.height, videoConfig.fps, videoConfig.codec.label)

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)

            val capPipeline = ScreenCapturePipeline(
                context = applicationContext,
                mediaProjection = projection,
                videoConfig = videoConfig,
                audioConfig = audioConfig,
                densityDpi = metrics.densityDpi,
                segmentDurationSec = settings.segmentDurationSec,
                enableNoiseSuppression = settings.audioNoiseSuppression,
                enableVoiceEnhance = settings.audioVoiceEnhance,
                createSegmentFile = { idx -> app.storageManager.createSegmentFile(sessionId, idx) },
                onSegmentStarted = { idx, file ->
                    scope.launch {
                        val segId = "${sessionId}_s$idx"
                        val segStart = System.currentTimeMillis()
                        app.database.sessionDao().upsertSegment(
                            RecordingSegmentEntity(
                                segmentId = segId,
                                sessionId = sessionId,
                                segmentIndex = idx,
                                filePath = file.absolutePath,
                                status = SegmentStatus.RECORDING.name,
                                startedAtMs = segStart,
                            ),
                        )
                        synchronized(manifestSegments) {
                            manifestSegments.add(
                                ManifestSegment(
                                    segmentId = segId,
                                    segmentIndex = idx,
                                    filePath = file.absolutePath,
                                    status = SegmentStatus.RECORDING.name,
                                    startedAtMs = segStart,
                                ),
                            )
                        }
                        persistManifest(SessionStatus.ACTIVE.name, videoConfig.width, videoConfig.height, videoConfig.fps, videoConfig.codec.label)
                    }
                },
                onSegmentFinalized = { idx, file ->
                    finalizedSegmentFiles.add(idx to file)
                    scope.launch {
                        val segId = "${sessionId}_s$idx"
                        val meta = MediaValidator.validate(file)
                        val st = if (meta.isValid) SegmentStatus.FINALIZED else SegmentStatus.CORRUPT
                        app.database.sessionDao().upsertSegment(
                            RecordingSegmentEntity(
                                segmentId = segId,
                                sessionId = sessionId,
                                segmentIndex = idx,
                                filePath = file.absolutePath,
                                status = st.name,
                                startedAtMs = System.currentTimeMillis(),
                                finalizedAtMs = System.currentTimeMillis(),
                                durationMs = meta.durationMs,
                                sizeBytes = meta.sizeBytes,
                                width = meta.width,
                                height = meta.height,
                                hasVideoTrack = meta.hasVideoTrack,
                                hasAudioTrack = meta.hasAudioTrack,
                            ),
                        )
                        synchronized(manifestSegments) {
                            val pos = manifestSegments.indexOfFirst { it.segmentId == segId }
                            if (pos >= 0) {
                                manifestSegments[pos] = manifestSegments[pos].copy(
                                    status = st.name,
                                    finalizedAtMs = System.currentTimeMillis(),
                                    durationMs = meta.durationMs,
                                    sizeBytes = meta.sizeBytes,
                                )
                            }
                        }
                        persistManifest(SessionStatus.ACTIVE.name, videoConfig.width, videoConfig.height, videoConfig.fps, videoConfig.codec.label)
                    }
                },
                onStatsUpdate = { stats ->
                    val avail = lastKnownAvailableBytes
                    val remSec = app.storageManager.estimateRemainingSeconds(avail, settings.minFreeSpaceMb, videoConfig.bitrateBps, audioConfig.bitrateBps)
                    app.updateTelemetry {
                        it.copy(
                            elapsedMs = stats.elapsedMs,
                            configuredWidth = videoConfig.width,
                            configuredHeight = videoConfig.height,
                            configuredFps = videoConfig.fps,
                            configuredBitrateMbps = settings.videoBitrateMbps,
                            observedCaptureFps = stats.observedFps,
                            observedEncodeFps = stats.observedFps,
                            droppedFrames = stats.droppedFrames,
                            encoderName = stats.encoderName,
                            currentSegmentIndex = stats.segmentIndex,
                            finalizedSegments = finalizedSegmentFiles.size,
                            totalBytesWritten = stats.bytesWritten,
                            audioLevelDb = stats.audioDb,
                            audioClipping = stats.audioClipping,
                            audioSilenceDetected = stats.audioSilent,
                            audioStatus = stats.audioStatus,
                            availableStorageBytes = avail,
                            estimatedRemainingSeconds = remSec,
                        )
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastNotificationUpdateMs > 1200L) {
                        lastNotificationUpdateMs = now
                        updateNotification(
                            "REC ${StudioFormatters.formatDuration(stats.elapsedMs)} • Seg ${stats.segmentIndex} • ${stats.observedFps.toInt()} fps",
                            app.stateMachine.current,
                        )
                    }
                },
                onFatalError = { code, message ->
                    app.diagnosticsLogger.log(
                        errorCode = code,
                        severity = "ERROR",
                        subsystem = "ENCODER",
                        userMessage = message,
                        correctiveAction = "Finalizing segments safely.",
                    )
                    handleStop(message)
                },
            )

            val started = capPipeline.start()
            if (started.isFailure) {
                val err = started.exceptionOrNull()?.message ?: "Unknown encoder init failure"
                failStart("ENC-INIT-001", err)
                return@launch
            }

            pipeline = capPipeline
            lastKnownAvailableBytes = app.storageManager.getAvailableBytes()
            acquireWakeLock()
            app.stateMachine.transition(RecordingState.RECORDING)
            app.updateTelemetry {
                it.copy(
                    state = RecordingState.RECORDING,
                    sessionId = sessionId,
                    sessionName = activeTitle,
                    mode = CaptureMode.SCREEN,
                    configuredWidth = videoConfig.width,
                    configuredHeight = videoConfig.height,
                    configuredFps = videoConfig.fps,
                    configuredBitrateMbps = settings.videoBitrateMbps,
                    availableStorageBytes = lastKnownAvailableBytes,
                )
            }
            updateNotification("Recording • $activeTitle", RecordingState.RECORDING)

            // Optionally launch floating controls if overlay permission granted
            if (settings.floatingControlsEnabled && android.provider.Settings.canDrawOverlays(applicationContext)) {
                startService(Intent(applicationContext, FloatingControlService::class.java))
            }

            // Redirect user to Home screen or selected target app once recording is live
            if (settings.afterStartAction != com.example.core.reliability.AfterStartAction.NONE.id) {
                com.example.core.reliability.AppRedirectHelper.performRedirect(
                    applicationContext,
                    settings.afterStartAction,
                    settings.afterStartTargetPackage,
                )
            }

            startHealthMonitor(settings.minFreeSpaceMb)
        }
    }

    private fun startHealthMonitor(minFreeSpaceMb: Int) {
        healthMonitorJob?.cancel()
        healthMonitorJob = scope.launch {
            while (pipeline != null) {
                val thermal = app.reliabilityManager.readThermalLevel()
                val memWarn = app.reliabilityManager.isMemoryPressureHigh()
                val freeBytes = app.storageManager.getAvailableBytes()
                lastKnownAvailableBytes = freeBytes
                app.updateTelemetry {
                    it.copy(
                        thermalLevel = thermal,
                        memoryPressureWarning = memWarn,
                        availableStorageBytes = freeBytes,
                    )
                }
                if (freeBytes < minFreeSpaceMb.coerceAtLeast(64).toLong() * 1_048_576L) {
                    app.diagnosticsLogger.log(
                        errorCode = "STR-CRIT-002",
                        severity = "ERROR",
                        subsystem = "STORAGE",
                        userMessage = "Free space hit safety threshold (${StudioFormatters.formatBytes(freeBytes)}). Stopping gracefully.",
                        correctiveAction = "Free up space or export older recordings before starting again.",
                    )
                    handleStop("Stopped safely: low storage safety threshold reached")
                    break
                }
                delay(2500L)
            }
        }
    }

    private fun handlePause() {
        val p = pipeline ?: return
        p.setPaused(true)
        app.stateMachine.transition(RecordingState.PAUSED)
        app.updateTelemetry { it.copy(state = RecordingState.PAUSED) }
        updateNotification("Paused • $activeTitle", RecordingState.PAUSED)
    }

    private fun handleResume() {
        val p = pipeline ?: return
        p.setPaused(false)
        app.stateMachine.transition(RecordingState.RECORDING)
        app.updateTelemetry { it.copy(state = RecordingState.RECORDING) }
        updateNotification("Recording • $activeTitle", RecordingState.RECORDING)
    }

    private fun handleToggleMic() {
        val p = pipeline ?: return
        val nextMuted = !p.isMicMuted()
        p.setMicMuted(nextMuted)
        app.updateTelemetry {
            it.copy(
                micMuted = nextMuted,
                audioStatus = if (nextMuted) "Mic muted" else "Microphone active",
            )
        }
        updateNotification(
            if (nextMuted) "Recording (Mic muted) • $activeTitle" else "Recording • $activeTitle",
            app.stateMachine.current,
        )
    }

    private fun handleScreenshot() {
        val p = pipeline ?: return
        val file = app.storageManager.createScreenshotFile("${activeTitle}_shot")
        p.captureScreenshot(file) { saved ->
            if (saved != null) {
                scope.launch {
                    app.database.mediaDao().insert(
                        MediaItemEntity(
                            sessionId = activeSessionId ?: "shot",
                            title = "${activeTitle} Shot",
                            filePath = saved.absolutePath,
                            thumbnailPath = saved.absolutePath,
                            mimeType = "image/png",
                            captureMode = "SCREENSHOT",
                            sizeBytes = saved.length(),
                            folderName = "Screenshots",
                            isPrivate = true,
                            isValidated = true,
                        ),
                    )
                    app.diagnosticsLogger.log(
                        errorCode = "SHOT-OK-001",
                        severity = "INFO",
                        subsystem = "PROJECTION",
                        userMessage = "Screenshot saved to library.",
                    )
                }
            }
        }
    }

    @Synchronized
    private fun handleStop(reason: String) {
        startJob?.cancel()
        startJob = null
        val p = pipeline ?: run {
            if (app.stateMachine.current != RecordingState.FINALIZING) {
                app.stateMachine.forceResetToIdle()
                app.updateTelemetry {
                    it.copy(
                        state = RecordingState.IDLE,
                        countdownRemainingSec = 0,
                        micMuted = false,
                    )
                }
                releaseWakeLock()
                runCatching { mediaProjection?.stop() }
                mediaProjection = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return
        }
        pipeline = null
        healthMonitorJob?.cancel()
        releaseWakeLock()
        app.stateMachine.transition(RecordingState.FINALIZING)
        app.updateTelemetry {
            it.copy(
                state = RecordingState.FINALIZING,
                micMuted = false,
                postProcessProgress = 5,
                postProcessStatus = "Finalizing video & audio tracks...",
            )
        }
        updateNotification("Finalizing & optimizing MP4...", RecordingState.FINALIZING)
        stopService(Intent(applicationContext, FloatingControlService::class.java))

        scope.launch {
            val capturedDropped = p.getDroppedFrames()
            p.stopAndFinalize()
            runCatching { mediaProjection?.stop() }
            mediaProjection = null

            val sessionId = activeSessionId ?: "unknown"
            val savedIds = mutableListOf<Long>()
            val settings = app.settingsRepository.settingsFlow.first()

            val uniqueSegs = finalizedSegmentFiles.distinctBy { it.second.absolutePath }.sortedBy { it.first }
            val validFiles = mutableListOf<Pair<Int, File>>()
            for ((idx, file) in uniqueSegs) {
                val meta = MediaValidator.validate(file)
                if (!meta.isValid) {
                    app.diagnosticsLogger.log(
                        errorCode = "VAL-FAIL-001",
                        severity = "ERROR",
                        subsystem = "STORAGE",
                        userMessage = "Segment $idx failed integrity verification: ${meta.reason}",
                        technicalDetails = file.absolutePath,
                        correctiveAction = "Check Recovery Centre for details.",
                    )
                    continue
                }
                validFiles.add(idx to file)
            }

            var qualitySummary = "Verified • Playable MP4"
            var qualityNote: String? = null
            var filesToPersist: List<Pair<Int, File>> = validFiles
            var mergedCount = 1

            if (validFiles.isNotEmpty()) {
                val postResult = RecordingPostProcessor.processAndOptimizeSession(
                    context = applicationContext,
                    segmentFiles = validFiles.map { it.second },
                    tempDir = app.storageManager.tempDir,
                    expectedAudio = settings.audioSource != com.example.core.model.AudioSourceType.MUTED,
                    targetFps = settings.fps,
                    targetCodec = settings.codec,
                    droppedFramesDuringCapture = capturedDropped,
                    autoOptimizeEnabled = settings.autoOptimizeAfterRecording,
                    availableBytes = app.storageManager.getAvailableBytes(),
                    onProgress = { pct, stage ->
                        app.updateTelemetry {
                            it.copy(postProcessProgress = pct, postProcessStatus = stage)
                        }
                        if (pct == 10 || pct == 35 || pct == 60 || pct == 85 || pct == 100) {
                            updateNotification(stage, RecordingState.FINALIZING)
                        }
                    },
                )
                qualitySummary = postResult.summaryLabel
                qualityNote = postResult.detailNote
                if (postResult.mergedSegmentCount > 1 && postResult.optimized) {
                    filesToPersist = listOf(1 to postResult.outputFile)
                    mergedCount = postResult.mergedSegmentCount
                } else if (validFiles.size == 1 && postResult.outputFile.exists()) {
                    filesToPersist = listOf(validFiles.first().first to postResult.outputFile)
                }

                app.diagnosticsLogger.log(
                    errorCode = "OPT-OK-001",
                    severity = "INFO",
                    subsystem = "ENCODER",
                    userMessage = qualitySummary,
                    technicalDetails = postResult.detailNote ?: "action=${postResult.actionTaken.name}",
                )
            }

            for ((idx, file) in filesToPersist) {
                val meta = MediaValidator.validate(file)
                if (!meta.isValid) continue

                val thumbFile = File(app.storageManager.screenshotsDir, "thumb_${sessionId}_$idx.jpg")
                val generatedThumb = MediaValidator.generateThumbnail(file, thumbFile)
                val title = if (filesToPersist.size > 1) "$activeTitle (Part $idx)" else activeTitle

                val mediaId = app.database.mediaDao().insert(
                    MediaItemEntity(
                        sessionId = sessionId,
                        title = title,
                        filePath = file.absolutePath,
                        thumbnailPath = generatedThumb?.absolutePath,
                        mimeType = meta.mimeType,
                        captureMode = CaptureMode.SCREEN.name,
                        durationMs = meta.durationMs,
                        width = meta.width,
                        height = meta.height,
                        fps = meta.fps,
                        bitrateBps = meta.bitrateBps,
                        sizeBytes = meta.sizeBytes,
                        hasAudio = meta.hasAudioTrack,
                        codec = meta.codec,
                        folderName = "Screen",
                        isPrivate = settings.storageMode.name == "PRIVATE",
                        isValidated = true,
                        segmentCount = mergedCount,
                    ),
                )
                savedIds.add(mediaId)

                if (settings.storageMode.name == "PUBLIC") {
                    val uri = app.storageManager.exportToPublicMediaStore(file, title, meta.mimeType)
                    if (uri != null) {
                        app.database.mediaDao().markExported(mediaId, uri.toString())
                    }
                }
            }

            if (savedIds.isNotEmpty()) {
                app.database.sessionDao().markCompleted(sessionId, System.currentTimeMillis())
                app.manifestStore.delete(sessionId)
                app.stateMachine.transition(RecordingState.COMPLETED)
                app.updateTelemetry {
                    it.copy(
                        state = RecordingState.COMPLETED,
                        lastCompletedMediaId = savedIds.first(),
                        postProcessProgress = 100,
                        postProcessStatus = qualitySummary,
                        lastQualitySummary = qualitySummary,
                        lastErrorMessage = qualityNote ?: if (reason.contains("Stopped by user")) null else reason,
                    )
                }
                if (settings.notifyOnCompletion) {
                    runCatching {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        val openIntent = PendingIntent.getActivity(
                            this@ScreenRecordService,
                            10,
                            Intent(this@ScreenRecordService, MainActivity::class.java),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                        val doneNotif = NotificationCompat.Builder(this@ScreenRecordService, CHANNEL_RECOVERY)
                            .setSmallIcon(R.mipmap.ic_launcher)
                            .setContentTitle("Recording Optimized & Saved")
                            .setContentText("$activeTitle • $qualitySummary")
                            .setContentIntent(openIntent)
                            .setAutoCancel(true)
                            .build()
                        nm.notify(NOTIFICATION_ID + 1, doneNotif)
                    }
                }
            } else {
                app.database.sessionDao().updateStatus(sessionId, SessionStatus.FAILED.name, System.currentTimeMillis(), reason)
                app.stateMachine.transition(RecordingState.ERROR)
                app.updateTelemetry {
                    it.copy(
                        state = RecordingState.ERROR,
                        postProcessProgress = 0,
                        postProcessStatus = "",
                        lastErrorCode = "REC-EMPTY-001",
                        lastErrorMessage = "No valid playable segment was produced ($reason).",
                    )
                }
            }

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun failStart(code: String, message: String) {
        app.diagnosticsLogger.log(
            errorCode = code,
            severity = "ERROR",
            subsystem = "PROJECTION",
            userMessage = message,
            correctiveAction = "Review recording configuration and permissions.",
        )
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        app.stateMachine.transition(RecordingState.ERROR)
        app.updateTelemetry {
            it.copy(state = RecordingState.ERROR, lastErrorCode = code, lastErrorMessage = message)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun persistManifest(status: String, width: Int, height: Int, fps: Int, codec: String) {
        val sid = activeSessionId ?: return
        val copy = synchronized(manifestSegments) { manifestSegments.toList() }
        app.manifestStore.write(
            SessionManifest(
                sessionId = sid,
                title = activeTitle,
                mode = CaptureMode.SCREEN.name,
                status = status,
                startedAtMs = System.currentTimeMillis(),
                updatedAtMs = System.currentTimeMillis(),
                targetWidth = width,
                targetHeight = height,
                targetFps = fps,
                codec = codec,
                segments = copy,
            ),
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val p = pipeline ?: return
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        p.resizeVirtualDisplay(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW && pipeline != null) {
            app.updateTelemetry { it.copy(memoryPressureWarning = true) }
            app.diagnosticsLogger.log(
                errorCode = "MEM-LOW-001",
                severity = "WARNING",
                subsystem = "ENCODER",
                userMessage = "Device memory pressure detected during active recording.",
                correctiveAction = "Avoid opening heavy apps; finalized segments remain safe.",
            )
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Recording keeps running in the foreground service with notification controls.
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMicPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.RECORD_AUDIO,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMicPerm) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            runCatching {
                startForeground(NOTIFICATION_ID, notification, type)
            }.onFailure {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CaptureStudio::RecordingWakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4 * 60 * 60 * 1000L) // bounded 4-hour safety cap
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    private fun updateNotification(content: String, state: RecordingState) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(content, state))
    }

    private fun buildNotification(content: String, state: RecordingState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_RECORDING)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Red T-Rex Recorder")
            .setContentText(content)
            .setContentIntent(openIntent)
            .setOngoing(state == RecordingState.RECORDING || state == RecordingState.PAUSED)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (state == RecordingState.RECORDING) {
            builder.addAction(0, getString(R.string.action_pause), serviceActionIntent(ACTION_PAUSE, 1))
            builder.addAction(0, getString(R.string.action_screenshot), serviceActionIntent(ACTION_SCREENSHOT, 2))
            builder.addAction(0, getString(R.string.action_stop), serviceActionIntent(ACTION_STOP, 3))
        } else if (state == RecordingState.PAUSED) {
            builder.addAction(0, getString(R.string.action_resume), serviceActionIntent(ACTION_RESUME, 4))
            builder.addAction(0, getString(R.string.action_stop), serviceActionIntent(ACTION_STOP, 3))
        }
        return builder.build()
    }

    private fun serviceActionIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, ScreenRecordService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val recChannel = NotificationChannel(
                CHANNEL_RECORDING,
                getString(R.string.notif_channel_recording_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = getString(R.string.notif_channel_recording_desc) }
            val recovChannel = NotificationChannel(
                CHANNEL_RECOVERY,
                getString(R.string.notif_channel_recovery_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = getString(R.string.notif_channel_recovery_desc) }
            nm.createNotificationChannel(recChannel)
            nm.createNotificationChannel(recovChannel)
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        healthMonitorJob?.cancel()
        startJob?.cancel()
        releaseWakeLock()
        if (pipeline == null && app.stateMachine.current != RecordingState.COMPLETED) {
            stopService(Intent(applicationContext, FloatingControlService::class.java))
        }
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_RECORDING = "capture_studio_recording"
        const val CHANNEL_RECOVERY = "capture_studio_recovery"
        const val NOTIFICATION_ID = 4102

        const val ACTION_START = "com.example.action.RECORD_START"
        const val ACTION_PAUSE = "com.example.action.RECORD_PAUSE"
        const val ACTION_RESUME = "com.example.action.RECORD_RESUME"
        const val ACTION_STOP = "com.example.action.RECORD_STOP"
        const val ACTION_SCREENSHOT = "com.example.action.RECORD_SCREENSHOT"
        const val ACTION_TOGGLE_MIC = "com.example.action.RECORD_TOGGLE_MIC"

        const val EXTRA_CUSTOM_NAME = "extra_custom_name"
        const val EXTRA_COUNTDOWN_SEC = "extra_countdown_sec"

        @Volatile
        private var activeInstance: ScreenRecordService? = null

        private val mainHandler = Handler(Looper.getMainLooper())

        /**
         * Dispatches a recording action reliably from any UI, notification, or floating overlay.
         * Uses the live in-process service instance first so Android 8-15 background startService()
         * restrictions can never block the red Stop button or quick controls.
         */
        fun dispatchAction(context: Context, action: String): Boolean {
            val instance = activeInstance
            if (instance != null) {
                mainHandler.post { instance.executeAction(action) }
                return true
            }
            return runCatching {
                context.startService(Intent(context, ScreenRecordService::class.java).setAction(action))
                true
            }.getOrDefault(false)
        }

        fun isServiceActive(): Boolean = activeInstance != null
    }
}
