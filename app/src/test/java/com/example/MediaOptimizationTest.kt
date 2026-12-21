package com.example

import com.example.core.media.AudioFadeHelper
import com.example.core.media.AudioMeterMath
import com.example.core.media.DcOffsetRemover
import com.example.core.media.MediaIntegrityMetrics
import com.example.core.media.PcmRingBuffer
import com.example.core.media.PostProcessAction
import com.example.core.media.RecordingPostProcessor
import com.example.core.media.ScreenCapturePipeline
import com.example.core.media.ValidatedMediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MediaOptimizationTest {

    @Test
    fun `shortsToLittleEndianBytes writes exact little endian PCM bytes`() {
        val pcm = shortArrayOf(0x1234, -0x0002, 0x007F)
        val out = ByteArray(6)
        val written = AudioMeterMath.shortsToLittleEndianBytes(pcm, pcm.size, out)
        assertEquals(6, written)
        // 0x1234 -> low byte 0x34, high byte 0x12
        assertEquals(0x34.toByte(), out[0])
        assertEquals(0x12.toByte(), out[1])
        // -2 (0xFFFE) -> 0xFE, 0xFF
        assertEquals(0xFE.toByte(), out[2])
        assertEquals(0xFF.toByte(), out[3])
        // 0x007F -> 0x7F, 0x00
        assertEquals(0x7F.toByte(), out[4])
        assertEquals(0x00.toByte(), out[5])
    }

    @Test
    fun `soft limiter preserves midrange audio and smoothly compresses extreme peaks`() {
        assertEquals(5000.toShort(), AudioFadeHelper.softLimitPcm16(5000))
        assertEquals((-12_000).toShort(), AudioFadeHelper.softLimitPcm16(-12_000))
        val limitedPos = AudioFadeHelper.softLimitPcm16(45_000)
        val limitedNeg = AudioFadeHelper.softLimitPcm16(-45_000)
        assertTrue(limitedPos in 26_001..32_767)
        assertTrue(limitedNeg in -32_768..-26_001)
    }

    @Test
    fun `smooth dual mixer handles unequal lengths without overflow`() {
        val mic = shortArrayOf(18_000, -18_000, 10_000)
        val internal = shortArrayOf(18_000, -18_000)
        val out = ShortArray(4)
        val count = AudioFadeHelper.mixPcm16Smooth(mic, mic.size, internal, internal.size, out)
        assertEquals(3, count)
        assertTrue(out[0] > 20_000 && out[0] <= Short.MAX_VALUE)
        assertTrue(out[1] < -20_000 && out[1] >= Short.MIN_VALUE)
        assertTrue(out[2] > 0)
    }

    @Test
    fun `pcm ring buffer handles wrap around and unequal chunks with zero loss`() {
        val ring = PcmRingBuffer(256)
        val first = ShortArray(180) { (it + 1).toShort() }
        ring.write(first, 0, first.size)
        val read1 = ShortArray(100)
        assertEquals(100, ring.read(read1, 100))
        assertEquals(1.toShort(), read1[0])
        assertEquals(100.toShort(), read1[99])

        // Write 120 more samples (forces wrap-around across end of circular buffer)
        val second = ShortArray(120) { (181 + it).toShort() }
        ring.write(second, 0, second.size)
        assertEquals(200, ring.available())

        val read2 = ShortArray(200)
        assertEquals(200, ring.read(read2, 200))
        assertEquals(101.toShort(), read2[0])
        assertEquals(180.toShort(), read2[79])
        assertEquals(181.toShort(), read2[80])
        assertEquals(300.toShort(), read2[199])
    }

    @Test
    fun `dc offset remover converges constant mic bias toward zero`() {
        val dc = DcOffsetRemover(channels = 1)
        val chunk = ShortArray(1024) { 4000 }
        repeat(3) {
            dc.processInPlace(chunk, chunk.size)
            // Refill with constant DC bias for next block except inspect final output
            if (it < 2) chunk.fill(4000)
        }
        assertTrue(abs(chunk.last().toInt()) < 400)
    }

    @Test
    fun `post processor decision engine chooses optimal safe action`() {
        val base = MediaIntegrityMetrics(
            segmentCount = 1,
            videoDurationMs = 30_000L,
            audioDurationMs = 29_950L,
            startOffsetMs = 15L,
            hasVideo = true,
            hasAudio = true,
            expectedAudio = true,
            ptsRegressions = 0,
            maxVideoGapMs = 35L,
            avgFps = 29.8f,
            targetFps = 30,
            droppedFramesDuringCapture = 0,
            hasEnoughTempSpace = true,
        )
        assertEquals(PostProcessAction.ALREADY_OPTIMAL, RecordingPostProcessor.decideAction(base, true))
        assertEquals(
            PostProcessAction.FAST_REMUX_SYNC,
            RecordingPostProcessor.decideAction(base.copy(startOffsetMs = 120L), true),
        )
        assertEquals(
            PostProcessAction.FAST_REMUX_SYNC,
            RecordingPostProcessor.decideAction(base.copy(ptsRegressions = 2), true),
        )
        assertEquals(
            PostProcessAction.MERGE_AND_OPTIMIZE,
            RecordingPostProcessor.decideAction(base.copy(segmentCount = 3), true),
        )
        assertEquals(
            PostProcessAction.SMOOTH_OPTIMIZE_TRANSCODE,
            RecordingPostProcessor.decideAction(base.copy(avgFps = 18f, maxVideoGapMs = 320L), true),
        )
        assertEquals(
            PostProcessAction.SMOOTH_OPTIMIZE_TRANSCODE,
            RecordingPostProcessor.decideAction(base.copy(audioDurationMs = 28_500L), true),
        )
        assertEquals(
            PostProcessAction.ALREADY_OPTIMAL,
            RecordingPostProcessor.decideAction(base.copy(segmentCount = 3, hasEnoughTempSpace = false), true),
        )
        assertEquals(
            PostProcessAction.ALREADY_OPTIMAL,
            RecordingPostProcessor.decideAction(base.copy(segmentCount = 3), false),
        )
    }

    @Test
    fun `replacement safety guard rejects outputs that drop audio or truncate duration`() {
        val orig = ValidatedMediaMetadata(true, 60_000L, 1920, 1080, 30f, 8_000_000L, 50_000_000L, true, true, "video/mp4", "H.264", "OK")
        val good = orig.copy(durationMs = 59_700L, sizeBytes = 48_000_000L)
        val noAudio = orig.copy(hasAudioTrack = false)
        val truncated = orig.copy(durationMs = 45_000L)

        assertTrue(RecordingPostProcessor.isReplacementSafe(orig, good))
        assertFalse(RecordingPostProcessor.isReplacementSafe(orig, noAudio))
        assertFalse(RecordingPostProcessor.isReplacementSafe(orig, truncated))
    }

    @Test
    fun `optimal bitrate floor protects text clarity without exceeding safe cap`() {
        assertEquals(10_000_000, ScreenCapturePipeline.computeOptimalBitrateBps(1920, 1080, 60, 4_000_000))
        assertEquals(7_500_000, ScreenCapturePipeline.computeOptimalBitrateBps(1920, 1080, 30, 5_000_000))
        assertEquals(14_000_000, ScreenCapturePipeline.computeOptimalBitrateBps(1920, 1080, 60, 14_000_000))
        assertEquals(24_000_000, ScreenCapturePipeline.computeOptimalBitrateBps(1920, 1080, 60, 40_000_000))
    }
}
