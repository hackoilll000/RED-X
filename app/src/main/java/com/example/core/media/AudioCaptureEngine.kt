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
import android.media.projection.MediaProjection
import android.os.Build
import com.example.core.model.AudioConfig
import com.example.core.model.AudioSourceType
import java.io.File
import java.nio.ByteBuffer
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
}

/**
 * Standalone AAC M4A Audio Recorder with live RMS dB metering, clipping alerts, and silence warnings.
 */
class StandaloneAudioRecorder(
    private val config: AudioConfig,
    private val outputFile: File,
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
            val bufferSize = maxOf(minBuf * 2, 8192)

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

            outputFile.parentFile?.mkdirs()
            val aacFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, config.sampleRateHz, config.channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, config.bitrateBps)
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
                var trackIndex = -1
                var muxerStarted = false
                var totalFramesWritten = 0L
                var silentSinceMs = 0L
                val startNs = System.nanoTime()
                var pausedAccumNs = 0L
                var pauseStartNs = 0L

                val micShorts = ShortArray(2048)
                val intShorts = ShortArray(2048)
                val byteBuf = ByteBuffer.allocate(4096)
                val info = MediaCodec.BufferInfo()

                micRecord?.startRecording()
                internalRecord?.startRecording()

                try {
                    while (running) {
                        if (paused) {
                            if (pauseStartNs == 0L) pauseStartNs = System.nanoTime()
                            Thread.sleep(25L)
                            continue
                        } else if (pauseStartNs != 0L) {
                            pausedAccumNs += System.nanoTime() - pauseStartNs
                            pauseStartNs = 0L
                        }

                        val readMic = micRecord?.read(micShorts, 0, micShorts.size) ?: 0
                        val readInt = internalRecord?.read(intShorts, 0, intShorts.size) ?: 0
                        val count = when {
                            readMic > 0 && readInt > 0 -> minOf(readMic, readInt)
                            readMic > 0 -> readMic
                            readInt > 0 -> readInt
                            else -> 0
                        }

                        if (count > 0) {
                            val activeShorts = when {
                                readMic > 0 && readInt > 0 -> AudioMeterMath.mixPcm16(micShorts, intShorts, count)
                                readMic > 0 -> micShorts
                                else -> intShorts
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
                                        clipping -> "Peak clipping warning"
                                        silent -> "Silence detected"
                                        else -> "Active"
                                    },
                                ),
                            )

                            byteBuf.clear()
                            byteBuf.asShortBuffer().put(activeShorts, 0, count)
                            val byteCount = count * 2

                            val inIdx = encoder.dequeueInputBuffer(10_000L)
                            if (inIdx >= 0) {
                                val inBuf = encoder.getInputBuffer(inIdx)
                                inBuf?.clear()
                                val toPut = minOf(byteCount, inBuf?.remaining() ?: 0)
                                inBuf?.put(byteBuf.array(), 0, toPut)
                                val ptsUs = ((totalFramesWritten * 1_000_000L) / config.sampleRateHz.toLong())
                                encoder.queueInputBuffer(inIdx, 0, toPut, ptsUs, 0)
                                totalFramesWritten += (toPut / (2 * config.channels)).toLong()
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
                                        outBuf.position(info.offset)
                                        outBuf.limit(info.offset + info.size)
                                        muxer.writeSampleData(trackIndex, outBuf, info)
                                    }
                                    encoder.releaseOutputBuffer(outIdx, false)
                                }
                            }
                            outIdx = encoder.dequeueOutputBuffer(info, 0L)
                        }

                        val elapsedMs = ((System.nanoTime() - startNs - pausedAccumNs) / 1_000_000L).coerceAtLeast(0L)
                        onDurationUpdate(elapsedMs)
                    }

                    // Signal EOS
                    val eosIdx = encoder.dequeueInputBuffer(20_000L)
                    if (eosIdx >= 0) {
                        encoder.queueInputBuffer(eosIdx, 0, 0, (totalFramesWritten * 1_000_000L) / config.sampleRateHz, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                    var tries = 0
                    while (tries < 25) {
                        val outIdx = encoder.dequeueOutputBuffer(info, 10_000L)
                        if (outIdx >= 0) {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0 && muxerStarted && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, outBuf, info)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            tries++
                        }
                    }
                } finally {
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

    fun stopAndJoin(timeoutMs: Long = 2500L) {
        running = false
        worker?.join(timeoutMs)
        worker = null
    }
}
