package com.example.core.model

/**
 * Explicit validated recording state machine.
 * Primary path: IDLE -> PERMISSION_REQUESTED -> INITIALIZING -> RECORDING <-> PAUSED -> FINALIZING -> COMPLETED
 * Fault paths: ERROR and RECOVERY reachable when unexpected interruptions occur.
 */
enum class RecordingState {
    IDLE,
    PERMISSION_REQUESTED,
    INITIALIZING,
    RECORDING,
    PAUSED,
    FINALIZING,
    COMPLETED,
    ERROR,
    RECOVERY,
}

enum class CaptureMode {
    SCREEN,
    CAMERA,
    AUDIO,
}

enum class OrientationLock(val label: String) {
    AUTO("Auto"),
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape"),
}

enum class VideoCodecType(val mimeType: String, val label: String) {
    H264("video/avc", "H.264 / AVC"),
    H265("video/hevc", "H.265 / HEVC"),
}

enum class AudioSourceType(val label: String, val description: String) {
    MIC("Microphone", "Captures your voice or ambient room audio"),
    INTERNAL("Internal Audio", "Captures app playback audio where permitted (Android 10+)"),
    MIC_AND_INTERNAL("Mic + Internal", "Mixes microphone and permitted internal playback audio"),
    MUTED("Muted", "Video only without audio track"),
}

enum class StorageMode(val label: String) {
    PRIVATE("Private App Storage"),
    PUBLIC("Public MediaStore"),
}

enum class RecordingProfileId(
    val displayName: String,
    val subtitle: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val videoBitrateMbps: Int,
    val codec: VideoCodecType,
    val audioBitrateKbps: Int,
    val keyframeIntervalSec: Int,
) {
    BALANCED("Balanced", "Crisp everyday capture", 1920, 1080, 30, 8, VideoCodecType.H264, 192, 2),
    HIGH_QUALITY("High Quality 1080p60", "Primary studio profile", 1920, 1080, 60, 12, VideoCodecType.H264, 256, 2),
    SMOOTH("Smooth Motion", "Ultra fluid 720p60", 1280, 720, 60, 8, VideoCodecType.H264, 192, 1),
    TUTORIAL("Tutorial", "Sharp text, efficient size", 1920, 1080, 30, 6, VideoCodecType.H264, 160, 3),
    GAMING("Gaming", "High motion 1080p60", 1920, 1080, 60, 14, VideoCodecType.H264, 256, 1),
    LOW_STORAGE("Low Storage", "Extended runtime", 1280, 720, 30, 4, VideoCodecType.H264, 128, 3),
    CUSTOM("Custom", "Manual studio parameters", 1920, 1080, 60, 10, VideoCodecType.H264, 192, 2),
}

enum class ThermalLevel(val label: String) {
    NOMINAL("Nominal"),
    LIGHT("Light"),
    MODERATE("Moderate"),
    SEVERE("Severe"),
    CRITICAL("Critical"),
}

enum class SegmentStatus {
    RECORDING,
    FINALIZED,
    CORRUPT,
    MISSING,
    RECOVERED,
}

enum class SessionStatus {
    ACTIVE,
    COMPLETED,
    INTERRUPTED,
    RECOVERED,
    FAILED,
}

data class VideoConfig(
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 60,
    val bitrateBps: Int = 12_000_000,
    val codec: VideoCodecType = VideoCodecType.H264,
    val keyframeIntervalSec: Int = 2,
    val orientationLock: OrientationLock = OrientationLock.AUTO,
    val preferHardwareEncoder: Boolean = true,
)

data class AudioConfig(
    val source: AudioSourceType = AudioSourceType.MIC,
    val sampleRateHz: Int = 48_000,
    val channels: Int = 2,
    val bitrateBps: Int = 192_000,
)

data class ConfigValidationIssue(
    val severity: IssueSeverity,
    val field: String,
    val message: String,
    val suggestion: String,
)

enum class IssueSeverity {
    INFO,
    WARNING,
    ERROR,
}

