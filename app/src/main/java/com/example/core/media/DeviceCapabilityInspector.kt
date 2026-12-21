package com.example.core.media

import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import com.example.core.model.ConfigValidationIssue
import com.example.core.model.ConfigValidationResult
import com.example.core.model.EncoderCapability
import com.example.core.model.IssueSeverity
import com.example.core.model.VideoCodecType
import com.example.core.model.VideoConfig

/**
 * Inspects real device MediaCodecList hardware/software encoder capabilities and validates
 * user configurations truthfully without silently degrading quality.
 */
object DeviceCapabilityInspector {

    fun listVideoEncoders(): List<EncoderCapability> {
        return runCatching {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            codecList.codecInfos
                .filter { it.isEncoder }
                .flatMap { info ->
                    info.supportedTypes
                        .filter { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) || it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) }
                        .mapNotNull { mime ->
                            runCatching {
                                val caps = info.getCapabilitiesForType(mime)
                                val videoCaps = caps.videoCapabilities ?: return@mapNotNull null
                                val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    info.isHardwareAccelerated
                                } else {
                                    !info.name.startsWith("OMX.google.", true) && !info.name.startsWith("c2.android.", true)
                                }
                                val isSw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    info.isSoftwareOnly
                                } else {
                                    info.name.startsWith("OMX.google.", true) || info.name.startsWith("c2.android.", true)
                                }
                                val max1080Fps = runCatching {
                                    if (videoCaps.isSizeSupported(1920, 1080)) {
                                        videoCaps.getSupportedFrameRatesFor(1920, 1080).upper.toInt()
                                    } else if (videoCaps.isSizeSupported(1080, 1920)) {
                                        videoCaps.getSupportedFrameRatesFor(1080, 1920).upper.toInt()
                                    } else {
                                        videoCaps.supportedFrameRates.upper.toInt()
                                    }
                                }.getOrDefault(30)

                                EncoderCapability(
                                    codecName = info.name,
                                    mimeType = mime,
                                    isHardwareAccelerated = isHw,
                                    isSoftwareOnly = isSw,
                                    maxWidth = videoCaps.supportedWidths.upper,
                                    maxHeight = videoCaps.supportedHeights.upper,
                                    maxFpsAt1080p = max1080Fps.coerceIn(15, 240),
                                    minBitrateBps = videoCaps.bitrateRange.lower,
                                    maxBitrateBps = videoCaps.bitrateRange.upper,
                                    supportedColorFormats = caps.colorFormats.size,
                                )
                            }.getOrNull()
                        }
                }
                .sortedWith(compareByDescending<EncoderCapability> { it.isHardwareAccelerated }.thenByDescending { it.maxFpsAt1080p })
        }.getOrDefault(emptyList())
    }

    fun selectEncoder(config: VideoConfig, encoders: List<EncoderCapability> = listVideoEncoders()): EncoderCapability? {
        val matching = encoders.filter { it.mimeType.equals(config.codec.mimeType, ignoreCase = true) }
        if (matching.isEmpty()) return null
        return if (config.preferHardwareEncoder) {
            matching.firstOrNull { it.isHardwareAccelerated } ?: matching.first()
        } else {
            matching.firstOrNull { it.isSoftwareOnly } ?: matching.first()
        }
    }

    fun supportsHevcHardware(): Boolean {
        return listVideoEncoders().any { it.mimeType.equals(VideoCodecType.H265.mimeType, true) && it.isHardwareAccelerated }
    }

    /**
     * Pure validation function suitable for unit testing with synthetic EncoderCapability lists.
     */
    fun validateConfig(
        config: VideoConfig,
        encoders: List<EncoderCapability> = listVideoEncoders(),
    ): ConfigValidationResult {
        val issues = mutableListOf<ConfigValidationIssue>()
        val encoder = selectEncoder(config, encoders)

        if (encoder == null) {
            issues.add(
                ConfigValidationIssue(
                    severity = IssueSeverity.ERROR,
                    field = "Codec",
                    message = "${config.codec.label} encoder is unavailable on this device.",
                    suggestion = if (config.codec == VideoCodecType.H265) {
                        "Switch to H.264 / AVC for broad hardware compatibility."
                    } else {
                        "Restart the app or check device media service status."
                    },
                ),
            )
            return ConfigValidationResult(
                isSupported = false,
                issues = issues,
                selectedEncoder = null,
                recommendedAlternative = config.copy(codec = VideoCodecType.H264, fps = 30),
            )
        }

        if (config.preferHardwareEncoder && !encoder.isHardwareAccelerated) {
            issues.add(
                ConfigValidationIssue(
                    severity = IssueSeverity.WARNING,
                    field = "Encoder",
                    message = "No hardware ${config.codec.label} encoder found; software encoder ${encoder.codecName} would be used.",
                    suggestion = "Software encoding increases CPU/heat load. Lower FPS or switch codec to H.264.",
                ),
            )
        }

        val alignedW = (config.width / 2) * 2
        val alignedH = (config.height / 2) * 2
        if (alignedW != config.width || alignedH != config.height) {
            issues.add(
                ConfigValidationIssue(
                    severity = IssueSeverity.WARNING,
                    field = "Resolution",
                    message = "Resolution ${config.width}×${config.height} is not even-aligned for YUV420.",
                    suggestion = "Use ${alignedW}×${alignedH} for clean encoder alignment.",
                ),
            )
        }

        val maxDim = maxOf(encoder.maxWidth, encoder.maxHeight)
        val reqMax = maxOf(config.width, config.height)
        if (reqMax > maxDim) {
            issues.add(
                ConfigValidationIssue(
                    severity = IssueSeverity.ERROR,
                    field = "Resolution",
                    message = "${config.width}×${config.height} exceeds ${encoder.codecName} limit (${encoder.maxWidth}×${encoder.maxHeight}).",
                    suggestion = "Select 1920×1080 or lower.",
                ),
            )
        }

        if (reqMax >= 1920 && config.fps > encoder.maxFpsAt1080p) {
            issues.add(
                ConfigValidationIssue(
                    severity = IssueSeverity.WARNING,
                    field = "Frame Rate",
                    message = "Requested ${config.fps} FPS at 1080p exceeds reported ${encoder.maxFpsAt1080p} FPS ceiling.",
                    suggestion = "Sustained 60 FPS cannot be guaranteed. Consider ${encoder.maxFpsAt1080p.coerceAtMost(30)} FPS or 720p60.",
                ),
            )
        }

        if (config.bitrateBps < encoder.minBitrateBps || config.bitrateBps > encoder.maxBitrateBps) {
            val safeMbps = config.bitrateBps.coerceIn(encoder.minBitrateBps, encoder.maxBitrateBps) / 1_000_000
            issues.add(
                ConfigValidationIssue(
                    severity = IssueSeverity.ERROR,
                    field = "Bitrate",
                    message = "Bitrate ${config.bitrateBps / 1_000_000} Mbps is outside encoder range.",
                    suggestion = "Choose a bitrate near ${safeMbps.coerceAtLeast(1)} Mbps.",
                ),
            )
        }

        val hasError = issues.any { it.severity == IssueSeverity.ERROR }
        val alt = if (issues.isNotEmpty()) {
            config.copy(
                width = if (reqMax > maxDim) 1280 else alignedW,
                height = if (reqMax > maxDim) 720 else alignedH,
                fps = if (config.fps > encoder.maxFpsAt1080p && reqMax >= 1920) 30 else config.fps,
                bitrateBps = config.bitrateBps.coerceIn(encoder.minBitrateBps.coerceAtLeast(1_000_000), encoder.maxBitrateBps.coerceAtLeast(1_000_000)),
                codec = if (!encoder.isHardwareAccelerated && config.codec == VideoCodecType.H265) VideoCodecType.H264 else config.codec,
            )
        } else {
            null
        }

        return ConfigValidationResult(
            isSupported = !hasError,
            issues = issues,
            selectedEncoder = encoder,
            recommendedAlternative = alt,
        )
    }
}
