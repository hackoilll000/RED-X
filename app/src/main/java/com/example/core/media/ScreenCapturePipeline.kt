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
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import com.example.core.model.AudioConfig
import com.example.core.model.AudioSourceType
import com.example.core.model.VideoCodecType
import com.example.core.model.VideoConfig
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Arrays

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
 * High-reliability MediaProjection + VirtualDisplay + MediaCodec + MediaMuxer screen capture pipeline.
 *
 * Key engineering guarantees:
 * - Zero-based monotonic A/V timeline per segment so video and audio stay tightly synchronized.
 * - Explicit LITTLE_ENDIAN PCM byte layout for AAC encoding (prevents garbled/static voice bugs).
 * - Non-dropping dual PcmRingBuffer reader threads for Mic + Internal audio (prevents cut audio).
 * - Optional hardware NoiseSuppressor, AcousticEchoCanceler, DC-offset filter, fade-in, and soft-knee limiter.
 * - Full EOS drain on BOTH video and audio encoders during stop (no truncated final words/frames).
 * - Smooth CFR-friendly encoder hints (repeat-previous-frame, VBR, BT.709 colorspace, High profile with fallback).
 * - Keyframe-aligned segment start/rotation/resume for crisp playback & seeking from frame 0.
 */
class ScreenCapturePipeline(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val videoConfig: VideoConfig,
    private val audioConfig: AudioConfig,
    private val densityDpi: Int,
    private val segmentDurationSec: Int,
    private val enableNoiseSuppression: Boolean = true,
    private val enableVoiceEnhance: Boolean = true,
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
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var muxer: MediaMuxer? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private var videoSamplesInSegment = 0L
    private var audioSamplesInSegment = 0L
    private var segmentVideoBasePtsUs = -1L
    private var segmentAudioBasePtsUs = -1L
    private var awaitingFirstKeyFrameInSegment = true

    @Volatile private var running = false
    @Volatile private var stopping = false
    @Volatile private var paused = false
    @Volatile private var rotateSegmentRequested = false
    @Volatile private var resumeKeyframeNeeded = false
    @Volatile private var audioNeedsFadeIn = true

    private var currentSegmentIndex = 1
    private var currentSegmentFile: File? = null
    private var segmentStartMs = 0L
    private var sessionStartMs = 0L
    @Volatile private var pauseStartMs = 0L
    @Volatile private var pausedTotalMs = 0L
    private var encoderName = "Hardware Auto"

    private var videoThread: Thread? = null
    private var audioThread: Thread? = null
    private var micReaderThread: Thread? = null
    private var intReaderThread: Thread? = null
    private var droppedFrames = 0
    @Volatile private var bytesWritten = 0L

    @Volatile private var audioDb = -60f
    @Volatile private var audioClipping = false
    @Volatile private var audioSilent = false
    @Volatile private var audioStatus = "Ready"
    @Volatile private var micMuted = false
    @Volatile private var lastVideoPtsUs = -1L
    @Volatile private var lastAudioPtsUs = -1L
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

        val vCodec = configureVideoEncoderWithFallback(selectedEncoderCap?.codecName)
        val surface = vCodec.createInputSurface()
        vCodec.start()
        videoEncoder = vCodec
        inputSurface = surface

        useAudio = initAudioPipeline()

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
        stopping = false
        paused = false
        sessionStartMs = System.currentTimeMillis()
        segmentStartMs = sessionStartMs

        startDrainLoops()
    }.onFailure {
        releaseAll()
    }

    private fun configureVideoEncoderWithFallback(preferredCodecName: String?): MediaCodec {
        val createCodec = {
            if (preferredCodecName != null) {
                runCatching { MediaCodec.createByCodecName(preferredCodecName) }
                    .getOrElse { MediaCodec.createEncoderByType(videoConfig.codec.mimeType) }
            } else {
                MediaCodec.createEncoderByType(videoConfig.codec.mimeType)
            }
        }

        val effectiveBitrate = computeOptimalBitrateBps(actualWidth, actualHeight, videoConfig.fps, videoConfig.bitrateBps)
        val repeatUs = maxOf(100_000L, (1_000_000L / videoConfig.fps.coerceAtLeast(15)) * 2L)

        // Attempt 1: Full studio-clarity format (VBR + BT.709 + High profile + repeat frame + realtime hint)
        val studioFormat = MediaFormat.createVideoFormat(videoConfig.codec.mimeType, actualWidth, actualHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, effectiveBitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, videoConfig.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, videoConfig.keyframeIntervalSec.coerceIn(1, 3))
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, repeatUs)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // realtime priority
            setInteger(MediaFormat.KEY_OPERATING_RATE, videoConfig.fps)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            if (videoConfig.codec == VideoCodecType.H264) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
        }

        val firstCodec = createCodec()
        val firstOk = runCatching {
            firstCodec.configure(studioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }.isSuccess
        if (firstOk) return firstCodec
        runCatching { firstCodec.release() }

        // Attempt 2: Broad-compatibility smooth format (drops optional profile/level/operating-rate quirks)
        val compatFormat = MediaFormat.createVideoFormat(videoConfig.codec.mimeType, actualWidth, actualHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, effectiveBitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, videoConfig.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, videoConfig.keyframeIntervalSec.coerceIn(1, 3))
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, repeatUs)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
        }
        val secondCodec = createCodec()
        val secondOk = runCatching {
            secondCodec.configure(compatFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }.isSuccess
        if (secondOk) return secondCodec
        runCatching { secondCodec.release() }

        // Attempt 3: Guaranteed baseline fallback format
        val safeFormat = MediaFormat.createVideoFormat(videoConfig.codec.mimeType, actualWidth, actualHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, videoConfig.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, videoConfig.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, videoConfig.keyframeIntervalSec.coerceAtLeast(1))
        }
        val finalCodec = createCodec()
        finalCodec.configure(safeFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return finalCodec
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
        val bufSize = maxOf(minBuf * 4, 16_384)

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

        if (enableNoiseSuppression && micRecord != null) {
            runCatching {
                if (NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = NoiseSuppressor.create(micRecord!!.audioSessionId)?.apply { enabled = true }
                }
            }
            if (internalRecord != null) {
                runCatching {
                    if (AcousticEchoCanceler.isAvailable()) {
                        echoCanceler = AcousticEchoCanceler.create(micRecord!!.audioSessionId)?.apply { enabled = true }
                    }
                }
            }
        }

        val targetAudioBitrate = audioConfig.bitrateBps.coerceAtLeast(128_000)
        val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, audioConfig.sampleRateHz, audioConfig.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, targetAudioBitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufSize)
        }
        return runCatching {
            val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aCodec.start()
            audioEncoder = aCodec
            audioStatus = when {
                micRecord != null && internalRecord != null -> "Mic + Internal (Synced)"
                internalRecord != null -> "Internal audio active"
                enableNoiseSuppression -> "Clear Mic active"
                else -> "Microphone active"
            }
            true
        }.getOrElse {
            audioStatus = "AAC encoder init failed; video only"
            runCatching { noiseSuppressor?.release() }
            runCatching { echoCanceler?.release() }
            noiseSuppressor = null
            echoCanceler = null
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
            videoSamplesInSegment = 0L
            audioSamplesInSegment = 0L
            segmentVideoBasePtsUs = -1L
            segmentAudioBasePtsUs = -1L
            lastVideoPtsUs = -1L
            lastAudioPtsUs = -1L
            awaitingFirstKeyFrameInSegment = true
            cachedVideoFormat?.let { videoTrackIndex = m.addTrack(it) }
            if (useAudio) {
                cachedAudioFormat?.let { audioTrackIndex = m.addTrack(it) }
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
            requestSyncFrame()
        }
    }

    private fun startDrainLoops() {
        videoThread = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            val info = MediaCodec.BufferInfo()
            val writeInfo = MediaCodec.BufferInfo()
            var fpsWindowStartMs = System.currentTimeMillis()
            var fpsFrames = 0
            var observedFps = 0f
            var lastStatsEmitMs = 0L
            var eosDrainTries = 0

            try {
                while (running) {
                    val codec = videoEncoder ?: break
                    val nowMs = System.currentTimeMillis()

                    if (paused && !stopping) {
                        if (pauseStartMs == 0L) pauseStartMs = nowMs
                        Thread.sleep(16L)
                        continue
                    } else if (pauseStartMs != 0L) {
                        pausedTotalMs += (nowMs - pauseStartMs)
                        pauseStartMs = 0L
                    }

                    if (resumeKeyframeNeeded) {
                        resumeKeyframeNeeded = false
                        requestSyncFrame()
                    }

                    if (!stopping && segmentDurationSec > 0 && (nowMs - segmentStartMs) >= segmentDurationSec * 1000L) {
                        rotateSegmentRequested = true
                        requestSyncFrame()
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, if (stopping) 15_000L else 10_000L)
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
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (stopping) {
                                eosDrainTries++
                                if (eosDrainTries > 25) break
                            }
                        }
                        outIdx >= 0 -> {
                            eosDrainTries = 0
                            val outBuf = codec.getOutputBuffer(outIdx)
                            val isKeyFrame = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                            if (!stopping && rotateSegmentRequested && isKeyFrame && !isConfig && muxerStarted) {
                                rotateSegmentSafely()
                                rotateSegmentRequested = false
                            }

                            if (outBuf != null && info.size > 0 && !isConfig) {
                                synchronized(muxerLock) {
                                    if (muxerStarted && videoTrackIndex >= 0) {
                                        if (awaitingFirstKeyFrameInSegment) {
                                            if (isKeyFrame) {
                                                awaitingFirstKeyFrameInSegment = false
                                                segmentVideoBasePtsUs = info.presentationTimeUs
                                            } else {
                                                // Drop non-IDR leading frame so playback starts razor-sharp at frame 0.
                                                requestSyncFrame()
                                            }
                                        }
                                        if (!awaitingFirstKeyFrameInSegment) {
                                            val rawZeroBased = (info.presentationTimeUs - segmentVideoBasePtsUs).coerceAtLeast(0L)
                                            val adjPtsUs = if (videoSamplesInSegment > 0L && rawZeroBased <= lastVideoPtsUs) {
                                                lastVideoPtsUs + (1_000_000L / videoConfig.fps.coerceAtLeast(15))
                                            } else {
                                                rawZeroBased
                                            }
                                            writeInfo.set(info.offset, info.size, adjPtsUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                                            outBuf.position(info.offset)
                                            outBuf.limit(info.offset + info.size)
                                            runCatching {
                                                muxer?.writeSampleData(videoTrackIndex, outBuf, writeInfo)
                                                lastVideoPtsUs = adjPtsUs
                                                bytesWritten += info.size
                                                videoSamplesInSegment++
                                                fpsFrames++
                                            }.onFailure { err ->
                                                onFatalError("MUX-WRITE-001", "Disk write failed: ${err.message}")
                                                running = false
                                            }
                                        }
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (isEos && stopping) break
                        }
                    }

                    val elapsedWindow = nowMs - fpsWindowStartMs
                    if (elapsedWindow >= 1000L) {
                        observedFps = fpsFrames * (1000f / elapsedWindow)
                        val expected = videoConfig.fps * (elapsedWindow / 1000f)
                        if (observedFps < expected * 0.85f && fpsFrames > 0) {
                            droppedFrames += (expected - fpsFrames).toInt().coerceAtLeast(0)
                        }
                        fpsFrames = 0
                        fpsWindowStartMs = nowMs
                    }

                    if (!stopping && nowMs - lastStatsEmitMs >= 450L) {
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
                                avSyncDriftMs = if (useAudio && lastVideoPtsUs >= 0L && lastAudioPtsUs >= 0L) {
                                    (lastVideoPtsUs - lastAudioPtsUs) / 1000L
                                } else 0L,
                            ),
                        )
                    }
                }
            } catch (t: Throwable) {
                if (!stopping) {
                    onFatalError("ENC-VIDEO-001", "Video encoding stopped unexpectedly: ${t.message}")
                }
            }
        }, "CaptureStudio-VideoDrain").apply { start() }

        if (useAudio) {
            startAudioLoop()
        }
    }

    private fun startAudioLoop() {
        val mic = micRecord
        val internal = internalRecord
        val dualSource = mic != null && internal != null
        val ringCap = audioConfig.sampleRateHz * audioConfig.channels // 1 second ring cushion
        val micRing = if (dualSource) PcmRingBuffer(ringCap) else null
        val intRing = if (dualSource) PcmRingBuffer(ringCap) else null

        runCatching { mic?.startRecording() }
        runCatching { internal?.startRecording() }

        if (dualSource && micRing != null && intRing != null) {
            micReaderThread = Thread({
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                val tmp = ShortArray(1024)
                while (running && !stopping) {
                    val n = mic.read(tmp, 0, tmp.size)
                    if (n > 0) {
                        if (!paused) {
                            if (micMuted) Arrays.fill(tmp, 0, n, 0.toShort())
                            micRing.write(tmp, 0, n)
                        }
                    } else if (n == AudioRecord.ERROR_DEAD_OBJECT || n == AudioRecord.ERROR_INVALID_OPERATION) {
                        break
                    }
                }
            }, "CaptureStudio-MicReader").apply { start() }

            intReaderThread = Thread({
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                val tmp = ShortArray(1024)
                while (running && !stopping) {
                    val n = internal.read(tmp, 0, tmp.size)
                    if (n > 0) {
                        if (!paused) intRing.write(tmp, 0, n)
                    } else if (n == AudioRecord.ERROR_DEAD_OBJECT || n == AudioRecord.ERROR_INVALID_OPERATION) {
                        break
                    }
                }
            }, "CaptureStudio-InternalReader").apply { start() }
        }

        audioThread = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            val micShorts = ShortArray(1024)
            val intShorts = ShortArray(1024)
            val mixShorts = ShortArray(1024)
            val pcmBytes = ByteArray(2048)
            val info = MediaCodec.BufferInfo()
            val writeInfo = MediaCodec.BufferInfo()
            val dcFilter = DcOffsetRemover(audioConfig.channels)
            var totalAudioFrames = 0L
            var silentSinceMs = 0L
            var eosSent = false
            var eosDrainTries = 0

            try {
                while (running) {
                    val aCodec = audioEncoder ?: break

                    if (paused && !stopping) {
                        audioNeedsFadeIn = true
                        dcFilter.reset()
                        micRing?.clear()
                        intRing?.clear()
                        if (!dualSource) {
                            mic?.read(micShorts, 0, micShorts.size, AudioRecord.READ_NON_BLOCKING)
                            internal?.read(intShorts, 0, intShorts.size, AudioRecord.READ_NON_BLOCKING)
                        }
                        Thread.sleep(16L)
                        continue
                    }

                    if (!stopping) {
                        var count = 0
                        val mixed: ShortArray = if (dualSource && micRing != null && intRing != null) {
                            val availMic = micRing.available()
                            val availInt = intRing.available()
                            val chunk = minOf(1024, maxOf(availMic, availInt))
                            if (chunk > 0) {
                                val rMic = micRing.read(micShorts, chunk)
                                val rInt = intRing.read(intShorts, chunk)
                                if (rMic > 0 && !micMuted) dcFilter.processInPlace(micShorts, rMic)
                                count = AudioFadeHelper.mixPcm16Smooth(micShorts, rMic, intShorts, rInt, mixShorts)
                            } else {
                                Thread.sleep(3L)
                            }
                            mixShorts
                        } else {
                            val readMic = mic?.read(micShorts, 0, micShorts.size) ?: 0
                            val readInt = internal?.read(intShorts, 0, intShorts.size) ?: 0
                            when {
                                readMic > 0 -> {
                                    count = readMic
                                    if (micMuted) {
                                        Arrays.fill(micShorts, 0, count, 0.toShort())
                                    } else {
                                        dcFilter.processInPlace(micShorts, count)
                                    }
                                    micShorts
                                }
                                readInt > 0 -> {
                                    count = readInt
                                    intShorts
                                }
                                else -> {
                                    Thread.sleep(3L)
                                    micShorts
                                }
                            }
                        }

                        if (count > 0) {
                            if (enableVoiceEnhance && !(micMuted && internal == null)) {
                                AudioFadeHelper.enhanceVoiceInPlace(mixed, count, gain = 1.08f)
                            }
                            if (audioNeedsFadeIn) {
                                AudioFadeHelper.applyFadeIn(mixed, count)
                                audioNeedsFadeIn = false
                            }

                            val (db, clipping) = AudioMeterMath.computeRmsDb(mixed, count)
                            audioDb = db
                            audioClipping = clipping
                            audioStatus = when {
                                micMuted && internal != null -> "Mic muted • Internal active"
                                micMuted -> "Mic muted"
                                dualSource -> "Mic + Internal (Synced)"
                                internal != null -> "Internal audio active"
                                enableNoiseSuppression -> "Clear Mic active"
                                else -> "Microphone active"
                            }
                            val now = System.currentTimeMillis()
                            if (db < -52f) {
                                if (silentSinceMs == 0L) silentSinceMs = now
                            } else {
                                silentSinceMs = 0L
                            }
                            audioSilent = silentSinceMs > 0L && (now - silentSinceMs) > 4000L

                            // Explicit LITTLE_ENDIAN PCM byte conversion required by MediaCodec AAC.
                            val byteLen = AudioFadeHelper.shortsToLittleEndianBytes(mixed, count, pcmBytes)
                            val frameAligned = byteLen - (byteLen % (2 * audioConfig.channels))
                            if (frameAligned > 0) {
                                val inIdx = aCodec.dequeueInputBuffer(10_000L)
                                if (inIdx >= 0) {
                                    val buf = aCodec.getInputBuffer(inIdx)
                                    buf?.clear()
                                    val put = minOf(frameAligned, buf?.remaining() ?: 0)
                                    val alignedPut = put - (put % (2 * audioConfig.channels))
                                    buf?.put(pcmBytes, 0, alignedPut)
                                    val ptsUs = (totalAudioFrames * 1_000_000L) / audioConfig.sampleRateHz.toLong()
                                    aCodec.queueInputBuffer(inIdx, 0, alignedPut, ptsUs, 0)
                                    totalAudioFrames += (alignedPut / (2 * audioConfig.channels)).toLong()
                                }
                            }
                        }
                    } else if (!eosSent) {
                        val eosIdx = aCodec.dequeueInputBuffer(20_000L)
                        if (eosIdx >= 0) {
                            val eosPts = (totalAudioFrames * 1_000_000L) / audioConfig.sampleRateHz.toLong()
                            aCodec.queueInputBuffer(eosIdx, 0, 0, eosPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        }
                    }

                    var outIdx = aCodec.dequeueOutputBuffer(info, if (stopping) 10_000L else 2_000L)
                    if (stopping && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        eosDrainTries++
                        if (eosDrainTries > 30) break
                    }
                    while (outIdx != MediaCodec.INFO_TRY_AGAIN_LATER) {
                        eosDrainTries = 0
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
                                val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                                if (outBuf != null && info.size > 0 && !isConfig) {
                                    synchronized(muxerLock) {
                                        if (muxerStarted && audioTrackIndex >= 0 && !awaitingFirstKeyFrameInSegment) {
                                            if (segmentAudioBasePtsUs < 0L) {
                                                segmentAudioBasePtsUs = info.presentationTimeUs
                                            }
                                            val rawZeroBased = (info.presentationTimeUs - segmentAudioBasePtsUs).coerceAtLeast(0L)
                                            val safeAudioPtsUs = if (audioSamplesInSegment > 0L && rawZeroBased <= lastAudioPtsUs) {
                                                lastAudioPtsUs + 1_000L
                                            } else {
                                                rawZeroBased
                                            }
                                            writeInfo.set(info.offset, info.size, safeAudioPtsUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv())
                                            outBuf.position(info.offset)
                                            outBuf.limit(info.offset + info.size)
                                            runCatching {
                                                muxer?.writeSampleData(audioTrackIndex, outBuf, writeInfo)
                                                lastAudioPtsUs = safeAudioPtsUs
                                                bytesWritten += info.size
                                                audioSamplesInSegment++
                                            }
                                        }
                                    }
                                }
                                aCodec.releaseOutputBuffer(outIdx, false)
                                if (isEos && stopping) {
                                    return@Thread
                                }
                            }
                        }
                        outIdx = aCodec.dequeueOutputBuffer(info, 0L)
                    }
                }
            } catch (t: Throwable) {
                if (!stopping) {
                    audioStatus = "Audio error: ${t.message}"
                }
            }
        }, "CaptureStudio-AudioDrain").apply { start() }
    }

    private fun rotateSegmentSafely() {
        val finishedIdx = currentSegmentIndex
        val finishedFile = currentSegmentFile
        synchronized(muxerLock) {
            if (muxerStarted && (videoSamplesInSegment > 0L || audioSamplesInSegment > 0L)) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
            videoTrackIndex = -1
            audioTrackIndex = -1
            videoSamplesInSegment = 0L
            audioSamplesInSegment = 0L
            segmentVideoBasePtsUs = -1L
            segmentAudioBasePtsUs = -1L
            lastVideoPtsUs = -1L
            lastAudioPtsUs = -1L
            awaitingFirstKeyFrameInSegment = true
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
        val wasPaused = paused
        paused = pause
        if (wasPaused && !pause) {
            resumeKeyframeNeeded = true
            audioNeedsFadeIn = true
        }
    }

    fun setMicMuted(muted: Boolean) {
        micMuted = muted
        if (!muted) audioNeedsFadeIn = true
    }

    fun isMicMuted(): Boolean = micMuted

    fun getDroppedFrames(): Int = droppedFrames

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
        stopping = true
        paused = false
        // Wait briefly for reader threads to stop pushing new samples into ring buffers.
        micReaderThread?.join(400L)
        intReaderThread?.join(400L)
        micReaderThread = null
        intReaderThread = null

        runCatching { videoEncoder?.signalEndOfInputStream() }
        videoThread?.join(2800L)
        audioThread?.join(2500L)
        running = false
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

        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null

        runCatching { echoCanceler?.release() }
        echoCanceler = null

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
            if (muxerStarted && (videoSamplesInSegment > 0L || audioSamplesInSegment > 0L)) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
            videoSamplesInSegment = 0L
            audioSamplesInSegment = 0L
        }
    }

    companion object {
        /**
         * Ensures video bitrate is never too low for crisp text/UI readability at the chosen resolution/FPS.
         */
        fun computeOptimalBitrateBps(width: Int, height: Int, fps: Int, requestedBps: Int): Int {
            val pixels = width.toLong() * height.toLong()
            val minClarityBps = when {
                pixels >= 1920L * 1080L && fps >= 50 -> 10_000_000
                pixels >= 1920L * 1080L -> 7_500_000
                pixels >= 1280L * 720L && fps >= 50 -> 6_500_000
                pixels >= 1280L * 720L -> 4_500_000
                else -> 2_500_000
            }
            return maxOf(requestedBps, minClarityBps).coerceAtMost(24_000_000)
        }
    }
}
