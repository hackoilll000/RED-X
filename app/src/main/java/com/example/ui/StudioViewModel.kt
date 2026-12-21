package com.example.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CaptureStudioApp
import com.example.core.data.DiagnosticEventEntity
import com.example.core.data.MediaCollectionEntity
import com.example.core.data.MediaItemEntity
import com.example.core.data.StudioSettings
import com.example.core.media.AudioLevelSnapshot
import com.example.core.media.DeviceCapabilityInspector
import com.example.core.media.EditExportRequest
import com.example.core.media.EditExportState
import com.example.core.media.MediaValidator
import com.example.core.media.StandaloneAudioRecorder
import com.example.core.media.VideoEditEngine
import com.example.core.model.ConfigValidationResult
import com.example.core.model.EncoderCapability
import com.example.core.model.LiveTelemetry
import com.example.core.model.OrientationLock
import com.example.core.model.RecoverableSession
import com.example.core.model.RecordingProfileId
import com.example.core.model.StorageMode
import com.example.core.model.StorageStats
import com.example.core.model.VideoCodecType
import com.example.core.model.AudioSourceType
import com.example.core.model.CaptureMode
import com.example.core.permissions.PermissionHelper
import com.example.core.permissions.PermissionSnapshot
import com.example.core.reliability.BatteryAndOemHelper
import com.example.core.reliability.OemBatteryGuidance
import com.example.service.ScreenRecordService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    val app: CaptureStudioApp = application as CaptureStudioApp

    val settings: StateFlow<StudioSettings> = app.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, StudioSettings())

    val mediaItems: StateFlow<List<MediaItemEntity>> = app.database.mediaDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val collections: StateFlow<List<MediaCollectionEntity>> = app.database.collectionDao().observeCollections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val diagnostics: StateFlow<List<DiagnosticEventEntity>> = app.diagnosticsLogger.observeEvents()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val telemetry: StateFlow<LiveTelemetry> = app.telemetry

    val recoverableSessions: StateFlow<List<RecoverableSession>> = app.reliabilityManager.recoverableSessions

    private val _permissions = MutableStateFlow(PermissionHelper.snapshot(application))
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _encoders = MutableStateFlow<List<EncoderCapability>>(emptyList())
    val encoders: StateFlow<List<EncoderCapability>> = _encoders.asStateFlow()

    val validationResult: StateFlow<ConfigValidationResult> = combine(settings, _encoders) { s, enc ->
        DeviceCapabilityInspector.validateConfig(s.toVideoConfig(), enc)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        DeviceCapabilityInspector.validateConfig(StudioSettings().toVideoConfig(), emptyList()),
    )

    private val _storageStats = MutableStateFlow(
        StorageStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    )
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _oemGuidance = MutableStateFlow(BatteryAndOemHelper.inspect(application))
    val oemGuidance: StateFlow<OemBatteryGuidance> = _oemGuidance.asStateFlow()

    private val _recommendedPreset = MutableStateFlow(
        com.example.core.reliability.DevicePerformanceOptimizer.evaluate(app, app.storageManager.getAvailableBytes()),
    )
    val recommendedPreset: StateFlow<com.example.core.reliability.RecommendedDevicePreset> = _recommendedPreset.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    // Standalone Audio Recorder state
    private var audioRecorder: StandaloneAudioRecorder? = null
    private var audioOutputFile: File? = null
    private val _audioRecording = MutableStateFlow(false)
    val audioRecording: StateFlow<Boolean> = _audioRecording.asStateFlow()
    private val _audioPaused = MutableStateFlow(false)
    val audioPaused: StateFlow<Boolean> = _audioPaused.asStateFlow()
    private val _audioDurationMs = MutableStateFlow(0L)
    val audioDurationMs: StateFlow<Long> = _audioDurationMs.asStateFlow()
    private val _audioLevel = MutableStateFlow(AudioLevelSnapshot(-60f, false, false, "Ready"))
    val audioLevel: StateFlow<AudioLevelSnapshot> = _audioLevel.asStateFlow()

    // Video Editor state
    private val editEngine = VideoEditEngine(application)
    private val _editState = MutableStateFlow<EditExportState>(EditExportState.Idle)
    val editState: StateFlow<EditExportState> = _editState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            _encoders.value = DeviceCapabilityInspector.listVideoEncoders()
            refreshStorageStats()
            app.reliabilityManager.scanForRecoverableSessions()
        }
        viewModelScope.launch {
            settings.collect { s ->
                app.diagnosticsLogger.loggingEnabled = s.diagnosticLoggingEnabled
            }
        }
    }

    fun refreshPermissions() {
        _permissions.value = PermissionHelper.snapshot(app)
        _oemGuidance.value = BatteryAndOemHelper.inspect(app)
    }

    fun refreshStorageStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val all = app.database.mediaDao().getAllSnapshot()
            val knownPaths = (all.map { it.filePath } + all.mapNotNull { it.thumbnailPath }).toSet()
            _storageStats.value = app.storageManager.computeStats(knownPaths, all)
            _recommendedPreset.value = com.example.core.reliability.DevicePerformanceOptimizer.evaluate(
                app,
                app.storageManager.getAvailableBytes(),
            )
        }
    }

    fun applyRecommendedPreset() = viewModelScope.launch {
        val p = _recommendedPreset.value
        app.settingsRepository.updateVideoConfig(
            width = p.width,
            height = p.height,
            fps = p.fps,
            bitrateMbps = p.bitrateMbps,
            codec = p.codec,
            preferHardwareEncoder = true,
        )
        app.settingsRepository.updateAudioConfig(
            channels = p.audioChannels,
            bitrateKbps = p.audioBitrateKbps,
        )
        app.settingsRepository.updateStorageConfig(
            segmentDurationSec = p.segmentDurationSec,
            minFreeSpaceMb = p.minFreeSpaceMb,
        )
        showStatus("Applied ${p.tierName} (${p.height}p${p.fps} @ ${p.bitrateMbps} Mbps)")
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun showStatus(msg: String) {
        _statusMessage.value = msg
    }

    // Settings updates
    fun completeOnboarding() = viewModelScope.launch {
        app.settingsRepository.completeOnboarding()
    }

    fun applyProfile(profile: RecordingProfileId) = viewModelScope.launch {
        app.settingsRepository.applyProfile(profile)
        showStatus("Profile applied: ${profile.displayName}")
    }

    fun updateVideo(
        width: Int? = null,
        height: Int? = null,
        fps: Int? = null,
        bitrateMbps: Int? = null,
        codec: VideoCodecType? = null,
        keyframeIntervalSec: Int? = null,
        orientationLock: OrientationLock? = null,
        preferHardwareEncoder: Boolean? = null,
    ) = viewModelScope.launch {
        app.settingsRepository.updateVideoConfig(width, height, fps, bitrateMbps, codec, keyframeIntervalSec, orientationLock, preferHardwareEncoder)
    }

    fun updateAudio(
        source: AudioSourceType? = null,
        sampleRateHz: Int? = null,
        channels: Int? = null,
        bitrateKbps: Int? = null,
    ) = viewModelScope.launch {
        app.settingsRepository.updateAudioConfig(source, sampleRateHz, channels, bitrateKbps)
    }

    fun updateStorage(
        mode: StorageMode? = null,
        segmentDurationSec: Int? = null,
        minFreeSpaceMb: Int? = null,
        maxFileSizeMb: Int? = null,
    ) = viewModelScope.launch {
        app.settingsRepository.updateStorageConfig(mode, segmentDurationSec, minFreeSpaceMb, maxFileSizeMb)
    }

    val floatingOverlayRunning: StateFlow<Boolean> = com.example.service.FloatingControlService.isRunning

    fun toggleFloatingOverlay() {
        if (!PermissionHelper.snapshot(app).overlayGranted) {
            showStatus("Grant 'Display over other apps' permission first")
            return
        }
        if (floatingOverlayRunning.value) {
            com.example.service.FloatingControlService.stop(app)
            showStatus("Floating overlay hidden")
        } else {
            val started = com.example.service.FloatingControlService.start(app)
            showStatus(if (started) "Floating overlay active on screen" else "Could not start overlay")
        }
    }

    fun updateGeneral(
        countdownSec: Int? = null,
        floatingEnabled: Boolean? = null,
        floatingOpacity: Float? = null,
        floatingScale: Float? = null,
        floatingShowShot: Boolean? = null,
        floatingShowPause: Boolean? = null,
        floatingShowTimer: Boolean? = null,
        floatingShowMicToggle: Boolean? = null,
        floatingShowOpenApp: Boolean? = null,
        floatingShowClose: Boolean? = null,
        floatingShowFps: Boolean? = null,
        floatingLayout: String? = null,
        floatingTheme: String? = null,
        floatingSnapToEdge: Boolean? = null,
        floatingAutoDim: Boolean? = null,
        touchIndicatorHint: Boolean? = null,
        namingTemplate: String? = null,
        themeMode: String? = null,
        diagnosticLogging: Boolean? = null,
        notifyCompletion: Boolean? = null,
    ) = viewModelScope.launch {
        app.settingsRepository.updateGeneralConfig(
            countdownSec, floatingEnabled, floatingOpacity, floatingScale,
            floatingShowShot, floatingShowPause, floatingShowTimer,
            floatingShowMicToggle, floatingShowOpenApp, floatingShowClose,
            floatingShowFps, floatingLayout, floatingTheme,
            floatingSnapToEdge, floatingAutoDim,
            touchIndicatorHint, namingTemplate, themeMode, diagnosticLogging, notifyCompletion,
        )
    }

    fun updateCameraFeatures(
        facecamEnabled: Boolean? = null,
        cameraModeEnabled: Boolean? = null,
    ) = viewModelScope.launch {
        app.settingsRepository.updateCameraFeatureConfig(facecamEnabled, cameraModeEnabled)
        if (facecamEnabled == false) {
            com.example.service.FacecamOverlayService.stop(app)
            showStatus("Facecam overlay disabled")
        } else if (facecamEnabled == true) {
            showStatus("Facecam overlay enabled")
        }
    }

    fun updateAfterStart(
        action: String,
        targetPackage: String = "",
        targetLabel: String = "",
    ) = viewModelScope.launch {
        app.settingsRepository.updateAfterStartConfig(action, targetPackage, targetLabel)
        val label = when (action) {
            "home" -> "Auto-redirect: Home screen"
            "app" -> if (targetLabel.isNotBlank()) "Auto-redirect: $targetLabel" else "Auto-redirect: Selected app"
            else -> "Stay in Red T-Rex Recorder on start"
        }
        showStatus(label)
    }

    fun updateQualityEnhancement(
        autoOptimizeAfterRecording: Boolean? = null,
        audioNoiseSuppression: Boolean? = null,
        audioVoiceEnhance: Boolean? = null,
    ) = viewModelScope.launch {
        app.settingsRepository.updateQualityEnhancementConfig(
            autoOptimizeAfterRecording = autoOptimizeAfterRecording,
            audioNoiseSuppression = audioNoiseSuppression,
            audioVoiceEnhance = audioVoiceEnhance,
        )
    }

    // Screen Recording service commands
    fun launchScreenRecording(resultCode: Int, data: Intent, customName: String, countdownSec: Int) {
        app.setPendingProjectionConsent(resultCode, data)
        val intent = Intent(app, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_START
            putExtra(ScreenRecordService.EXTRA_CUSTOM_NAME, customName)
            putExtra(ScreenRecordService.EXTRA_COUNTDOWN_SEC, countdownSec)
        }
        androidx.core.content.ContextCompat.startForegroundService(app, intent)
    }

    fun pauseScreenRecording() {
        ScreenRecordService.dispatchAction(app, ScreenRecordService.ACTION_PAUSE)
    }

    fun resumeScreenRecording() {
        ScreenRecordService.dispatchAction(app, ScreenRecordService.ACTION_RESUME)
    }

    fun stopScreenRecording() {
        ScreenRecordService.dispatchAction(app, ScreenRecordService.ACTION_STOP)
    }

    fun screenshotScreenRecording() {
        ScreenRecordService.dispatchAction(app, ScreenRecordService.ACTION_SCREENSHOT)
        showStatus("Capturing screenshot...")
    }

    fun resetRecordingState() {
        if (!app.stateMachine.isActiveSession()) {
            app.stateMachine.forceResetToIdle()
            app.updateTelemetry { it.copy(state = com.example.core.model.RecordingState.IDLE, lastErrorMessage = null) }
        }
    }

    // CameraX recording registration
    fun registerCameraRecording(file: File, customTitle: String, onSaved: (Long?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val meta = MediaValidator.validate(file)
            if (!meta.isValid) {
                app.diagnosticsLogger.log(
                    errorCode = "CAM-VAL-001",
                    severity = "ERROR",
                    subsystem = "CAMERA",
                    userMessage = "Camera video failed integrity check: ${meta.reason}",
                    technicalDetails = file.absolutePath,
                )
                withContext(Dispatchers.Main) {
                    showStatus("Recording invalid: ${meta.reason}")
                    onSaved(null)
                }
                return@launch
            }
            val sessionId = "CAM_${UUID.randomUUID().toString().take(8)}"
            val thumb = MediaValidator.generateThumbnail(file, File(app.storageManager.screenshotsDir, "thumb_$sessionId.jpg"))
            val id = app.database.mediaDao().insert(
                MediaItemEntity(
                    sessionId = sessionId,
                    title = customTitle,
                    filePath = file.absolutePath,
                    thumbnailPath = thumb?.absolutePath,
                    mimeType = meta.mimeType,
                    captureMode = CaptureMode.CAMERA.name,
                    durationMs = meta.durationMs,
                    width = meta.width,
                    height = meta.height,
                    fps = meta.fps,
                    bitrateBps = meta.bitrateBps,
                    sizeBytes = meta.sizeBytes,
                    hasAudio = meta.hasAudioTrack,
                    codec = meta.codec,
                    folderName = "Camera",
                    isPrivate = settings.value.storageMode == StorageMode.PRIVATE,
                    isValidated = true,
                ),
            )
            if (settings.value.storageMode == StorageMode.PUBLIC) {
                app.storageManager.exportToPublicMediaStore(file, customTitle, meta.mimeType)?.let { uri ->
                    app.database.mediaDao().markExported(id, uri.toString())
                }
            }
            refreshStorageStats()
            withContext(Dispatchers.Main) {
                showStatus("Camera clip verified and saved")
                onSaved(id)
            }
        }
    }

    // Standalone Audio Recorder
    fun startAudioRecording(customName: String) {
        if (_audioRecording.value) return
        val s = settings.value
        val audioCfg = s.toAudioConfig().copy(
            source = if (s.audioSource == AudioSourceType.MUTED) AudioSourceType.MIC else s.audioSource,
        )
        val fileName = customName.ifBlank { app.storageManager.buildRecordingName(s.namingTemplate, "AUD") }
        val file = File(app.storageManager.recordingsDir, "audio_${UUID.randomUUID().toString().take(6)}/$fileName.m4a")
        audioOutputFile = file

        val rec = StandaloneAudioRecorder(
            config = audioCfg,
            outputFile = file,
            enableNoiseSuppression = s.audioNoiseSuppression,
            enableVoiceEnhance = s.audioVoiceEnhance,
            onMeterUpdate = { _audioLevel.value = it },
            onDurationUpdate = { _audioDurationMs.value = it },
        )
        val res = rec.start()
        if (res.isSuccess) {
            audioRecorder = rec
            _audioRecording.value = true
            _audioPaused.value = false
            _audioDurationMs.value = 0L
        } else {
            showStatus(res.exceptionOrNull()?.message ?: "Could not start audio recorder")
        }
    }

    fun togglePauseAudioRecording() {
        val rec = audioRecorder ?: return
        val next = !_audioPaused.value
        rec.setPaused(next)
        _audioPaused.value = next
    }

    fun stopAudioRecording(titleHint: String = "") {
        val rec = audioRecorder ?: return
        val file = audioOutputFile
        audioRecorder = null
        _audioRecording.value = false
        _audioPaused.value = false

        viewModelScope.launch(Dispatchers.IO) {
            rec.stopAndJoin()
            if (file != null) {
                val meta = MediaValidator.validate(file)
                if (meta.isValid) {
                    app.database.mediaDao().insert(
                        MediaItemEntity(
                            sessionId = "AUD_${UUID.randomUUID().toString().take(6)}",
                            title = titleHint.ifBlank { file.nameWithoutExtension },
                            filePath = file.absolutePath,
                            mimeType = "audio/mp4",
                            captureMode = CaptureMode.AUDIO.name,
                            durationMs = meta.durationMs,
                            sizeBytes = meta.sizeBytes,
                            hasAudio = true,
                            codec = "AAC",
                            folderName = "Audio",
                            isPrivate = true,
                            isValidated = true,
                        ),
                    )
                    refreshStorageStats()
                    showStatus("Audio recording saved (${file.name})")
                } else {
                    showStatus("Audio check failed: ${meta.reason}")
                }
            }
            _audioLevel.value = AudioLevelSnapshot(-60f, false, false, "Ready")
        }
    }

    // Library operations
    fun renameMedia(id: Long, newTitle: String) = viewModelScope.launch {
        if (newTitle.isNotBlank()) {
            app.database.mediaDao().rename(id, newTitle.trim())
            showStatus("Renamed successfully")
        }
    }

    fun toggleFavorite(item: MediaItemEntity) = viewModelScope.launch {
        app.database.mediaDao().setFavorite(item.id, !item.isFavorite)
    }

    fun moveToFolder(id: Long, folder: String) = viewModelScope.launch {
        app.database.mediaDao().moveToFolder(id, folder)
        showStatus("Moved to $folder")
    }

    fun createCollection(name: String) = viewModelScope.launch {
        if (name.isNotBlank()) {
            app.database.collectionDao().insertCollection(MediaCollectionEntity(name = name.trim()))
            showStatus("Collection created")
        }
    }

    fun deleteMediaSafely(item: MediaItemEntity, deleteUnderlyingFile: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        app.database.mediaDao().deleteById(item.id)
        if (deleteUnderlyingFile) {
            app.storageManager.deleteFileSafely(item.filePath)
            item.thumbnailPath?.let { app.storageManager.deleteFileSafely(it) }
        }
        refreshStorageStats()
        showStatus("Removed '${item.title}'")
    }

    fun exportToGallery(item: MediaItemEntity) = viewModelScope.launch(Dispatchers.IO) {
        val uri = app.storageManager.exportToPublicMediaStore(File(item.filePath), item.title, item.mimeType)
        if (uri != null) {
            app.database.mediaDao().markExported(item.id, uri.toString())
            showStatus("Exported to public MediaStore (original kept safe)")
        } else {
            showStatus("Export failed. Check available storage and permissions.")
        }
    }

    // Video Editor
    fun runVideoExport(sourceItem: MediaItemEntity, request: EditExportRequest, label: String) {
        _editState.value = EditExportState.Running(0, "Preparing export...")
        editEngine.startExport(request) { state ->
            _editState.value = state
            if (state is EditExportState.Success) {
                viewModelScope.launch(Dispatchers.IO) {
                    val meta = MediaValidator.validate(state.outputFile)
                    val thumb = if (!request.extractAudioOnly && meta.hasVideoTrack) {
                        MediaValidator.generateThumbnail(
                            state.outputFile,
                            File(app.storageManager.screenshotsDir, "thumb_exp_${System.currentTimeMillis()}.jpg"),
                        )
                    } else null
                    app.database.mediaDao().insert(
                        MediaItemEntity(
                            sessionId = "EXP_${UUID.randomUUID().toString().take(6)}",
                            title = label,
                            filePath = state.outputFile.absolutePath,
                            thumbnailPath = thumb?.absolutePath,
                            mimeType = meta.mimeType,
                            captureMode = if (request.extractAudioOnly) "AUDIO" else "EXPORT",
                            durationMs = meta.durationMs,
                            width = meta.width,
                            height = meta.height,
                            fps = meta.fps,
                            bitrateBps = meta.bitrateBps,
                            sizeBytes = meta.sizeBytes,
                            hasAudio = meta.hasAudioTrack,
                            codec = meta.codec,
                            folderName = "Exports",
                            isPrivate = true,
                            isValidated = meta.isValid,
                        ),
                    )
                    refreshStorageStats()
                }
            }
        }
    }

    fun cancelVideoExport() {
        editEngine.cancel { _editState.value = it }
    }

    fun resetEditState() {
        _editState.value = EditExportState.Idle
    }

    // Storage actions
    fun cleanTempFiles() = viewModelScope.launch(Dispatchers.IO) {
        val count = app.storageManager.cleanTempDirectory()
        refreshStorageStats()
        showStatus("Cleaned $count temporary item(s)")
    }

    // Recovery actions
    fun scanRecovery() = viewModelScope.launch {
        val found = app.reliabilityManager.scanForRecoverableSessions()
        showStatus(if (found.isEmpty()) "All recording sessions finalized cleanly" else "Found ${found.size} unfinished session(s)")
    }

    fun recoverSession(session: RecoverableSession) = viewModelScope.launch {
        val n = app.reliabilityManager.recoverValidSegments(session)
        refreshStorageStats()
        showStatus(if (n > 0) "Recovered $n verified clip(s)" else "No valid playable clips found")
    }

    fun discardRecovery(session: RecoverableSession, deleteCorrupt: Boolean) = viewModelScope.launch {
        app.reliabilityManager.discardSession(session, deleteCorrupt)
        refreshStorageStats()
        showStatus("Session cleared from recovery queue")
    }

    // Diagnostics
    fun clearDiagnostics() = viewModelScope.launch(Dispatchers.IO) {
        app.diagnosticsLogger.clear()
        showStatus("Diagnostic log cleared")
    }

    fun exportDiagnosticReport(onReady: (File) -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        val file = app.diagnosticsLogger.exportReportFile()
        withContext(Dispatchers.Main) { onReady(file) }
    }

    fun refreshEncoders() = viewModelScope.launch(Dispatchers.IO) {
        _encoders.value = DeviceCapabilityInspector.listVideoEncoders()
    }
}
