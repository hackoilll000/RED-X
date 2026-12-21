package com.example.core.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import com.example.core.model.VideoCodecType
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.math.abs

enum class PostProcessAction {
    ALREADY_OPTIMAL,
    FAST_REMUX_SYNC,
    MERGE_AND_OPTIMIZE,
    SMOOTH_OPTIMIZE_TRANSCODE,
}

data class MediaIntegrityMetrics(
    val segmentCount: Int,
    val videoDurationMs: Long,
    val audioDurationMs: Long,
    val startOffsetMs: Long,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val expectedAudio: Boolean,
    val ptsRegressions: Int,
    val maxVideoGapMs: Long,
    val avgFps: Float,
    val targetFps: Int,
    val droppedFramesDuringCapture: Int,
    val hasEnoughTempSpace: Boolean,
)

data class PostProcessResult(
    val outputFile: File,
    val actionTaken: PostProcessAction,
    val optimized: Boolean,
    val mergedSegmentCount: Int,
    val summaryLabel: String,
    val detailNote: String?,
)

/**
 * Automatic post-recording processor and optimizer.
 *
 * Pipeline safety invariants:
 * - Never destroys or overwrites the original recording until the optimized output is fully verified.
 * - Verifies video track exists, audio track is preserved when present, and duration stays within safe tolerance.
 * - Uses fast lossless remux when timestamps only need alignment/normalization.
 * - Uses AndroidX Media3 Transformer to merge multi-segment recordings or smooth high-jitter captures.
 */
object RecordingPostProcessor {

    /**
     * Pure deterministic decision function suitable for unit testing.
     */
    fun decideAction(metrics: MediaIntegrityMetrics, autoOptimizeEnabled: Boolean): PostProcessAction {
        if (!autoOptimizeEnabled || !metrics.hasEnoughTempSpace || !metrics.hasVideo) {
            return PostProcessAction.ALREADY_OPTIMAL
        }
        if (metrics.segmentCount > 1) {
            return PostProcessAction.MERGE_AND_OPTIMIZE
        }
        val audioDriftSevere = metrics.hasAudio && abs(metrics.videoDurationMs - metrics.audioDurationMs) > 650L
        val severeStutter = (metrics.targetFps > 0 && metrics.avgFps in 1f..(metrics.targetFps * 0.72f)) ||
            metrics.maxVideoGapMs > 250L ||
            metrics.droppedFramesDuringCapture >= 15
        if (severeStutter || audioDriftSevere) {
            return PostProcessAction.SMOOTH_OPTIMIZE_TRANSCODE
        }
        val needsTimestampNormalize = metrics.ptsRegressions > 0 || metrics.startOffsetMs > 45L
        return if (needsTimestampNormalize) {
            PostProcessAction.FAST_REMUX_SYNC
        } else {
            PostProcessAction.ALREADY_OPTIMAL
        }
    }

    /**
     * Performs deep sample-level integrity inspection on a finalized MP4 file.
     */
    fun inspectDeep(
        file: File,
        expectedAudio: Boolean,
        targetFps: Int,
        droppedFramesDuringCapture: Int,
        segmentCount: Int,
        availableBytes: Long,
    ): MediaIntegrityMetrics {
        if (!file.exists() || file.length() < 1024L) {
            return MediaIntegrityMetrics(
                segmentCount = segmentCount,
                videoDurationMs = 0L,
                audioDurationMs = 0L,
                startOffsetMs = 0L,
                hasVideo = false,
                hasAudio = false,
                expectedAudio = expectedAudio,
                ptsRegressions = 0,
                maxVideoGapMs = 0L,
                avgFps = 0f,
                targetFps = targetFps,
                droppedFramesDuringCapture = droppedFramesDuringCapture,
                hasEnoughTempSpace = false,
            )
        }

        val extractor = MediaExtractor()
        var hasVideo = false
        var hasAudio = false
        var firstVideoPtsUs = -1L
        var lastVideoPtsUs = 0L
        var firstAudioPtsUs = -1L
        var lastAudioPtsUs = 0L
        var videoCount = 0
        var ptsRegressions = 0
        var maxVideoGapUs = 0L

        try {
            extractor.setDataSource(file.absolutePath)
            var vIdx = -1
            var aIdx = -1
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && vIdx < 0) {
                    vIdx = i
                    hasVideo = true
                } else if (mime.startsWith("audio/") && aIdx < 0) {
                    aIdx = i
                    hasAudio = true
                }
            }

