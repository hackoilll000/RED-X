package com.example.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.AudioConfig
import com.example.core.model.AudioSourceType
import com.example.core.model.OrientationLock
import com.example.core.model.RecordingProfileId
import com.example.core.model.StorageMode
import com.example.core.model.VideoCodecType
import com.example.core.model.VideoConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(name = "capture_studio_settings")

data class StudioSettings(
    val onboardingCompleted: Boolean = false,
    val profileId: RecordingProfileId = RecordingProfileId.HIGH_QUALITY,
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 60,
    val videoBitrateMbps: Int = 12,
    val codec: VideoCodecType = VideoCodecType.H264,
    val keyframeIntervalSec: Int = 2,
    val orientationLock: OrientationLock = OrientationLock.AUTO,
    val preferHardwareEncoder: Boolean = true,
    val audioSource: AudioSourceType = AudioSourceType.MIC,
    val audioSampleRateHz: Int = 48_000,
    val audioChannels: Int = 2,
    val audioBitrateKbps: Int = 192,
    val storageMode: StorageMode = StorageMode.PRIVATE,
    val segmentDurationSec: Int = 300, // 5 min safe independent segments
    val minFreeSpaceMb: Int = 512,
    val maxFileSizeMb: Int = 0, // 0 = unlimited (segmented)
    val countdownSec: Int = 3,
    val floatingControlsEnabled: Boolean = true,
    val floatingOpacity: Float = 0.92f,
    val floatingSizeScale: Float = 1.0f,
    val floatingShowScreenshot: Boolean = true,
    val floatingShowPause: Boolean = true,
    val floatingShowTimer: Boolean = true,
    val floatingShowMicToggle: Boolean = true,
    val floatingShowOpenApp: Boolean = true,
    val floatingShowClose: Boolean = true,
    val floatingShowFps: Boolean = false,
    val floatingLayout: String = "horizontal", // horizontal, vertical, compact
    val floatingTheme: String = "studio_dark", // studio_dark, glass_dark, teal_accent, crimson_pro, light_pill
    val floatingSnapToEdge: Boolean = true,
    val floatingAutoDim: Boolean = false,
    val showTouchIndicatorsHint: Boolean = false,
    val namingTemplate: String = "CS_{date}_{time}",
    val themeMode: String = "dark", // dark, light, system
    val diagnosticLoggingEnabled: Boolean = true,
    val notifyOnCompletion: Boolean = true,
    val languageCode: String = "en",
    val facecamEnabled: Boolean = true,
    val cameraModeEnabled: Boolean = true,
    val afterStartAction: String = "home", // none, home, app
    val afterStartTargetPackage: String = "",
    val afterStartTargetLabel: String = "",
    val autoOptimizeAfterRecording: Boolean = true,
    val audioNoiseSuppression: Boolean = true,
    val audioVoiceEnhance: Boolean = true,
) {
    fun toVideoConfig(): VideoConfig = VideoConfig(
        width = width,
        height = height,
        fps = fps,
        bitrateBps = videoBitrateMbps * 1_000_000,
        codec = codec,
        keyframeIntervalSec = keyframeIntervalSec,
        orientationLock = orientationLock,
        preferHardwareEncoder = preferHardwareEncoder,
    )

    fun toAudioConfig(): AudioConfig = AudioConfig(
        source = audioSource,
        sampleRateHz = audioSampleRateHz,
        channels = audioChannels,
        bitrateBps = audioBitrateKbps * 1000,
    )
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val PROFILE_ID = stringPreferencesKey("profile_id")
        val WIDTH = intPreferencesKey("width")
        val HEIGHT = intPreferencesKey("height")
        val FPS = intPreferencesKey("fps")
        val VIDEO_BITRATE_MBPS = intPreferencesKey("video_bitrate_mbps")
        val CODEC = stringPreferencesKey("codec")
        val KEYFRAME_INTERVAL = intPreferencesKey("keyframe_interval")
        val ORIENTATION_LOCK = stringPreferencesKey("orientation_lock")
        val PREFER_HW_ENCODER = booleanPreferencesKey("prefer_hw_encoder")
        val AUDIO_SOURCE = stringPreferencesKey("audio_source")
        val AUDIO_SAMPLE_RATE = intPreferencesKey("audio_sample_rate")
        val AUDIO_CHANNELS = intPreferencesKey("audio_channels")
        val AUDIO_BITRATE_KBPS = intPreferencesKey("audio_bitrate_kbps")
        val STORAGE_MODE = stringPreferencesKey("storage_mode")
        val SEGMENT_DURATION_SEC = intPreferencesKey("segment_duration_sec")
        val MIN_FREE_SPACE_MB = intPreferencesKey("min_free_space_mb")
        val MAX_FILE_SIZE_MB = intPreferencesKey("max_file_size_mb")
        val COUNTDOWN_SEC = intPreferencesKey("countdown_sec")
        val FLOATING_ENABLED = booleanPreferencesKey("floating_enabled")
        val FLOATING_OPACITY = floatPreferencesKey("floating_opacity")
        val FLOATING_SCALE = floatPreferencesKey("floating_scale")
        val FLOATING_SHOW_SHOT = booleanPreferencesKey("floating_show_shot")
        val FLOATING_SHOW_PAUSE = booleanPreferencesKey("floating_show_pause")
        val FLOATING_SHOW_TIMER = booleanPreferencesKey("floating_show_timer")
        val FLOATING_SHOW_MIC = booleanPreferencesKey("floating_show_mic")
        val FLOATING_SHOW_OPEN_APP = booleanPreferencesKey("floating_show_open_app")
        val FLOATING_SHOW_CLOSE = booleanPreferencesKey("floating_show_close")
        val FLOATING_SHOW_FPS = booleanPreferencesKey("floating_show_fps")
        val FLOATING_LAYOUT = stringPreferencesKey("floating_layout")
        val FLOATING_THEME = stringPreferencesKey("floating_theme")
        val FLOATING_SNAP_EDGE = booleanPreferencesKey("floating_snap_edge")
        val FLOATING_AUTO_DIM = booleanPreferencesKey("floating_auto_dim")
        val TOUCH_INDICATOR_HINT = booleanPreferencesKey("touch_indicator_hint")
        val NAMING_TEMPLATE = stringPreferencesKey("naming_template")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DIAGNOSTIC_LOGGING = booleanPreferencesKey("diagnostic_logging")
        val NOTIFY_COMPLETION = booleanPreferencesKey("notify_completion")
        val LANGUAGE_CODE = stringPreferencesKey("language_code")
        val FACECAM_ENABLED = booleanPreferencesKey("facecam_enabled")
        val CAMERA_MODE_ENABLED = booleanPreferencesKey("camera_mode_enabled")
        val AFTER_START_ACTION = stringPreferencesKey("after_start_action")
        val AFTER_START_TARGET_PKG = stringPreferencesKey("after_start_target_pkg")
        val AFTER_START_TARGET_LABEL = stringPreferencesKey("after_start_target_label")
        val AUTO_OPTIMIZE_AFTER_RECORDING = booleanPreferencesKey("auto_optimize_after_recording")
        val AUDIO_NOISE_SUPPRESSION = booleanPreferencesKey("audio_noise_suppression")
        val AUDIO_VOICE_ENHANCE = booleanPreferencesKey("audio_voice_enhance")
    }

    val settingsFlow: Flow<StudioSettings> = context.studioDataStore.data.map { p ->
        StudioSettings(
            onboardingCompleted = p[Keys.ONBOARDING_COMPLETED] ?: false,
            profileId = runCatching { RecordingProfileId.valueOf(p[Keys.PROFILE_ID] ?: "") }
                .getOrDefault(RecordingProfileId.HIGH_QUALITY),
            width = p[Keys.WIDTH] ?: 1920,
            height = p[Keys.HEIGHT] ?: 1080,
            fps = p[Keys.FPS] ?: 60,
            videoBitrateMbps = p[Keys.VIDEO_BITRATE_MBPS] ?: 12,
            codec = runCatching { VideoCodecType.valueOf(p[Keys.CODEC] ?: "") }
                .getOrDefault(VideoCodecType.H264),
            keyframeIntervalSec = p[Keys.KEYFRAME_INTERVAL] ?: 2,
            orientationLock = runCatching { OrientationLock.valueOf(p[Keys.ORIENTATION_LOCK] ?: "") }
                .getOrDefault(OrientationLock.AUTO),
            preferHardwareEncoder = p[Keys.PREFER_HW_ENCODER] ?: true,
            audioSource = runCatching { AudioSourceType.valueOf(p[Keys.AUDIO_SOURCE] ?: "") }
                .getOrDefault(AudioSourceType.MIC),
            audioSampleRateHz = p[Keys.AUDIO_SAMPLE_RATE] ?: 48_000,
            audioChannels = p[Keys.AUDIO_CHANNELS] ?: 2,
            audioBitrateKbps = p[Keys.AUDIO_BITRATE_KBPS] ?: 192,
            storageMode = runCatching { StorageMode.valueOf(p[Keys.STORAGE_MODE] ?: "") }
                .getOrDefault(StorageMode.PRIVATE),
            segmentDurationSec = p[Keys.SEGMENT_DURATION_SEC] ?: 300,
            minFreeSpaceMb = p[Keys.MIN_FREE_SPACE_MB] ?: 512,
            maxFileSizeMb = p[Keys.MAX_FILE_SIZE_MB] ?: 0,
            countdownSec = p[Keys.COUNTDOWN_SEC] ?: 3,
            floatingControlsEnabled = p[Keys.FLOATING_ENABLED] ?: true,
            floatingOpacity = p[Keys.FLOATING_OPACITY] ?: 0.92f,
            floatingSizeScale = p[Keys.FLOATING_SCALE] ?: 1.0f,
            floatingShowScreenshot = p[Keys.FLOATING_SHOW_SHOT] ?: true,
            floatingShowPause = p[Keys.FLOATING_SHOW_PAUSE] ?: true,
            floatingShowTimer = p[Keys.FLOATING_SHOW_TIMER] ?: true,
            floatingShowMicToggle = p[Keys.FLOATING_SHOW_MIC] ?: true,
            floatingShowOpenApp = p[Keys.FLOATING_SHOW_OPEN_APP] ?: true,
            floatingShowClose = p[Keys.FLOATING_SHOW_CLOSE] ?: true,
            floatingShowFps = p[Keys.FLOATING_SHOW_FPS] ?: false,
            floatingLayout = p[Keys.FLOATING_LAYOUT] ?: "horizontal",
            floatingTheme = p[Keys.FLOATING_THEME] ?: "studio_dark",
            floatingSnapToEdge = p[Keys.FLOATING_SNAP_EDGE] ?: true,
            floatingAutoDim = p[Keys.FLOATING_AUTO_DIM] ?: false,
            showTouchIndicatorsHint = p[Keys.TOUCH_INDICATOR_HINT] ?: false,
            namingTemplate = p[Keys.NAMING_TEMPLATE] ?: "CS_{date}_{time}",
            themeMode = p[Keys.THEME_MODE] ?: "dark",
            diagnosticLoggingEnabled = p[Keys.DIAGNOSTIC_LOGGING] ?: true,
            notifyOnCompletion = p[Keys.NOTIFY_COMPLETION] ?: true,
            languageCode = p[Keys.LANGUAGE_CODE] ?: "en",
            facecamEnabled = p[Keys.FACECAM_ENABLED] ?: true,
            cameraModeEnabled = p[Keys.CAMERA_MODE_ENABLED] ?: true,
            afterStartAction = p[Keys.AFTER_START_ACTION] ?: "home",
            afterStartTargetPackage = p[Keys.AFTER_START_TARGET_PKG] ?: "",
            afterStartTargetLabel = p[Keys.AFTER_START_TARGET_LABEL] ?: "",
            autoOptimizeAfterRecording = p[Keys.AUTO_OPTIMIZE_AFTER_RECORDING] ?: true,
            audioNoiseSuppression = p[Keys.AUDIO_NOISE_SUPPRESSION] ?: true,
            audioVoiceEnhance = p[Keys.AUDIO_VOICE_ENHANCE] ?: true,
        )
    }

    suspend fun completeOnboarding() {
        context.studioDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = true }
    }

    suspend fun applyProfile(profile: RecordingProfileId) {
        context.studioDataStore.edit {
            it[Keys.PROFILE_ID] = profile.name
            if (profile != RecordingProfileId.CUSTOM) {
                it[Keys.WIDTH] = profile.width
                it[Keys.HEIGHT] = profile.height
                it[Keys.FPS] = profile.fps
                it[Keys.VIDEO_BITRATE_MBPS] = profile.videoBitrateMbps
                it[Keys.CODEC] = profile.codec.name
                it[Keys.AUDIO_BITRATE_KBPS] = profile.audioBitrateKbps
                it[Keys.KEYFRAME_INTERVAL] = profile.keyframeIntervalSec
            }
        }
    }

    suspend fun updateVideoConfig(
        width: Int? = null,
        height: Int? = null,
        fps: Int? = null,
        bitrateMbps: Int? = null,
        codec: VideoCodecType? = null,
        keyframeIntervalSec: Int? = null,
        orientationLock: OrientationLock? = null,
        preferHardwareEncoder: Boolean? = null,
    ) {
        context.studioDataStore.edit {
            width?.let { v -> it[Keys.WIDTH] = v }
            height?.let { v -> it[Keys.HEIGHT] = v }
            fps?.let { v -> it[Keys.FPS] = v }
            bitrateMbps?.let { v -> it[Keys.VIDEO_BITRATE_MBPS] = v }
            codec?.let { v -> it[Keys.CODEC] = v.name }
            keyframeIntervalSec?.let { v -> it[Keys.KEYFRAME_INTERVAL] = v }
            orientationLock?.let { v -> it[Keys.ORIENTATION_LOCK] = v.name }
            preferHardwareEncoder?.let { v -> it[Keys.PREFER_HW_ENCODER] = v }
            it[Keys.PROFILE_ID] = RecordingProfileId.CUSTOM.name
        }
    }

    suspend fun updateAudioConfig(
        source: AudioSourceType? = null,
        sampleRateHz: Int? = null,
        channels: Int? = null,
        bitrateKbps: Int? = null,
    ) {
        context.studioDataStore.edit {
            source?.let { v -> it[Keys.AUDIO_SOURCE] = v.name }
            sampleRateHz?.let { v -> it[Keys.AUDIO_SAMPLE_RATE] = v }
            channels?.let { v -> it[Keys.AUDIO_CHANNELS] = v }
            bitrateKbps?.let { v -> it[Keys.AUDIO_BITRATE_KBPS] = v }
        }
    }

    suspend fun updateStorageConfig(
        mode: StorageMode? = null,
        segmentDurationSec: Int? = null,
        minFreeSpaceMb: Int? = null,
        maxFileSizeMb: Int? = null,
    ) {
        context.studioDataStore.edit {
            mode?.let { v -> it[Keys.STORAGE_MODE] = v.name }
            segmentDurationSec?.let { v -> it[Keys.SEGMENT_DURATION_SEC] = v }
            minFreeSpaceMb?.let { v -> it[Keys.MIN_FREE_SPACE_MB] = v }
            maxFileSizeMb?.let { v -> it[Keys.MAX_FILE_SIZE_MB] = v }
        }
    }

    suspend fun updateGeneralConfig(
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
    ) {
        context.studioDataStore.edit {
            countdownSec?.let { v -> it[Keys.COUNTDOWN_SEC] = v }
            floatingEnabled?.let { v -> it[Keys.FLOATING_ENABLED] = v }
            floatingOpacity?.let { v -> it[Keys.FLOATING_OPACITY] = v.coerceIn(0.4f, 1.0f) }
            floatingScale?.let { v -> it[Keys.FLOATING_SCALE] = v.coerceIn(0.8f, 1.35f) }
            floatingShowShot?.let { v -> it[Keys.FLOATING_SHOW_SHOT] = v }
            floatingShowPause?.let { v -> it[Keys.FLOATING_SHOW_PAUSE] = v }
            floatingShowTimer?.let { v -> it[Keys.FLOATING_SHOW_TIMER] = v }
            floatingShowMicToggle?.let { v -> it[Keys.FLOATING_SHOW_MIC] = v }
            floatingShowOpenApp?.let { v -> it[Keys.FLOATING_SHOW_OPEN_APP] = v }
            floatingShowClose?.let { v -> it[Keys.FLOATING_SHOW_CLOSE] = v }
            floatingShowFps?.let { v -> it[Keys.FLOATING_SHOW_FPS] = v }
            floatingLayout?.let { v -> it[Keys.FLOATING_LAYOUT] = v }
            floatingTheme?.let { v -> it[Keys.FLOATING_THEME] = v }
            floatingSnapToEdge?.let { v -> it[Keys.FLOATING_SNAP_EDGE] = v }
            floatingAutoDim?.let { v -> it[Keys.FLOATING_AUTO_DIM] = v }
            touchIndicatorHint?.let { v -> it[Keys.TOUCH_INDICATOR_HINT] = v }
            namingTemplate?.let { v -> it[Keys.NAMING_TEMPLATE] = v }
            themeMode?.let { v -> it[Keys.THEME_MODE] = v }
            diagnosticLogging?.let { v -> it[Keys.DIAGNOSTIC_LOGGING] = v }
            notifyCompletion?.let { v -> it[Keys.NOTIFY_COMPLETION] = v }
        }
    }

    suspend fun updateCameraFeatureConfig(
        facecamEnabled: Boolean? = null,
        cameraModeEnabled: Boolean? = null,
    ) {
        context.studioDataStore.edit {
            facecamEnabled?.let { v -> it[Keys.FACECAM_ENABLED] = v }
            cameraModeEnabled?.let { v -> it[Keys.CAMERA_MODE_ENABLED] = v }
        }
    }

    suspend fun updateAfterStartConfig(
        action: String,
        targetPackage: String = "",
        targetLabel: String = "",
    ) {
        context.studioDataStore.edit {
            it[Keys.AFTER_START_ACTION] = action
            it[Keys.AFTER_START_TARGET_PKG] = targetPackage
            it[Keys.AFTER_START_TARGET_LABEL] = targetLabel
        }
    }

    suspend fun updateQualityEnhancementConfig(
        autoOptimizeAfterRecording: Boolean? = null,
        audioNoiseSuppression: Boolean? = null,
        audioVoiceEnhance: Boolean? = null,
    ) {
        context.studioDataStore.edit {
            autoOptimizeAfterRecording?.let { v -> it[Keys.AUTO_OPTIMIZE_AFTER_RECORDING] = v }
            audioNoiseSuppression?.let { v -> it[Keys.AUDIO_NOISE_SUPPRESSION] = v }
            audioVoiceEnhance?.let { v -> it[Keys.AUDIO_VOICE_ENHANCE] = v }
        }
    }
}
