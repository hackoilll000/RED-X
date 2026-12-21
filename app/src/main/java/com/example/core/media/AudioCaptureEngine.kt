package com.example.core.media

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import com.example.core.model.AudioConfig
import com.example.core.model.AudioSourceType
import java.io.File
import kotlin.math.log10
import kotlin.math.sqrt

data class AudioLevelSnapshot(
    val db: Float,
    val isClipping: Boolean,
    val isSilent: Boolean,
    val status: String,
)

/**
 * Pure DSP metering helpers (shared by live recording and standalone audio tests).
 */
object AudioMeterMath {
    fun computeRmsDb(pcm: ShortArray, samplesRead: Int): Pair<Float, Boolean> {
        if (samplesRead <= 0) return -60f to false
        var sumSq = 0.0
        var clipped = false
        for (i in 0 until samplesRead) {
            val s = pcm[i].toInt()
            if (s >= 32_000 || s <= -32_000) clipped = true
            sumSq += (s * s).toDouble()
        }
        val rms = sqrt(sumSq / samplesRead.toDouble())
        val db = if (rms < 1.0) -60f else (20.0 * log10(rms / 32_767.0)).toFloat().coerceIn(-60f, 0f)
        return db to clipped
    }

    fun mixPcm16(primary: ShortArray, secondary: ShortArray, count: Int): ShortArray {
        val out = ShortArray(count)
        for (i in 0 until count) {
            val sum = primary[i].toInt() + secondary[i].toInt()
            out[i] = sum.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    fun shortsToLittleEndianBytes(pcm: ShortArray, count: Int, dst: ByteArray): Int =
        AudioFadeHelper.shortsToLittleEndianBytes(pcm, count, dst)

    fun softLimitPcm16(sample: Int): Short = AudioFadeHelper.softLimitPcm16(sample)
}

/**
 * Standalone AAC M4A Audio Recorder with:
 * - Explicit LITTLE_ENDIAN PCM encoding (fixes garbled/robotic AAC audio bug)
 * - Hardware NoiseSuppressor & optional DC-offset cleanup + soft-knee limiter
 * - Dual-stream non-dropping ring buffers for Mic + Internal capture
 * - Live RMS dB metering, clipping alerts, and silence warnings
 */
class StandaloneAudioRecorder(
    private val config: AudioConfig,
    private val outputFile: File,
    private val enableNoiseSuppression: Boolean = true,
    private val enableVoiceEnhance: Boolean = true,
    private val onMeterUpdate: (AudioLevelSnapshot) -> Unit,
    private val onDurationUpdate: (Long) -> Unit,
) {
    @Volatile
    private var running = false
    @Volatile
    private var paused = false
    private var worker: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(mediaProjection: MediaProjection? = null): Result<Unit> {
        if (running) return Result.failure(IllegalStateException("Audio recorder already running"))
        if (config.source == AudioSourceType.MUTED) {
            return Result.failure(IllegalArgumentException("Audio source is set to Muted"))
        }

        return runCatching {
            val channelMask = if (config.channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
            val minBuf = AudioRecord.getMinBufferSize(config.sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            require(minBuf > 0) { "Sample rate ${config.sampleRateHz} Hz unsupported on this device" }
            val bufferSize = maxOf(minBuf * 4, 16_384)

            val micRecord: AudioRecord? = if (config.source == AudioSourceType.MIC || config.source == AudioSourceType.MIC_AND_INTERNAL) {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    config.sampleRateHz,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                    ?: error("Microphone initialization failed. Check permission or active calls.")
            } else null

            val internalRecord: AudioRecord? = if (
                (config.source == AudioSourceType.INTERNAL || config.source == AudioSourceType.MIC_AND_INTERNAL) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                mediaProjection != null
            ) {
                val pbConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(config.sampleRateHz)
                    .setChannelMask(channelMask)
                    .build()
                AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(bufferSize)
                    .setAudioPlaybackCaptureConfig(pbConfig)
                    .build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            } else null

            if (micRecord == null && internalRecord == null) {
                error("Selected audio source (${config.source.label}) is unavailable on this device.")
            }

            var noiseSuppressor: NoiseSuppressor? = null
            var echoCanceler: AcousticEchoCanceler? = null
            if (enableNoiseSuppression && micRecord != null) {
                runCatching {
                    if (NoiseSuppressor.isAvailable()) {
                        noiseSuppressor = NoiseSuppressor.create(micRecord.audioSessionId)?.apply { enabled = true }
                    }
                }
                if (internalRecord != null) {
                    runCatching {
                        if (AcousticEchoCanceler.isAvailable()) {
                            echoCanceler = AcousticEchoCanceler.create(micRecord.audioSessionId)?.apply { enabled = true }
                        }
                    }
                }
            }

            outputFile.parentFile?.mkdirs()
            val aacFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, config.sampleRateHz, config.channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, config.bitrateBps.coerceAtLeast(128_000))
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            running = true
            paused = false

            worker = Thread({
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }

                var trackIndex = -1
                var muxerStarted = false
                var totalFramesWritten = 0L
                var lastPtsUs = -1L
                var silentSinceMs = 0L
                val startNs = System.nanoTime()
                var pausedAccumNs = 0L
                var pauseStartNs = 0L
                var needsFadeIn = true

                val micShorts = ShortArray(1024)
                val intShorts = ShortArray(1024)
                val mixShorts = ShortArray(1024)
                val pcmBytes = ByteArray(2048)
                val info = MediaCodec.BufferInfo()
                val dcFilter = DcOffsetRemover(config.channels)
                val micRing = if (micRecord != null && internalRecord != null) PcmRingBuffer(config.sampleRateHz * config.channels) else null
                val intRing = if (micRecord != null && internalRecord != null) PcmRingBuffer(config.sampleRateHz * config.channels) else null
                var micReaderThread: Thread? = null
                var intReaderThread: Thread? = null

                runCatching { micRecord?.startRecording() }
                runCatching { internalRecord?.startRecording() }

                if (micRing != null && intRing != null) {
                    micReaderThread = Thread({
                        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                        val tmp = ShortArray(1024)
                        while (running) {
                            val n = micRecord?.read(tmp, 0, tmp.size) ?: break
                            if (n > 0) {
                                if (!paused) micRing.write(tmp, 0, n)
                            } else if (n == AudioRecord.ERROR_DEAD_OBJECT || n == AudioRecord.ERROR_INVALID_OPERATION) {
                                break
                            }
                        }
                    }, "CaptureStudio-StandMicReader").apply { start() }

                    intReaderThread = Thread({
                        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
                        val tmp = ShortArray(1024)
                        while (running) {
                            val n = internalRecord?.read(tmp, 0, tmp.size) ?: break
                            if (n > 0) {
                                if (!paused) intRing.write(tmp, 0, n)
                            } else if (n == AudioRecord.ERROR_DEAD_OBJECT || n == AudioRecord.ERROR_INVALID_OPERATION) {
                                break
                            }
                        }
                    }, "CaptureStudio-StandIntReader").apply { start() }
                }

                try {
                    while (running) {
                        if (paused) {
                            if (pauseStartNs == 0L) {
                                pauseStartNs = System.nanoTime()
                                needsFadeIn = true
                                dcFilter.reset()
                                micRing?.clear()
                                intRing?.clear()
                            }
                            // Drain mic/internal buffers when running single-reader so resuming has no stale audio burst.
                            if (micRing == null) {
                                micRecord?.read(micShorts, 0, micShorts.size, AudioRecord.READ_NON_BLOCKING)
                                internalRecord?.read(intShorts, 0, intShorts.size, AudioRecord.READ_NON_BLOCKING)
                            }
                            Thread.sleep(20L)
                            continue
                        } else if (pauseStartNs != 0L) {
                            pausedAccumNs += System.nanoTime() - pauseStartNs
                            pauseStartNs = 0L
                        }

                        var count = 0
                        val activeShorts: ShortArray = if (micRing != null && intRing != null) {
                            val availMic = micRing.available()
                            val availInt = intRing.available()
                            val chunk = minOf(1024, maxOf(availMic, availInt))
                            if (chunk > 0) {
                                val rMic = micRing.read(micShorts, chunk)
                                val rInt = intRing.read(intShorts, chunk)
                                if (rMic > 0) dcFilter.processInPlace(micShorts, rMic)
                                count = AudioFadeHelper.mixPcm16Smooth(micShorts, rMic, intShorts, rInt, mixShorts)
                            } else {
                                Thread.sleep(4L)
                            }
                            mixShorts
                        } else {
                            val rMic = micRecord?.read(micShorts, 0, micShorts.size) ?: 0
                            val rInt = internalRecord?.read(intShorts, 0, intShorts.size) ?: 0
                            when {
                                rMic > 0 -> {
                                    count = rMic
                                    dcFilter.processInPlace(micShorts, count)
                                    micShorts
                                }
                                rInt > 0 -> {
                                    count = rInt
                                    intShorts
                                }
                                else -> {
                                    Thread.sleep(4L)
                                    micShorts
                                }
                            }
                        }

                        if (count > 0) {
                            if (enableVoiceEnhance) {
                                AudioFadeHelper.enhanceVoiceInPlace(activeShorts, count, gain = 1.1f)
                            }
                            if (needsFadeIn) {
                                AudioFadeHelper.applyFadeIn(activeShorts, count)
                                needsFadeIn = false
                            }

                            val (db, clipping) = AudioMeterMath.computeRmsDb(activeShorts, count)
                            val nowMs = System.currentTimeMillis()
                            if (db < -52f) {
                                if (silentSinceMs == 0L) silentSinceMs = nowMs
                            } else {
                                silentSinceMs = 0L
                            }
                            val silent = silentSinceMs > 0L && (nowMs - silentSinceMs) > 3500L
                            onMeterUpdate(
                                AudioLevelSnapshot(
                                    db = db,
                                    isClipping = clipping,
                                    isSilent = silent,
                                    status = when {
                                        clipping -> "Peak limiter active"
                                        silent -> "Silence detected"
                                        enableNoiseSuppression -> "Clear voice active"
                                        else -> "Active"
                                    },
                                ),
                            )

                            val byteCount = AudioFadeHelper.shortsToLittleEndianBytes(activeShorts, count, pcmBytes)
                            val inIdx = encoder.dequeueInputBuffer(15_000L)
                            if (inIdx >= 0) {
                                val inBuf = encoder.getInputBuffer(inIdx)
                                inBuf?.clear()
                                val toPut = minOf(byteCount, inBuf?.remaining() ?: 0)
                                val frameAlignedBytes = toPut - (toPut % (2 * config.channels))
                                if (frameAlignedBytes > 0) {
                                    inBuf?.put(pcmBytes, 0, frameAlignedBytes)
                                    val ptsUs = (totalFramesWritten * 1_000_000L) / config.sampleRateHz.toLong()
                                    encoder.queueInputBuffer(inIdx, 0, frameAlignedBytes, ptsUs, 0)
                                    totalFramesWritten += (frameAlignedBytes / (2 * config.channels)).toLong()
                                } else {
                                    encoder.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                                }
                            }
                        }

                        var outIdx = encoder.dequeueOutputBuffer(info, 5_000L)
                        while (outIdx != MediaCodec.INFO_TRY_AGAIN_LATER) {
                            when {
                                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    if (!muxerStarted) {
                                        trackIndex = muxer.addTrack(encoder.outputFormat)
                                        muxer.start()
                                        muxerStarted = true
                                    }
                                }
                                outIdx >= 0 -> {
                                    val outBuf = encoder.getOutputBuffer(outIdx)
                                    if (outBuf != null && info.size > 0 && muxerStarted && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                        val safePts = if (lastPtsUs >= 0L && info.presentationTimeUs <= lastPtsUs) {
                                            lastPtsUs + 1L
                                        } else {
                                            info.presentationTimeUs.coerceAtLeast(0L)
                                        }
                                        val writeInfo = MediaCodec.BufferInfo().apply {
                                            set(info.offset, info.size, safePts, info.flags)
                                        }
                                        outBuf.position(info.offset)
                                        outBuf.limit(info.offset + info.size)
                                        muxer.writeSampleData(trackIndex, outBuf, writeInfo)
                                        lastPtsUs = safePts
                                    }
                                    encoder.releaseOutputBuffer(outIdx, false)
                                }
                            }
                            outIdx = encoder.dequeueOutputBuffer(info, 0L)
                        }

                        val elapsedMs = ((System.nanoTime() - startNs - pausedAccumNs) / 1_000_000L).coerceAtLeast(0L)
                        onDurationUpdate(elapsedMs)
                    }

                    // Signal EOS and drain remaining AAC frames cleanly so tail audio is never cut.
                    val eosIdx = encoder.dequeueInputBuffer(25_000L)
                    if (eosIdx >= 0) {
                        val eosPts = (totalFramesWritten * 1_000_000L) / config.sampleRateHz.toLong()
                        encoder.queueInputBuffer(eosIdx, 0, 0, eosPts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                    var tries = 0
                    while (tries < 40) {
                        val outIdx = encoder.dequeueOutputBuffer(info, 10_000L)
                        if (outIdx >= 0) {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0 && muxerStarted && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                val safePts = if (lastPtsUs >= 0L && info.presentationTimeUs <= lastPtsUs) {
                                    lastPtsUs + 1L
                                } else {
                                    info.presentationTimeUs.coerceAtLeast(0L)
                                }
                                val writeInfo = MediaCodec.BufferInfo().apply {
                                    set(info.offset, info.size, safePts, info.flags)
                                }
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, outBuf, writeInfo)
                                lastPtsUs = safePts
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            tries++
                        }
                    }
                } finally {
                    micReaderThread?.join(500L)
                    intReaderThread?.join(500L)
                    runCatching { noiseSuppressor?.release() }
                    runCatching { echoCanceler?.release() }
                    runCatching { micRecord?.stop() }
                    runCatching { micRecord?.release() }
                    runCatching { internalRecord?.stop() }
                    runCatching { internalRecord?.release() }
                    runCatching { encoder.stop() }
                    runCatching { encoder.release() }
                    if (muxerStarted) {
                        runCatching { muxer.stop() }
                    }
                    runCatching { muxer.release() }
                }
            }, "CaptureStudio-AudioRecorder").apply { start() }
        }
    }

    fun setPaused(pause: Boolean) {
        paused = pause
    }

    fun stopAndJoin(timeoutMs: Long = 3500L) {
        running = false
        worker?.join(timeoutMs)
        worker = null
    }
}
