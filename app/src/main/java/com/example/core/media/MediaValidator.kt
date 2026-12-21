package com.example.core.media

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import java.io.FileOutputStream

data class ValidatedMediaMetadata(
    val isValid: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Float,
    val bitrateBps: Long,
    val sizeBytes: Long,
    val hasVideoTrack: Boolean,
    val hasAudioTrack: Boolean,
    val mimeType: String,
    val codec: String,
    val reason: String,
)

/**
 * Validates finalized MP4/M4A media files using MediaExtractor and MediaMetadataRetriever.
 * Never falsely reports an unplayable or empty segment as valid.
 */
object MediaValidator {

    fun validate(file: File): ValidatedMediaMetadata {
        if (!file.exists()) {
            return invalid(0L, "File missing on storage")
        }
        val size = file.length()
        if (size < 1024L) {
            return invalid(size, "File is empty or truncated ($size bytes)")
        }

        var hasVideo = false
        var hasAudio = false
        var codecName = "Unknown"
        var extractedFps = 0f
        var extractedW = 0
        var extractedH = 0
        var extractorMime = if (file.extension.equals("m4a", true)) "audio/mp4" else "video/mp4"

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    hasVideo = true
                    extractorMime = "video/mp4"
                    codecName = when {
                        mime.contains("hevc", true) -> "H.265"
                        mime.contains("avc", true) -> "H.264"
                        mime.contains("vp9", true) -> "VP9"
                        else -> mime.substringAfter('/')
                    }
                    if (format.containsKey(MediaFormat.KEY_WIDTH)) {
                        extractedW = format.getInteger(MediaFormat.KEY_WIDTH)
                    }
                    if (format.containsKey(MediaFormat.KEY_HEIGHT)) {
                        extractedH = format.getInteger(MediaFormat.KEY_HEIGHT)
                    }
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        extractedFps = runCatching {
                            format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                        }.getOrElse {
                            runCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0f)
                        }
                    }
                } else if (mime.startsWith("audio/")) {
                    hasAudio = true
                }
            }
        } catch (t: Throwable) {
            return invalid(size, "Container unreadable (moov atom missing or interrupted): ${t.message ?: "parse error"}")
        } finally {
            runCatching { extractor.release() }
        }

        if (!hasVideo && !hasAudio) {
            return invalid(size, "No playable video or audio tracks found")
        }

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: extractedW
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: extractedH
            val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            val frameRateMeta = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: extractedFps
            } else {
                extractedFps
            }

            if (durationMs <= 0L) {
                invalid(size, "Zero-duration media container; finalization likely interrupted")
            } else {
                ValidatedMediaMetadata(
                    isValid = true,
                    durationMs = durationMs,
                    width = w,
                    height = h,
                    fps = frameRateMeta,
                    bitrateBps = bitrate,
                    sizeBytes = size,
                    hasVideoTrack = hasVideo,
                    hasAudioTrack = hasAudio,
                    mimeType = extractorMime,
                    codec = if (hasVideo) codecName else "AAC",
                    reason = "Verified playable container",
                )
            }
        } catch (t: Throwable) {
            invalid(size, "Metadata check failed: ${t.message ?: "unknown error"}")
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun generateThumbnail(videoFile: File, outputFile: File, timeUs: Long = 500_000L): File? {
        if (!videoFile.exists() || videoFile.length() < 1024L) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoFile.absolutePath)
            val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
                ?: return null
            val scale = 480f / maxOf(raw.width, raw.height).coerceAtLeast(1)
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt().coerceAtLeast(1), (raw.height * scale).toInt().coerceAtLeast(1), true)
            } else {
                raw
            }
            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            if (scaled !== raw) scaled.recycle()
            raw.recycle()
            outputFile
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun invalid(sizeBytes: Long, reason: String): ValidatedMediaMetadata = ValidatedMediaMetadata(
        isValid = false,
        durationMs = 0L,
        width = 0,
        height = 0,
        fps = 0f,
        bitrateBps = 0L,
        sizeBytes = sizeBytes,
        hasVideoTrack = false,
        hasAudioTrack = false,
        mimeType = "video/mp4",
        codec = "Unknown",
        reason = reason,
    )
}