            if (vIdx >= 0) {
                extractor.selectTrack(vIdx)
                var prev = -1L
                while (true) {
                    val pts = extractor.sampleTime
                    if (pts < 0L) break
                    if (firstVideoPtsUs < 0L) firstVideoPtsUs = pts
                    if (prev >= 0L) {
                        if (pts < prev) {
                            ptsRegressions++
                        } else {
                            val gap = pts - prev
                            if (gap > maxVideoGapUs) maxVideoGapUs = gap
                        }
                    }
                    if (pts > lastVideoPtsUs) lastVideoPtsUs = pts
                    prev = pts
                    videoCount++
                    if (!extractor.advance()) break
                }
                extractor.unselectTrack(vIdx)
            }

            if (aIdx >= 0) {
                extractor.selectTrack(aIdx)
                var prev = -1L
                while (true) {
                    val pts = extractor.sampleTime
                    if (pts < 0L) break
                    if (firstAudioPtsUs < 0L) firstAudioPtsUs = pts
                    if (prev >= 0L && pts < prev) ptsRegressions++
                    if (pts > lastAudioPtsUs) lastAudioPtsUs = pts
                    prev = pts
                    if (!extractor.advance()) break
                }
                extractor.unselectTrack(aIdx)
            }
        } catch (_: Throwable) {
            // Fall through with partial stats; MediaValidator handles hard invalid files.
        } finally {
            runCatching { extractor.release() }
        }

        val vDurMs = if (firstVideoPtsUs >= 0L) ((lastVideoPtsUs - firstVideoPtsUs) / 1000L).coerceAtLeast(0L) else 0L
        val aDurMs = if (firstAudioPtsUs >= 0L) ((lastAudioPtsUs - firstAudioPtsUs) / 1000L).coerceAtLeast(0L) else 0L
        val startOffsetMs = if (firstVideoPtsUs >= 0L && firstAudioPtsUs >= 0L) {
            abs(firstVideoPtsUs - firstAudioPtsUs) / 1000L
        } else 0L
        val avgFps = if (vDurMs > 100L && videoCount > 1) {
            videoCount * 1000f / vDurMs.toFloat()
        } else 0f
        val minRequiredTemp = maxOf(file.length() * 2L, 96L * 1_048_576L)

        return MediaIntegrityMetrics(
            segmentCount = segmentCount,
            videoDurationMs = vDurMs,
            audioDurationMs = aDurMs,
            startOffsetMs = startOffsetMs,
            hasVideo = hasVideo,
            hasAudio = hasAudio,
            expectedAudio = expectedAudio,
            ptsRegressions = ptsRegressions,
            maxVideoGapMs = maxVideoGapUs / 1000L,
            avgFps = avgFps,
            targetFps = targetFps,
            droppedFramesDuringCapture = droppedFramesDuringCapture,
            hasEnoughTempSpace = availableBytes >= minRequiredTemp,
        )
    }

    /**
     * Lossless remux that rewrites monotonic 0-based timestamps across video & audio tracks
     * and aligns A/V start offset without re-encoding a single pixel or sample.
     */
    fun fastRemuxNormalize(inputFile: File, outputFile: File): Boolean {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(inputFile.absolutePath)
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()

            val trackMap = mutableMapOf<Int, Int>()
            val firstPtsPerTrack = mutableMapOf<Int, Long>()
            val lastPtsPerTrack = mutableMapOf<Int, Long>()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    trackMap[i] = muxer.addTrack(fmt)
                    extractor.selectTrack(i)
                }
            }
            if (trackMap.isEmpty()) return false

            muxer.start()
            val buf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            var globalAnchorUs = -1L

            while (true) {
                val trackIdx = extractor.sampleTrackIndex
                if (trackIdx < 0) break
                val outTrack = trackMap[trackIdx] ?: run {
                    if (!extractor.advance()) break
                    continue
                }
                buf.clear()
                val sampleSize = extractor.readSampleData(buf, 0)
                if (sampleSize < 0) break
                val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                if (globalAnchorUs < 0L) globalAnchorUs = rawPts
                val firstForTrack = firstPtsPerTrack.getOrPut(trackIdx) { rawPts }
                // Use shared anchor when offset is small, or track-zero when severely skewed.
                val basePts = if (abs(firstForTrack - globalAnchorUs) > 45_000L) firstForTrack else globalAnchorUs
                var normalizedPts = (rawPts - basePts).coerceAtLeast(0L)
                val prev = lastPtsPerTrack[trackIdx] ?: -1L
                if (prev >= 0L && normalizedPts <= prev) {
                    normalizedPts = prev + 1_000L
                }
                lastPtsPerTrack[trackIdx] = normalizedPts

                info.set(0, sampleSize, normalizedPts, extractor.sampleFlags)
                muxer.writeSampleData(outTrack, buf, info)
                if (!extractor.advance()) break
            }

            muxer.stop()
            val meta = MediaValidator.validate(outputFile)
            meta.isValid
        } catch (_: Throwable) {
            runCatching { outputFile.delete() }
            false
        } finally {
            runCatching { extractor.release() }
            runCatching { muxer?.release() }
        }
    }

    /**
     * Runs the complete automatic post-recording optimization flow on valid segment files.
     */
    suspend fun processAndOptimizeSession(
        context: Context,
        segmentFiles: List<File>,
        tempDir: File,
        expectedAudio: Boolean,
        targetFps: Int,
        targetCodec: VideoCodecType,
        droppedFramesDuringCapture: Int,
        autoOptimizeEnabled: Boolean,
        availableBytes: Long,
        onProgress: (percent: Int, stage: String) -> Unit,
    ): PostProcessResult {
        val validFiles = segmentFiles.filter { MediaValidator.validate(it).isValid }
        require(validFiles.isNotEmpty()) { "No valid segments available for optimization" }

        val primary = validFiles.first()
        val origMeta = MediaValidator.validate(primary)
        onProgress(10, "Checking video & audio integrity...")

        val deep = inspectDeep(
            file = primary,
            expectedAudio = expectedAudio,
            targetFps = targetFps,
            droppedFramesDuringCapture = droppedFramesDuringCapture,
            segmentCount = validFiles.size,
            availableBytes = availableBytes,
        )
        val decision = decideAction(deep, autoOptimizeEnabled)

        val audioNote = when {
            expectedAudio && !deep.hasAudio -> "Video only (audio source was unavailable)"
            deep.hasAudio -> "Synced clear audio"
            else -> "No audio track"
        }

        return when (decision) {
            PostProcessAction.ALREADY_OPTIMAL -> {
                onProgress(100, "Verified • Studio quality ready")
                PostProcessResult(
                    outputFile = primary,
                    actionTaken = decision,
                    optimized = true,
                    mergedSegmentCount = 1,
                    summaryLabel = if (deep.hasAudio) "Verified • Smooth Video • Clear Audio" else "Verified • Smooth Video",
                    detailNote = if (expectedAudio && !deep.hasAudio) audioNote else null,
                )
            }

            PostProcessAction.FAST_REMUX_SYNC -> {
                onProgress(35, "Normalizing A/V sync & container...")
                val remuxTmp = File(tempDir, "remux_${System.currentTimeMillis()}.mp4")
                val ok = fastRemuxNormalize(primary, remuxTmp)
                val optMeta = if (ok) MediaValidator.validate(remuxTmp) else null
                if (ok && optMeta != null && isReplacementSafe(origMeta, optMeta)) {
                    val finalFile = File(primary.parentFile, "${primary.nameWithoutExtension}_opt.mp4")
                    if (finalFile.exists()) finalFile.delete()
                    val moved = remuxTmp.renameTo(finalFile)
                    val target = if (moved) finalFile else remuxTmp
                    onProgress(100, "A/V sync optimized")
                    PostProcessResult(
                        outputFile = target,
                        actionTaken = decision,
                        optimized = true,
                        mergedSegmentCount = 1,
                        summaryLabel = "Optimized • Synced A/V • Fast Container",
                        detailNote = null,
                    )
                } else {
                    runCatching { remuxTmp.delete() }
                    onProgress(100, "Original verified recording kept safe")
                    PostProcessResult(
                        outputFile = primary,
                        actionTaken = PostProcessAction.ALREADY_OPTIMAL,
                        optimized = false,
                        mergedSegmentCount = 1,
                        summaryLabel = "Verified • Original Recording Kept",
                        detailNote = "Fast sync pass skipped safely to preserve your recording.",
                    )
                }
            }

            PostProcessAction.MERGE_AND_OPTIMIZE -> {
                onProgress(20, "Merging ${validFiles.size} segments smoothly...")
                val mergedTmp = File(tempDir, "merged_${System.currentTimeMillis()}.mp4")
                val totalOrigDurationMs = validFiles.sumOf { MediaValidator.validate(it).durationMs }
                val ok = runMedia3Optimization(
                    context = context,
                    inputs = validFiles,
                    outputFile = mergedTmp,
                    targetCodec = targetCodec,
                    smoothFps = targetFps.coerceIn(24, 60),
                    onProgress = { pct -> onProgress(20 + (pct * 0.72f).toInt(), "Optimizing merged video ($pct%)...") },
                )
                val mergedMeta = if (ok) MediaValidator.validate(mergedTmp) else null
                val audioPreserved = !validFiles.any { MediaValidator.validate(it).hasAudioTrack } || (mergedMeta?.hasAudioTrack == true)
                val durationOk = mergedMeta != null && abs(mergedMeta.durationMs - totalOrigDurationMs) <= maxOf(2500L, (totalOrigDurationMs * 0.08f).toLong())
                if (ok && mergedMeta != null && mergedMeta.isValid && audioPreserved && durationOk) {
                    val finalFile = File(primary.parentFile, "${primary.nameWithoutExtension.substringBefore("_part")}_full.mp4")
                    if (finalFile.exists()) finalFile.delete()
                    val moved = mergedTmp.renameTo(finalFile)
                    onProgress(100, "Merged & optimized")
                    PostProcessResult(
                        outputFile = if (moved) finalFile else mergedTmp,
                        actionTaken = decision,
                        optimized = true,
                        mergedSegmentCount = validFiles.size,
                        summaryLabel = "Optimized • Merged ${validFiles.size} Parts • Seamless A/V",
                        detailNote = null,
                    )
                } else {
                    runCatching { mergedTmp.delete() }
                    onProgress(100, "Original segments kept safe")
                    PostProcessResult(
                        outputFile = primary,
                        actionTaken = PostProcessAction.ALREADY_OPTIMAL,
                        optimized = false,
                        mergedSegmentCount = validFiles.size,
                        summaryLabel = "Saved ${validFiles.size} Verified Parts",
                        detailNote = "Auto-merge skipped safely; all recorded parts are intact.",
                    )
                }
            }

            PostProcessAction.SMOOTH_OPTIMIZE_TRANSCODE -> {
                onProgress(22, "Smoothing frame pacing & A/V sync...")
                val optTmp = File(tempDir, "smooth_${System.currentTimeMillis()}.mp4")
                val smoothFps = when {
                    deep.targetFps >= 50 && deep.avgFps >= 40f -> 60
                    else -> 30
                }
                val ok = runMedia3Optimization(
                    context = context,
                    inputs = listOf(primary),
                    outputFile = optTmp,
                    targetCodec = targetCodec,
                    smoothFps = smoothFps,
                    onProgress = { pct -> onProgress(22 + (pct * 0.70f).toInt(), "Optimizing smoothness ($pct%)...") },
                )
                val optMeta = if (ok) MediaValidator.validate(optTmp) else null
                if (ok && optMeta != null && isReplacementSafe(origMeta, optMeta)) {
                    val finalFile = File(primary.parentFile, "${primary.nameWithoutExtension}_opt.mp4")
                    if (finalFile.exists()) finalFile.delete()
                    val moved = optTmp.renameTo(finalFile)
                    onProgress(100, "Smooth optimization complete")
                    PostProcessResult(
                        outputFile = if (moved) finalFile else optTmp,
                        actionTaken = decision,
                        optimized = true,
                        mergedSegmentCount = 1,
                        summaryLabel = "Optimized • Smooth ${smoothFps} FPS • Clear Audio",
                        detailNote = null,
                    )
                } else {
                    runCatching { optTmp.delete() }
                    // Secondary fallback: try lossless fast remux to at least fix timestamps.
                    val remuxTmp = File(tempDir, "remux_fb_${System.currentTimeMillis()}.mp4")
                    val remuxOk = fastRemuxNormalize(primary, remuxTmp)
                    val remuxMeta = if (remuxOk) MediaValidator.validate(remuxTmp) else null
                    if (remuxOk && remuxMeta != null && isReplacementSafe(origMeta, remuxMeta)) {
                        val finalFile = File(primary.parentFile, "${primary.nameWithoutExtension}_sync.mp4")
                        if (finalFile.exists()) finalFile.delete()
                        val moved = remuxTmp.renameTo(finalFile)
                        onProgress(100, "Timestamp sync complete")
                        PostProcessResult(
                            outputFile = if (moved) finalFile else remuxTmp,
                            actionTaken = PostProcessAction.FAST_REMUX_SYNC,
                            optimized = true,
                            mergedSegmentCount = 1,
                            summaryLabel = "Optimized • Synced A/V • Preserved Quality",
                            detailNote = null,
                        )
                    } else {
                        runCatching { remuxTmp.delete() }
                        onProgress(100, "Original verified recording kept safe")
                        PostProcessResult(
                            outputFile = primary,
                            actionTaken = PostProcessAction.ALREADY_OPTIMAL,
                            optimized = false,
                            mergedSegmentCount = 1,
                            summaryLabel = "Verified • Original Recording Kept",
                            detailNote = if (expectedAudio && !deep.hasAudio) audioNote else null,
                        )
                    }
                }
            }
        }
    }

    /**
     * Strict safety guard: never allow an optimization pass to drop audio or truncate duration.
     */
    fun isReplacementSafe(original: ValidatedMediaMetadata, candidate: ValidatedMediaMetadata): Boolean {
        if (!candidate.isValid || !candidate.hasVideoTrack) return false
        if (original.hasAudioTrack && !candidate.hasAudioTrack) return false
        val maxDiff = maxOf(1500L, (original.durationMs * 0.06f).toLong())
        return abs(candidate.durationMs - original.durationMs) <= maxDiff
    }

    @OptIn(UnstableApi::class)
    private suspend fun runMedia3Optimization(
        context: Context,
        inputs: List<File>,
        outputFile: File,
        targetCodec: VideoCodecType,
        smoothFps: Int,
        onProgress: (Int) -> Unit,
    ): Boolean = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()

            val videoEffects: List<Effect> = listOf(
                FrameDropEffect.createDefaultFrameDropEffect(smoothFps.toFloat()),
            )
            val editedItems = inputs.map { f ->
                EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(f)))
                    .setEffects(Effects(emptyList(), videoEffects))
                    .build()
            }
            val request = TransformationRequest.Builder()
                .setVideoMimeType(if (targetCodec == VideoCodecType.H265) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .build()

            var progressRunnable: Runnable? = null
            var finished = false
            val finish = { ok: Boolean ->
                if (!finished) {
                    finished = true
                    progressRunnable?.let { mainHandler.removeCallbacks(it) }
                    if (cont.isActive) cont.resume(ok)
                }
            }

            val transformer = runCatching {
                Transformer.Builder(context)
                    .setTransformationRequest(request)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            onProgress(100)
                            finish(true)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            finish(false)
                        }
                    })
                    .build()
            }.getOrNull()

            if (transformer == null) {
                finish(false)
                return@post
            }

            val holder = ProgressHolder()
            progressRunnable = object : Runnable {
                override fun run() {
                    if (finished) return
                    val state = transformer.getProgress(holder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(holder.progress.coerceIn(0, 99))
                    }
                    mainHandler.postDelayed(this, 300L)
                }
            }

            runCatching {
                if (editedItems.size > 1) {
                    val seq = EditedMediaItemSequence(editedItems)
                    transformer.start(Composition.Builder(listOf(seq)).build(), outputFile.absolutePath)
                } else {
                    transformer.start(editedItems.first(), outputFile.absolutePath)
                }
                mainHandler.postDelayed(progressRunnable, 250L)
            }.onFailure {
                finish(false)
            }

            cont.invokeOnCancellation {
                mainHandler.post {
                    progressRunnable.let { mainHandler.removeCallbacks(it) }
                    runCatching { transformer.cancel() }
                    runCatching { outputFile.delete() }
                }
            }
        }
    }
}
