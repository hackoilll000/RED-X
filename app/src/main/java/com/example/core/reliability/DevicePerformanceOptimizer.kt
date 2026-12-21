package com.example.core.reliability

import android.app.ActivityManager
import android.content.Context
import com.example.core.media.DeviceCapabilityInspector
import com.example.core.model.VideoCodecType

data class RecommendedDevicePreset(
    val tierName: String,
    val isLowEndDevice: Boolean,
    val isLowStorage: Boolean,
    val totalRamMb: Long,
    val freeStorageMb: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateMbps: Int,
    val codec: VideoCodecType,
    val audioChannels: Int,
    val audioBitrateKbps: Int,
    val segmentDurationSec: Int,
    val minFreeSpaceMb: Int,
    val reason: String,
)

/**
 * Inspects real RAM, low-RAM flags, free storage, and hardware encoder ceilings to pick
 * the smoothest, most crash-free recording settings for everything from budget low-storage
 * phones to flagship 1080p60 devices.
 */
object DevicePerformanceOptimizer {

    fun evaluate(context: Context, freeStorageBytes: Long): RecommendedDevicePreset {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / 1_048_576L
        val isLowRamFlag = am?.isLowRamDevice ?: false
        val freeMb = freeStorageBytes / 1_048_576L

        val hwAvc = DeviceCapabilityInspector.listVideoEncoders()
            .firstOrNull { it.mimeType.equals("video/avc", true) && it.isHardwareAccelerated }
        val max1080Fps = hwAvc?.maxFpsAt1080p ?: 30

        return computePreset(
            isLowRamFlag = isLowRamFlag,
            totalRamMb = totalRamMb,
            freeStorageMb = freeMb,
            max1080Fps = max1080Fps,
        )
    }

    /**
     * Pure decision function for deterministic unit testing.
     */
    fun computePreset(
        isLowRamFlag: Boolean,
        totalRamMb: Long,
        freeStorageMb: Long,
        max1080Fps: Int,
    ): RecommendedDevicePreset {
        val veryLowStorage = freeStorageMb in 1..1536
        val lowRam = isLowRamFlag || (totalRamMb in 1..3072)
        val midRam = totalRamMb in 3073..6400

        return when {
            veryLowStorage || (isLowRamFlag && totalRamMb in 1..2048) -> RecommendedDevicePreset(
                tierName = "Ultra-Lite Safe Mode",
                isLowEndDevice = true,
                isLowStorage = veryLowStorage,
                totalRamMb = totalRamMb,
                freeStorageMb = freeStorageMb,
                width = 960,
                height = 540,
                fps = 24,
                bitrateMbps = 2,
                codec = VideoCodecType.H264,
                audioChannels = 1,
                audioBitrateKbps = 96,
                segmentDurationSec = 120,
                minFreeSpaceMb = 128,
                reason = "Low RAM or tight storage detected — compact H.264 540p24 keeps recording smooth and prevents crashes.",
            )
            lowRam -> RecommendedDevicePreset(
                tierName = "Low-End Smooth Mode",
                isLowEndDevice = true,
                isLowStorage = freeStorageMb in 1..3072,
                totalRamMb = totalRamMb,
                freeStorageMb = freeStorageMb,
                width = 1280,
                height = 720,
                fps = 30,
                bitrateMbps = 4,
                codec = VideoCodecType.H264,
                audioChannels = 1,
                audioBitrateKbps = 128,
                segmentDurationSec = 180,
                minFreeSpaceMb = 256,
                reason = "Optimized for budget hardware — 720p30 @ 4 Mbps balances crisp clarity with minimal memory pressure.",
            )
            midRam || max1080Fps < 55 -> RecommendedDevicePreset(
                tierName = "Balanced Studio Mode",
                isLowEndDevice = false,
                isLowStorage = false,
                totalRamMb = totalRamMb,
                freeStorageMb = freeStorageMb,
                width = 1920,
                height = 1080,
                fps = 30,
                bitrateMbps = 8,
                codec = VideoCodecType.H264,
                audioChannels = 2,
                audioBitrateKbps = 160,
                segmentDurationSec = 300,
                minFreeSpaceMb = 384,
                reason = "Tuned for steady 1080p30 H.264 encoding (ideal for 6 GB mid-range SoCs like Snapdragon 720G); 1080p60 remains selectable manually.",
            )
            else -> RecommendedDevicePreset(
                tierName = "Pro 1080p60 Mode",
                isLowEndDevice = false,
                isLowStorage = false,
                totalRamMb = totalRamMb,
                freeStorageMb = freeStorageMb,
                width = 1920,
                height = 1080,
                fps = 60,
                bitrateMbps = 12,
                codec = VideoCodecType.H264,
                audioChannels = 2,
                audioBitrateKbps = 192,
                segmentDurationSec = 300,
                minFreeSpaceMb = 512,
                reason = "High-RAM device with reported 1080p60 hardware encoder headroom.",
            )
        }
    }
}
