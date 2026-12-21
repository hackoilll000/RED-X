package com.example.core.media

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.example.core.model.AudioConfig
import com.example.core.model.AudioSourceType
import com.example.core.model.VideoConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

data class PipelineStats(
    val elapsedMs: Long,
    val observedFps: Float,
    val droppedFrames: Int,
    val bytesWritten: Long,
    val audioDb: Float,
    val audioClipping: Boolean,
    val audioSilent: Boolean,
    val audioStatus: String,
    val segmentIndex: Int,
    val encoderName: String,
    val avSyncDriftMs: Long = 0L,
)

/**
 * Production-grade MediaProjection + VirtualDisplay + MediaCodec + MediaMuxer screen capture pipeline.
 * Supports:
 * - H.264/AVC and H.265/HEVC hardware-preferred encoding
 * - Independent finalized MP4 segments (never arbitrary byte splits!)
 * - Pause/Resume with monotonic PTS offset
 * - Mic, permitted Internal Playback Audio (API 29+), Mic+Internal mix, or Muted
 * - Live FPS, dropped-frame, byte count, and audio dB/clipping/silence telemetry
 * - Safe single-frame PNG screenshot capture
 */
class ScreenCapturePipeline(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val videoConfig: VideoConfig,
    private val audioConfig: AudioConfig,
    private val densityDpi: Int,
    private val segmentDurationSec: Int,
    private val createSegmentFile: (Int) -> File,
    private val onSegmentStarted: (Int, File) -> Unit,
    private val onSegmentFinalized: (Int, File) -> Unit,
    private val onStatsUpdate: (PipelineStats) -> Unit,
    private val onFatalError: (String, String) -> Unit,
) {
    private var virtualDisplay: VirtualDisplay? = null
    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var micRecord: AudioRecord? = null
    private var internalRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var samplesWrittenInSegment = 0L

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var rotateSegmentRequested = false

    private var currentSegmentIndex = 1
    private var currentSegmentFile: File? = null
    private var segmentStartMs = 0L
    private var sessionStartMs = 0L
    private var pauseStartMs = 0L
    private var pausedTotalMs = 0L
    private var encoderName = "Hardware Auto"

    private var videoThread: Thread? = null
    private var audioThread: Thread? = null
    private var lastFrameCount = 0
    private var droppedFrames = 0
    private var bytesWritten = 0L

    @Volatile private var audioDb = -60f
    @Volatile private var audioClipping = false
    @Volatile private var audioSilent = false
    @Volatile private var audioStatus = "Ready"
    @Volatile private var micMuted = false
    @Volatile private var lastVideoPtsUs = 0L
    @Volatile private var lastAudioPtsUs = 0L
    private var useAudio = false
    private val muxerLock = Any()

    private var cachedVideoFormat: MediaFormat? = null
    private var cachedAudioFormat: MediaFormat? = null

    private var actualWidth = (videoConfig.width / 2) * 2
    private var actualHeight = (videoConfig.height / 2) * 2

    fun start(): Result<Unit> = runCatching {
        require(!running) { "Capture pipeline already active" }
        actualWidth = (videoConfig.width / 2) * 2
        actualHeight = (videoConfig.height / 2) * 2

        val selectedEncoderCap = DeviceCapabilityInspector.selectEncoder(videoConfig)
        encoderName = selectedEncoderCap?.codecName ?: "default-${videoConfig.codec.mimeType}"

        val vFormat = MediaFormat.createVideoFormat(videoConfig.codec.mimeType, actualWidth, actualHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, videoConfig.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, videoConfig.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, videoConfig.keyframeIntervalSec.coerceAtLeast(1))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0) // predictable latency & segment cuts
            }
        }

        val vCodec = if (selectedEncoderCap != null) {
            runCatching { MediaCodec.createByCodecName(selectedEncoderCap.codecName) }
                .getOrElse { MediaCodec.createEncoderByType(videoConfig.codec.mimeType) }
        } else {
            MediaCodec.createEncoderByType(videoConfig.codec.mimeType)
        }
        vCodec.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = vCodec.createInputSurface()
        vCodec.start()
        videoEncoder = vCodec
        inputSurface = surface

        useAudio = initAudioPipeline()

        // Create initial segment file & muxer
        currentSegmentIndex = 1
        currentSegmentFile = createSegmentFile(currentSegmentIndex)
        openMuxerForCurrentSegment()
        onSegmentStarted(currentSegmentIndex, currentSegmentFile!!)

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "CaptureStudioDisplay",
            actualWidth,
            actualHeight,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null,
        )

        running = true
        paused = false
        sessionStartMs = System.currentTimeMillis()
        segmentStartMs = sessionStartMs

        startDrainLoops()
    }.onFailure {
        releaseAll()
    }

    @SuppressLint("MissingPermission")
    private fun initAudioPipeline(): Boolean {
        if (audioConfig.source == AudioSourceType.MUTED) {
            audioStatus = "Muted by user"
            return false
        }

        val channelMask = if (audioConfig.channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
        val minBuf = AudioRecord.getMinBufferSize(audioConfig.sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) {
            audioStatus = "Audio sample rate unsupported"
            return false
        }
        val bufSize = maxOf(minBuf * 2, 8192)

        if (audioConfig.source == AudioSourceType.MIC || audioConfig.source == AudioSourceType.MIC_AND_INTERNAL) {
            micRecord = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    audioConfig.sampleRateHz,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize,
                ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            }.getOrNull()
        }

        if ((audioConfig.source == AudioSourceType.INTERNAL || audioConfig.source == AudioSourceType.MIC_AND_INTERNAL) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        ) {
            internalRecord = runCatching {
                val cfg = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(audioConfig.sampleRateHz)
                    .setChannelMask(channelMask)
                    .build()
                AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(bufSize)
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            }.getOrNull()
        }

        if (micRecord == null && internalRecord == null) {
            audioStatus = if (audioConfig.source == AudioSourceType.INTERNAL) {
                "Internal audio unavailable; video only"
            } else {
                "Mic unavailable; video only"
            }
            return false
        }

        val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, audioConfig.sampleRateHz, audioConfig.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, audioConfig.bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufSize)
        }
        return runCatching {
            val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aCodec.start()
            audioEncoder = aCodec
            audioStatus = when {
                micRecord != null && internalRecord != null -> "Mic + Internal active"
                internalRecord != null -> "Internal audio active"
                else -> "Microphone active"
            }
            true
        }.getOrElse {
            audioStatus = "AAC encoder init failed; video only"
            runCatching { micRecord?.release() }
            runCatching { internalRecord?.release() }
            micRecord = null
            internalRecord = null
            false
        }
    }

    private fun openMuxerForCurrentSegment() {
        val file = currentSegmentFile ?: error("Missing segment file")
        file.parentFile?.mkdirs()
        synchronized(muxerLock) {
            val m = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            samplesWrittenInSegment = 0L
            // If encoder formats are already known (after segment rotation), register them immediately
            cachedVideoFormat?.let {
                videoTrackIndex = m.addTrack(it)
            }
            if (useAudio) {
                cachedAudioFormat?.let {
                    audioTrackIndex = m.addTrack(it)
                }
            }
            maybeStartMuxerLocked()
        }
    }

    private fun maybeStartMuxerLocked() {
        if (muxerStarted) return
        val readyVideo = videoTrackIndex >= 0
        val readyAudio = !useAudio || audioTrackIndex >= 0
        if (readyVideo && readyAudio) {
            muxer?.start()
            muxerStarted = true
        }
    }

    private fun startDrainLoops() {
        // Video drain + telemetry thread
        videoThread = Thread({
            val info = MediaCodec.BufferInfo()
            var fpsWindowStartMs = System.currentTimeMillis()
            var fpsFrames = 0
            var observedFps = 0f
            var lastStatsEmitMs = 0L

            try {
                while (running) {
                    val codec = videoEncoder ?: break
                    val nowMs = System.currentTimeMillis()

                    if (paused) {
                        if (pauseStartMs == 0L) pauseStartMs = nowMs
                        Thread.sleep(20L)
                        continue
                    } else if (pauseStartMs != 0L) {
                        pausedTotalMs += (nowMs - pauseStartMs)
                        pauseStartMs = 0L
                    }

                    // Segment rotation request on duration threshold
                    if (segmentDurationSec > 0 && (nowMs - segmentStartMs) >= segmentDurationSec * 1000L) {
                        rotateSegmentRequested = true
                        requestSyncFrame()
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            synchronized(muxerLock) {
                                cachedVideoFormat = codec.outputFormat
                                if (!muxerStarted && videoTrackIndex < 0) {
                                    videoTrackIndex = muxer?.addTrack(codec.outputFormat) ?: -1
                                    maybeStartMuxerLocked()
                                }
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            val isKeyFrame = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0

                            if (rotateSegmentRequested && isKeyFrame && !isConfig && muxerStarted) {
                                rotateSegmentSafely()
                                rotateSegmentRequested = false
                            }

                            if (outBuf != null && info.size > 0 && !isConfig) {
                                synchronized(muxerLock) {
                                    if (muxerStarted && videoTrackIndex >= 0) {
                                        val rawAdjPtsUs = (info.presentationTimeUs - pausedTotalMs * 1000L).coerceAtLeast(0L)
                                        val adjPtsUs = if (samplesWrittenInSegment > 0L && rawAdjPtsUs <= lastVideoPtsUs) {
                                            lastVideoPtsUs + 1L
                                        } else {
                                            rawAdjPtsUs
                                        }
                                        val adjustedInfo = MediaCodec.BufferInfo().apply {
                                            set(info.offset, info.size, adjPtsUs, info.flags)
                                        }
                                        outBuf.position(info.offset)
                                        outBuf.limit(info.offset + info.size)
                                        runCatching {
                                            muxer?.writeSampleData(videoTrackIndex, outBuf, adjustedInfo)
                                            lastVideoPtsUs = adjPtsUs
                                            bytesWritten += info.size
                                            samplesWrittenInSegment++
                                            fpsFrames++
                                        }.onFailure { err ->
                                            onFatalError("MUX-WRITE-001", "Disk write failed: ${err.message}")
                                            running = false
                                        }
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                        }
                    }

                    val elapsedWindow = nowMs - fpsWindowStartMs
                    if (elapsedWindow >= 1000L) {
                        observedFps = fpsFrames * (1000f / elapsedWindow)
                        val expected = videoConfig.fps * (elapsedWindow / 1000f)
                        if (observedFps < expected * 0.85f && fpsFrames > 0) {
                            droppedFrames += (expected - fpsFrames).toInt().coerceAtLeast(0)
                        }
                        lastFrameCount = fpsFrames
                        fpsFrames = 0
                        fpsWindowStartMs = nowMs
                    }

                    if (nowMs - lastStatsEmitMs >= 450L) {
                        lastStatsEmitMs = nowMs
                        val activeElapsedMs = (nowMs - sessionStartMs - pausedTotalMs).coerceAtLeast(0L)
                        onStatsUpdate(
                            PipelineStats(
                                elapsedMs = activeElapsedMs,
                                observedFps = observedFps,
                                droppedFrames = droppedFrames,
                                bytesWritten = bytesWritten,
                                audioDb = audioDb,
                                audioClipping = audioClipping,
                                audioSilent = audioSilent,
                                audioStatus = audioStatus,
                                segmentIndex = currentSegmentIndex,
                                encoderName = encoderName,
                                avSyncDriftMs = if (useAudio && lastVideoPtsUs > 0L && lastAudioPtsUs > 0L) {
                                    (lastVideoPtsUs - lastAudioPtsUs) / 1000L
                                } else 0L,
                            ),
                        )
                    }
                }
            } catch (t: Throwable) {
                onFatalError("ENC-VIDEO-001", "Video encoding stopped unexpectedly: ${t.message}")
            }
        }, "CaptureStudio-VideoDrain").apply { start() }

        // Audio record + AAC drain thread
        if (useAudio) {
            audioThread = Thread({
                val micShorts = ShortArray(1024)
                val intShorts = ShortArray(1024)
                val pcmBytes = ByteBuffer.allocate(2048)
                val info = MediaCodec.BufferInfo()
                var totalAudioFrames = 0L
                var silentSinceMs = 0L

                runCatching { micRecord?.startRecording() }
                runCatching { internalRecord?.startRecording() }

                try {
                    while (running) {
                        if (paused) {
                            Thread.sleep(20L)
                            continue
                        }
                        val aCodec = audioEncoder ?: break
                        val readMic = micRecord?.read(micShorts, 0, micShorts.size) ?: 0
                        val readInt = internalRecord?.read(intShorts, 0, intShorts.size) ?: 0
                        val count = when {
                            readMic > 0 && readInt > 0 -> minOf(readMic, readInt)
                            readMic > 0 -> readMic
                            readInt > 0 -> readInt
                            else -> 0
                        }
                        if (count > 0) {
                            if (micMuted && readMic > 0) {
                                java.util.Arrays.fill(micShorts, 0, readMic, 0.toShort())
                            }
                            val mixed = when {
                                readMic > 0 && readInt > 0 -> AudioMeterMath.mixPcm16(micShorts, intShorts, count)
                                readMic > 0 -> micShorts
                                else -> intShorts
                            }
                            val (db, clipping) = AudioMeterMath.computeRmsDb(mixed, count)
                            audioDb = db
                            audioClipping = clipping
                            audioStatus = when {
                                micMuted && internalRecord != null -> "Mic muted • Internal active"
                                micMuted -> "Mic muted"
                                micRecord != null && internalRecord != null -> "Mic + Internal active"
                                internalRecord != null -> "Internal audio active"
                                else -> "Microphone active"
                            }
                            val now = System.currentTimeMillis()
                            if (db < -52f) {
                                if (silentSinceMs == 0L) silentSinceMs = now
                            } else {
                                silentSinceMs = 0L
                            }
                            audioSilent = silentSinceMs > 0L && (now - silentSinceMs) > 4000L

                            pcmBytes.clear()
                            pcmBytes.asShortBuffer().put(mixed, 0, count)
                            val len = count * 2

                            val inIdx = aCodec.dequeueInputBuffer(8_000L)
                            if (inIdx >= 0) {
                                val buf = aCodec.getInputBuffer(inIdx)
                                buf?.clear()
                                val put = minOf(len, buf?.remaining() ?: 0)
                                buf?.put(pcmBytes.array(), 0, put)
                                val ptsUs = (totalAudioFrames * 1_000_000L) / audioConfig.sampleRateHz.toLong()
                                aCodec.queueInputBuffer(inIdx, 0, put, ptsUs, 0)
                                totalAudioFrames += (put / (2 * audioConfig.channels)).toLong()
                            }
                        }

                        var outIdx = aCodec.dequeueOutputBuffer(info, 2_000L)
                        while (outIdx != MediaCodec.INFO_TRY_AGAIN_LATER) {
                            when {
                                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    synchronized(muxerLock) {
                                        cachedAudioFormat = aCodec.outputFormat
                                        if (!muxerStarted && audioTrackIndex < 0) {
                                            audioTrackIndex = muxer?.addTrack(aCodec.outputFormat) ?: -1
                                            maybeStartMuxerLocked()
                                        }
                                    }
                                }
                                outIdx >= 0 -> {
                                    val outBuf = aCodec.getOutputBuffer(outIdx)
                                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                    if (outBuf != null && info.size > 0 && !isConfig) {
                                        synchronized(muxerLock) {
                                            if (muxerStarted && audioTrackIndex >= 0) {
                                                val safeAudioPtsUs = if (samplesWrittenInSegment > 0L && info.presentationTimeUs <= lastAudioPtsUs) {
                                                    lastAudioPtsUs + 1L
                                                } else {
                                                    info.presentationTimeUs.coerceAtLeast(0L)
                                                }
                                                val audioInfo = MediaCodec.BufferInfo().apply {
                                                    set(info.offset, info.size, safeAudioPtsUs, info.flags)
                                                }
                                                outBuf.position(info.offset)
                                                outBuf.limit(info.offset + info.size)
                                                runCatching {
                                                    muxer?.writeSampleData(audioTrackIndex, outBuf, audioInfo)
                                                    lastAudioPtsUs = safeAudioPtsUs
                                                    bytesWritten += info.size
                                                    samplesWrittenInSegment++
                                                }
                                            }
                                        }
                                    }
                                    aCodec.releaseOutputBuffer(outIdx, false)
                                }
                            }
                            outIdx = aCodec.dequeueOutputBuffer(info, 0L)
                        }
                    }
                } catch (t: Throwable) {
                    audioStatus = "Audio error: ${t.message}"
                }
            }, "CaptureStudio-AudioDrain").apply { start() }
        }
    }

    private fun rotateSegmentSafely() {
        val finishedIdx = currentSegmentIndex
        val finishedFile = currentSegmentFile
        synchronized(muxerLock) {
            if (muxerStarted && samplesWrittenInSegment > 0L) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
            videoTrackIndex = -1
            audioTrackIndex = -1
            samplesWrittenInSegment = 0L
        }
        if (finishedFile != null) {
            onSegmentFinalized(finishedIdx, finishedFile)
        }
        currentSegmentIndex++
        segmentStartMs = System.currentTimeMillis()
        currentSegmentFile = createSegmentFile(currentSegmentIndex)
        openMuxerForCurrentSegment()
        onSegmentStarted(currentSegmentIndex, currentSegmentFile!!)
    }

    private fun requestSyncFrame() {
        runCatching {
            val b = Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
            videoEncoder?.setParameters(b)
        }
    }

    fun setPaused(pause: Boolean) {
        paused = pause
    }

    fun setMicMuted(muted: Boolean) {
        micMuted = muted
    }

    fun isMicMuted(): Boolean = micMuted

    fun resizeVirtualDisplay(newWidth: Int, newHeight: Int, newDpi: Int) {
        val w = (newWidth / 2) * 2
        val h = (newHeight / 2) * 2
        runCatching { virtualDisplay?.resize(w, h, newDpi) }
    }

    /**
     * Captures a single lossless PNG frame from the active MediaProjection session without stopping video capture.
     */
    fun captureScreenshot(outputFile: File, onComplete: (File?) -> Unit) {
        val ht = HandlerThread("CaptureStudio-Shot").apply { start() }
        val handler = Handler(ht.looper)
        val reader = ImageReader.newInstance(actualWidth, actualHeight, PixelFormat.RGBA_8888, 2)
        val shotDisplay = runCatching {
            mediaProjection.createVirtualDisplay(
                "CaptureStudioShot",
                actualWidth,
                actualHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )
        }.getOrNull()

        if (shotDisplay == null) {
            reader.close()
            ht.quitSafely()
            onComplete(null)
            return
        }

        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            var saved: File? = null
            try {
                val plane = img.planes[0]
                val buffer: ByteBuffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * actualWidth
                val bmp = Bitmap.createBitmap(
                    actualWidth + rowPadding / pixelStride,
                    actualHeight,
                    Bitmap.Config.ARGB_8888,
                )
                bmp.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bmp, 0, 0, actualWidth, actualHeight)
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { out ->
                    cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                cropped.recycle()
                bmp.recycle()
                saved = outputFile
            } catch (_: Throwable) {
                saved = null
            } finally {
                img.close()
                r.setOnImageAvailableListener(null, null)
                runCatching { shotDisplay.release() }
                runCatching { r.close() }
                ht.quitSafely()
                onComplete(saved)
            }
        }, handler)
    }

    fun stopAndFinalize(): List<File> {
        running = false
        paused = false
        runCatching { videoEncoder?.signalEndOfInputStream() }
        videoThread?.join(2500L)
        audioThread?.join(1500L)
        videoThread = null
        audioThread = null

        val lastFile = currentSegmentFile
        val lastIdx = currentSegmentIndex
        releaseAll()
        if (lastFile != null) {
            onSegmentFinalized(lastIdx, lastFile)
        }
        return listOfNotNull(lastFile)
    }

    private fun releaseAll() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching { micRecord?.stop() }
        runCatching { micRecord?.release() }
        micRecord = null

        runCatching { internalRecord?.stop() }
        runCatching { internalRecord?.release() }
        internalRecord = null

        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null

        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null

        runCatching { inputSurface?.release() }
        inputSurface = null

        synchronized(muxerLock) {
            if (muxerStarted && samplesWrittenInSegment > 0L) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
            samplesWrittenInSegment = 0L
        }
    }
}
