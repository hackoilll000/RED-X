package com.example.core.media

import kotlin.math.abs
import kotlin.math.tanh

/**
 * Pure Kotlin audio DSP and buffering helpers shared by ScreenCapturePipeline and StandaloneAudioRecorder.
 *
 * Key responsibilities:
 * - Guarantee little-endian PCM_16BIT byte layout for Android MediaCodec AAC input buffers.
 * - Prevent dropped/cut samples when mixing two AudioRecord streams with unequal read sizes.
 * - Remove low-frequency DC offset rumble and apply smooth soft-knee limiting to prevent voice distortion.
 */
class PcmRingBuffer(private val capacitySamples: Int) {
    private val buffer = ShortArray(capacitySamples.coerceAtLeast(256))
    private var readPos = 0
    private var writePos = 0
    private var size = 0

    @Synchronized
    fun write(src: ShortArray, offset: Int = 0, count: Int): Int {
        if (count <= 0) return 0
        val toWrite = minOf(count, buffer.size)
        // If overflowing, advance readPos so newest audio stays intact and bounded in memory.
        val overflow = (size + toWrite) - buffer.size
        if (overflow > 0) {
            readPos = (readPos + overflow) % buffer.size
            size -= overflow
        }
        val startOffset = offset + (count - toWrite)
        val firstPart = minOf(toWrite, buffer.size - writePos)
        System.arraycopy(src, startOffset, buffer, writePos, firstPart)
        val secondPart = toWrite - firstPart
        if (secondPart > 0) {
            System.arraycopy(src, startOffset + firstPart, buffer, 0, secondPart)
        }
        writePos = (writePos + toWrite) % buffer.size
        size += toWrite
        return toWrite
    }

    @Synchronized
    fun read(dst: ShortArray, count: Int): Int {
        if (count <= 0 || size == 0) return 0
        val toRead = minOf(count, size)
        val firstPart = minOf(toRead, buffer.size - readPos)
        System.arraycopy(buffer, readPos, dst, 0, firstPart)
        val secondPart = toRead - firstPart
        if (secondPart > 0) {
            System.arraycopy(buffer, 0, dst, firstPart, secondPart)
        }
        readPos = (readPos + toRead) % buffer.size
        size -= toRead
        return toRead
    }

    @Synchronized
    fun available(): Int = size

    @Synchronized
    fun clear() {
        readPos = 0
        writePos = 0
        size = 0
    }
}

/**
 * Lightweight 1-pole DC-blocking high-pass filter per channel.
 * Eliminates microphone DC offset hum and thumps around pause/resume or start/stop.
 */
class DcOffsetRemover(private val channels: Int = 1, private val r: Float = 0.995f) {
    private val safeChannels = channels.coerceAtLeast(1)
    private val prevX = FloatArray(safeChannels)
    private val prevY = FloatArray(safeChannels)

    fun processInPlace(pcm: ShortArray, count: Int) {
        for (i in 0 until count) {
            val ch = i % safeChannels
            val x = pcm[i].toFloat()
            val y = x - prevX[ch] + r * prevY[ch]
            prevX[ch] = x
            prevY[ch] = y
            pcm[i] = y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    fun reset() {
        prevX.fill(0f)
        prevY.fill(0f)
    }
}

/**
 * Gentle click-free fade ramp applied right after start/resume or before mute/pause.
 */
object AudioFadeHelper {
    fun applyFadeIn(pcm: ShortArray, count: Int, rampSamples: Int = 128) {
        val len = minOf(count, rampSamples.coerceAtLeast(1))
        for (i in 0 until len) {
            val gain = i.toFloat() / len.toFloat()
            pcm[i] = (pcm[i] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    fun applyFadeOut(pcm: ShortArray, count: Int, rampSamples: Int = 128) {
        val len = minOf(count, rampSamples.coerceAtLeast(1))
        val start = count - len
        for (i in 0 until len) {
            val gain = 1f - (i.toFloat() / len.toFloat())
            pcm[start + i] = (pcm[start + i] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /**
     * Smooth soft-knee limiter preserving clean linear gain up to ~80% full scale
     * and smoothly compressing peaks to eliminate harsh digital clipping/crackling.
     */
    fun softLimitPcm16(sample: Int): Short {
        val absVal = abs(sample)
        val knee = 26_000
        if (absVal <= knee) {
            return sample.toShort()
        }
        val sign = if (sample < 0) -1.0 else 1.0
        val excess = (absVal - knee).toDouble() / 6_767.0
        val compressed = knee + (6_767.0 * tanh(excess))
        return (sign * compressed).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    /**
     * Applies gentle voice clarity gain with soft-knee peak limiting.
     */
    fun enhanceVoiceInPlace(pcm: ShortArray, count: Int, gain: Float = 1.15f) {
        for (i in 0 until count) {
            val boosted = (pcm[i] * gain).toInt()
            pcm[i] = softLimitPcm16(boosted)
        }
    }

    /**
     * Mixes two PCM16 streams cleanly with balanced headroom and soft-knee limiting so
     * loud gameplay + voice never distort or clip.
     */
    fun mixPcm16Smooth(
        primary: ShortArray,
        primaryCount: Int,
        secondary: ShortArray,
        secondaryCount: Int,
        out: ShortArray,
        primaryGain: Float = 0.92f,
        secondaryGain: Float = 0.78f,
    ): Int {
        val count = maxOf(primaryCount, secondaryCount).coerceAtMost(out.size)
        for (i in 0 until count) {
            val a = if (i < primaryCount) primary[i] * primaryGain else 0f
            val b = if (i < secondaryCount) secondary[i] * secondaryGain else 0f
            out[i] = softLimitPcm16((a + b).toInt())
        }
        return count
    }

    /**
     * Converts signed 16-bit PCM samples into explicit LITTLE_ENDIAN bytes required by
     * Android MediaCodec AAC encoders. (Avoids ByteBuffer's BIG_ENDIAN default corruption bug!)
     */
    fun shortsToLittleEndianBytes(pcm: ShortArray, count: Int, dst: ByteArray): Int {
        val maxSamples = minOf(count, dst.size / 2)
        var bi = 0
        for (i in 0 until maxSamples) {
            val s = pcm[i].toInt()
            dst[bi++] = (s and 0xFF).toByte()
            dst[bi++] = ((s shr 8) and 0xFF).toByte()
        }
        return maxSamples * 2
    }
}