data class EncoderCapability(
    val codecName: String,
    val mimeType: String,
    val isHardwareAccelerated: Boolean,
    val isSoftwareOnly: Boolean,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxFpsAt1080p: Int,
    val minBitrateBps: Int,
    val maxBitrateBps: Int,
    val supportedColorFormats: Int,
)

data class ConfigValidationResult(
    val isSupported: Boolean,
    val issues: List<ConfigValidationIssue>,
    val selectedEncoder: EncoderCapability?,
    val recommendedAlternative: VideoConfig?,
)

data class LiveTelemetry(
    val state: RecordingState = RecordingState.IDLE,
    val sessionId: String? = null,
    val sessionName: String = "",
    val mode: CaptureMode = CaptureMode.SCREEN,
    val elapsedMs: Long = 0L,
    val configuredWidth: Int = 1920,
    val configuredHeight: Int = 1080,
    val configuredFps: Int = 60,
    val configuredBitrateMbps: Int = 12,
    val observedCaptureFps: Float = 0f,
    val observedEncodeFps: Float = 0f,
    val droppedFrames: Int = 0,
    val encoderName: String = "Hardware Auto",
    val currentSegmentIndex: Int = 0,
    val finalizedSegments: Int = 0,
    val totalBytesWritten: Long = 0L,
    val audioLevelDb: Float = -60f,
    val audioClipping: Boolean = false,
    val audioSilenceDetected: Boolean = false,
    val audioStatus: String = "Ready",
    val availableStorageBytes: Long = 0L,
    val estimatedRemainingSeconds: Long = 0L,
    val memoryPressureWarning: Boolean = false,
    val thermalLevel: ThermalLevel = ThermalLevel.NOMINAL,
    val lastCompletedMediaId: Long? = null,
    val lastErrorMessage: String? = null,
    val lastErrorCode: String? = null,
    val singleAppCapture: Boolean = false,
    val countdownRemainingSec: Int = 0,
    val micMuted: Boolean = false,
    val postProcessProgress: Int = 0,
    val postProcessStatus: String = "",
    val lastQualitySummary: String = "",
)

data class StorageStats(
    val totalBytes: Long,
    val freeBytes: Long,
    val appPrivateRecordingsBytes: Long,
    val screenshotsBytes: Long,
    val exportsBytes: Long,
    val tempBytes: Long,
    val recordingCount: Int,
    val orphanFilesCount: Int,
    val orphanFilesBytes: Long,
    val duplicateGroupsCount: Int,
)

data class SegmentValidationInfo(
    val segmentId: String,
    val segmentIndex: Int,
    val filePath: String,
    val status: SegmentStatus,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val hasVideoTrack: Boolean,
    val hasAudioTrack: Boolean,
    val detail: String,
)

data class RecoverableSession(
    val sessionId: String,
    val title: String,
    val startedAtMs: Long,
    val mode: CaptureMode,
    val status: SessionStatus,
    val segments: List<SegmentValidationInfo>,
    val reason: String,
) {
    val validSegments: List<SegmentValidationInfo>
        get() = segments.filter { it.status == SegmentStatus.FINALIZED && it.durationMs > 0L }
    val corruptSegments: List<SegmentValidationInfo>
        get() = segments.filter { it.status != SegmentStatus.FINALIZED && it.status != SegmentStatus.RECOVERED }
}

object StudioFormatters {
    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0) {
            String.format(java.util.Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatBytes(bytes: Long): String {
        val abs = bytes.coerceAtLeast(0L).toDouble()
        return when {
            abs >= 1_073_741_824.0 -> String.format(java.util.Locale.US, "%.2f GB", abs / 1_073_741_824.0)
            abs >= 1_048_576.0 -> String.format(java.util.Locale.US, "%.1f MB", abs / 1_048_576.0)
            abs >= 1_024.0 -> String.format(java.util.Locale.US, "%.0f KB", abs / 1_024.0)
            else -> "$bytes B"
        }
    }

    fun formatEstimatedTime(seconds: Long): String {
        if (seconds <= 0L) return "0m"
        val hours = seconds / 3600L
        val minutes = (seconds % 3600L) / 60L
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m"
            else -> "${seconds}s"
        }
    }
}
