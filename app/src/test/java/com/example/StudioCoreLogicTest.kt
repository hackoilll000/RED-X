package com.example

import com.example.core.media.AudioMeterMath
import com.example.core.media.DeviceCapabilityInspector
import com.example.core.model.CaptureMode
import com.example.core.model.EncoderCapability
import com.example.core.model.RecordingState
import com.example.core.model.RecoverableSession
import com.example.core.model.SegmentStatus
import com.example.core.model.SegmentValidationInfo
import com.example.core.model.SessionStatus
import com.example.core.model.StudioFormatters
import com.example.core.model.VideoCodecType
import com.example.core.model.VideoConfig
import com.example.core.reliability.RecordingStateMachine
import com.example.core.storage.ManifestSegment
import com.example.core.storage.SegmentManifestStore
import com.example.core.storage.SessionManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class StudioCoreLogicTest {

    @Test
    fun `state machine enforces valid transitions and blocks invalid jumps`() {
        val sm = RecordingStateMachine()
        assertEquals(RecordingState.IDLE, sm.current)
        // Cannot pause from IDLE
        assertFalse(sm.transition(RecordingState.PAUSED))
        // Cannot jump straight to COMPLETED from IDLE
        assertFalse(sm.transition(RecordingState.COMPLETED))

        assertTrue(sm.transition(RecordingState.PERMISSION_REQUESTED))
        assertTrue(sm.transition(RecordingState.INITIALIZING))
        assertTrue(sm.transition(RecordingState.RECORDING))
        assertTrue(sm.isActiveSession())
        assertTrue(sm.transition(RecordingState.PAUSED))
        assertTrue(sm.transition(RecordingState.RECORDING))
        assertTrue(sm.transition(RecordingState.FINALIZING))
        assertTrue(sm.transition(RecordingState.COMPLETED))
        assertFalse(sm.isActiveSession())
    }

    @Test
    fun `config validator passes 1080p60 on capable hardware encoder`() {
        val hw = EncoderCapability(
            codecName = "c2.qti.avc.encoder",
            mimeType = "video/avc",
            isHardwareAccelerated = true,
            isSoftwareOnly = false,
            maxWidth = 3840,
            maxHeight = 2160,
            maxFpsAt1080p = 60,
            minBitrateBps = 500_000,
            maxBitrateBps = 60_000_000,
            supportedColorFormats = 3,
        )
        val result = DeviceCapabilityInspector.validateConfig(
            VideoConfig(width = 1920, height = 1080, fps = 60, bitrateBps = 12_000_000, codec = VideoCodecType.H264),
            listOf(hw),
        )
        assertTrue(result.isSupported)
        assertTrue(result.issues.isEmpty())
        assertEquals("c2.qti.avc.encoder", result.selectedEncoder?.codecName)
    }

    @Test
    fun `config validator flags unsupported HEVC and suggests H264 alternative`() {
        val onlyAvc = EncoderCapability(
            codecName = "OMX.google.h264.encoder",
            mimeType = "video/avc",
            isHardwareAccelerated = false,
            isSoftwareOnly = true,
            maxWidth = 1920,
            maxHeight = 1080,
            maxFpsAt1080p = 30,
            minBitrateBps = 100_000,
            maxBitrateBps = 20_000_000,
            supportedColorFormats = 2,
        )
        val res = DeviceCapabilityInspector.validateConfig(
            VideoConfig(width = 1920, height = 1080, fps = 60, bitrateBps = 12_000_000, codec = VideoCodecType.H265),
            listOf(onlyAvc),
        )
        assertFalse(res.isSupported)
        assertNotNull(res.recommendedAlternative)
        assertEquals(VideoCodecType.H264, res.recommendedAlternative?.codec)
    }

    @Test
    fun `config validator warns when 1080p60 exceeds hardware fps ceiling`() {
        val enc30 = EncoderCapability(
            codecName = "c2.mtk.avc.encoder",
            mimeType = "video/avc",
            isHardwareAccelerated = true,
            isSoftwareOnly = false,
            maxWidth = 1920,
            maxHeight = 1080,
            maxFpsAt1080p = 30,
            minBitrateBps = 200_000,
            maxBitrateBps = 30_000_000,
            supportedColorFormats = 2,
        )
        val res = DeviceCapabilityInspector.validateConfig(
            VideoConfig(width = 1920, height = 1080, fps = 60, bitrateBps = 12_000_000, codec = VideoCodecType.H264),
            listOf(enc30),
        )
        assertTrue(res.isSupported)
        assertTrue(res.issues.any { it.field == "Frame Rate" })
    }

    @Test
    fun `audio DSP math detects silence and clipping accurately`() {
        val silent = ShortArray(256) { 0 }
        val (sDb, sClip) = AudioMeterMath.computeRmsDb(silent, silent.size)
        assertEquals(-60f, sDb, 0.01f)
        assertFalse(sClip)

        val loud = ShortArray(256) { 32_500 }
        val (lDb, lClip) = AudioMeterMath.computeRmsDb(loud, loud.size)
        assertTrue(lDb > -1f)
        assertTrue(lClip)
    }

    @Test
    fun `pcm mixer clamps values without integer overflow`() {
        val a = shortArrayOf(30_000, -30_000, 1000)
        val b = shortArrayOf(10_000, -10_000, 2000)
        val mixed = AudioMeterMath.mixPcm16(a, b, 3)
        assertEquals(Short.MAX_VALUE, mixed[0])
        assertEquals(Short.MIN_VALUE, mixed[1])
        assertEquals(3000.toShort(), mixed[2])
    }

    @Test
    fun `recovery decision separates valid and corrupt segments truthfully`() {
        val session = RecoverableSession(
            sessionId = "s1",
            title = "Test Session",
            startedAtMs = 1000L,
            mode = CaptureMode.SCREEN,
            status = SessionStatus.INTERRUPTED,
            reason = "Process terminated",
            segments = listOf(
                SegmentValidationInfo("g1", 1, "/tmp/1.mp4", SegmentStatus.FINALIZED, 15_000L, 1920, 1080, 2_000_000L, true, true, "OK"),
                SegmentValidationInfo("g2", 2, "/tmp/2.mp4", SegmentStatus.CORRUPT, 0L, 0, 0, 400L, false, false, "Truncated"),
            ),
        )
        assertEquals(1, session.validSegments.size)
        assertEquals(1, session.corruptSegments.size)
    }

    @Test
    fun `formatters output studio timecodes and sizes cleanly`() {
        assertEquals("01:05", StudioFormatters.formatDuration(65_000L))
        assertEquals("01:02:03", StudioFormatters.formatDuration(3_723_000L))
        assertEquals("1.00 GB", StudioFormatters.formatBytes(1_073_741_824L))
        assertEquals("1h 5m", StudioFormatters.formatEstimatedTime(3900L))
    }

    @Test
    fun `performance optimizer selects safe presets for low-end and low-storage devices`() {
        val ultraLite = com.example.core.reliability.DevicePerformanceOptimizer.computePreset(
            isLowRamFlag = true,
            totalRamMb = 1800L,
            freeStorageMb = 800L,
            max1080Fps = 30,
        )
        assertTrue(ultraLite.isLowEndDevice)
        assertTrue(ultraLite.isLowStorage)
        assertEquals(540, ultraLite.height)
        assertEquals(24, ultraLite.fps)
        assertEquals(128, ultraLite.minFreeSpaceMb)

        val lowEnd = com.example.core.reliability.DevicePerformanceOptimizer.computePreset(
            isLowRamFlag = false,
            totalRamMb = 2800L,
            freeStorageMb = 6000L,
            max1080Fps = 30,
        )
        assertEquals(720, lowEnd.height)
        assertEquals(30, lowEnd.fps)

        val flagship = com.example.core.reliability.DevicePerformanceOptimizer.computePreset(
            isLowRamFlag = false,
            totalRamMb = 8192L,
            freeStorageMb = 64_000L,
            max1080Fps = 60,
        )
        assertEquals(1080, flagship.height)
        assertEquals(60, flagship.fps)
        assertEquals(12, flagship.bitrateMbps)
    }
}
