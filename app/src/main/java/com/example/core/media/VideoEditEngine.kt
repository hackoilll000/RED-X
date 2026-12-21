package com.example.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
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
import java.io.File

data class EditExportRequest(
    val sourceFile: File,
    val outputFile: File,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L, // 0 = full duration
    val rotationDegrees: Float = 0f,
    val targetHeight: Int = 0, // 0 = keep original
    val targetFps: Int = 0, // 0 = keep original
    val playbackSpeed: Float = 1.0f,
    val removeAudio: Boolean = false,
    val extractAudioOnly: Boolean = false,
    val targetCodec: VideoCodecType = VideoCodecType.H264,
    val overlayText: String = "",
    val mergeSecondFile: File? = null,
)

sealed interface EditExportState {
    data object Idle : EditExportState
    data class Running(val progressPercent: Int, val statusText: String) : EditExportState
    data class Success(val outputFile: File, val durationMs: Long, val sizeBytes: Long) : EditExportState
    data class Error(val message: String) : EditExportState
    data object Cancelled : EditExportState
}

/**
 * Non-destructive video editing and transcoding engine built on AndroidX Media3 Transformer.
 * Always writes to a separate output file and validates the exported media before reporting success.
 */
@OptIn(UnstableApi::class)
class VideoEditEngine(private val context: Context) {

    private var activeTransformer: Transformer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null

    fun startExport(
        request: EditExportRequest,
        onState: (EditExportState) -> Unit,
    ) {
        mainHandler.post {
            if (!request.sourceFile.exists()) {
                onState(EditExportState.Error("Source video file not found."))
                return@post
            }
            if (request.sourceFile.canonicalPath == request.outputFile.canonicalPath) {
                onState(EditExportState.Error("Output must be a separate file to preserve the original recording."))
                return@post
            }

            request.outputFile.parentFile?.mkdirs()
            if (request.outputFile.exists()) request.outputFile.delete()

            val videoEffects = mutableListOf<Effect>()
            if (request.rotationDegrees != 0f) {
                videoEffects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees(request.rotationDegrees)
                        .build(),
                )
            }
            if (request.targetHeight > 0) {
                videoEffects.add(Presentation.createForHeight(request.targetHeight))
            }
            if (request.targetFps > 0) {
                videoEffects.add(FrameDropEffect.createDefaultFrameDropEffect(request.targetFps.toFloat()))
            }
            if (request.playbackSpeed != 1.0f) {
                videoEffects.add(SpeedChangeEffect(request.playbackSpeed))
            }
            if (request.overlayText.isNotBlank() && !request.extractAudioOnly) {
                videoEffects.add(OverlayEffect(listOf(createTextBitmapOverlay(request.overlayText.trim()))))
            }

            val clipConfig = MediaItem.ClippingConfiguration.Builder().apply {
                if (request.trimStartMs > 0L) setStartPositionMs(request.trimStartMs)
                if (request.trimEndMs > request.trimStartMs) setEndPositionMs(request.trimEndMs)
            }.build()

            val primaryMediaItem = MediaItem.Builder()
                .setUri(Uri.fromFile(request.sourceFile))
                .setClippingConfiguration(clipConfig)
                .build()

            val primaryEdited = EditedMediaItem.Builder(primaryMediaItem)
                .setRemoveAudio(request.removeAudio && !request.extractAudioOnly)
                .setRemoveVideo(request.extractAudioOnly)
                .setEffects(Effects(emptyList(), if (request.extractAudioOnly) emptyList() else videoEffects))
                .build()

            val transformRequest = TransformationRequest.Builder().apply {
                if (request.extractAudioOnly) {
                    setAudioMimeType(MimeTypes.AUDIO_AAC)
                } else {
                    setVideoMimeType(
                        if (request.targetCodec == VideoCodecType.H265) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264,
                    )
                    if (!request.removeAudio) {
                        setAudioMimeType(MimeTypes.AUDIO_AAC)
                    }
                }
            }.build()

            val transformer = Transformer.Builder(context)
                .setTransformationRequest(transformRequest)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        stopProgressPolling()
                        activeTransformer = null
                        val meta = MediaValidator.validate(request.outputFile)
                        if (meta.isValid) {
                            onState(
                                EditExportState.Success(
                                    outputFile = request.outputFile,
                                    durationMs = meta.durationMs,
                                    sizeBytes = meta.sizeBytes,
                                ),
                            )
                        } else {
                            onState(EditExportState.Error("Export finished but output failed validation: ${meta.reason}"))
                        }
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        stopProgressPolling()
                        activeTransformer = null
                        runCatching { request.outputFile.delete() }
                        onState(EditExportState.Error(exportException.message ?: "Export failed during transcoding."))
                    }
                })
                .build()

            activeTransformer = transformer
            onState(EditExportState.Running(0, "Initializing Media3 Transformer..."))

            if (request.mergeSecondFile != null && request.mergeSecondFile.exists() && !request.extractAudioOnly) {
                val secondEdited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(request.mergeSecondFile)))
                    .setRemoveAudio(request.removeAudio)
                    .build()
                val sequence = EditedMediaItemSequence(primaryEdited, secondEdited)
                val composition = Composition.Builder(listOf(sequence)).build()
                transformer.start(composition, request.outputFile.absolutePath)
            } else {
                transformer.start(primaryEdited, request.outputFile.absolutePath)
            }

            startProgressPolling(transformer, onState)
        }
    }

    fun cancel(onState: (EditExportState) -> Unit) {
        mainHandler.post {
            stopProgressPolling()
            activeTransformer?.cancel()
            activeTransformer = null
            onState(EditExportState.Cancelled)
        }
    }

    private fun startProgressPolling(transformer: Transformer, onState: (EditExportState) -> Unit) {
        val holder = ProgressHolder()
        val startMs = System.currentTimeMillis()
        val runnable = object : Runnable {
            override fun run() {
                if (activeTransformer == null) return
                val state = transformer.getProgress(holder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE && holder.progress > 2) {
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.5)
                    val totalEstSec = elapsedSec * (100.0 / holder.progress.toDouble())
                    val etaSec = (totalEstSec - elapsedSec).toLong().coerceAtLeast(0L)
                    onState(EditExportState.Running(holder.progress, "Exporting ${holder.progress}% • ~${etaSec}s left"))
                } else {
                    onState(EditExportState.Running(5, "Processing media pipeline..."))
                }
                mainHandler.postDelayed(this, 300L)
            }
        }
        progressRunnable = runnable
        mainHandler.postDelayed(runnable, 250L)
    }

    private fun stopProgressPolling() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
    }

    private fun createTextBitmapOverlay(text: String): BitmapOverlay {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            isFakeBoldText = true
        }
        val textWidth = paint.measureText(text)
        val padX = 36f
        val padY = 22f
        val width = (textWidth + padX * 2).toInt().coerceIn(220, 1280)
        val height = (68 + padY * 2).toInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(175, 16, 20, 26)
        }
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 22f, 22f, bgPaint)
        canvas.drawText(text, padX, height / 2f + 14f, paint)
        return BitmapOverlay.createStaticBitmapOverlay(bitmap)
    }
}
