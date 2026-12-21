# Recording Engine

**Source Files:**
- `app/src/main/java/com/example/service/ScreenRecordService.kt`
- `app/src/main/java/com/example/core/media/ScreenCapturePipeline.kt`
- `app/src/main/java/com/example/core/media/DeviceCapabilityInspector.kt`
- `app/src/main/java/com/example/core/media/MediaValidator.kt`

## Pipeline Summary
- Uses single-use `MediaProjection` consent tokens consumed via `CaptureStudioApp.consumePendingProjectionConsent()`.
- Binds `MediaProjection.Callback` to `Handler(Looper.getMainLooper())` to handle revocation gracefully.
- Encodes video via `MediaCodec` surface input (`H.264/AVC` or `H.265/HEVC`), prioritizing hardware codecs reported by `MediaCodecList`.
- Rotates independent MP4 segments (`MediaMuxer`) on segment duration thresholds (default 5 min) so prior segments remain valid if a later segment fails.
- Enforces strictly monotonic non-decreasing PTS across pause/resume for both video (`lastVideoPtsUs`) and audio (`lastAudioPtsUs`).
- Guards `muxer.stop()` with `muxerStarted && samplesWrittenInSegment > 0L` to avoid `IllegalStateException` on empty segments.
- Uses `CopyOnWriteArrayList` for `finalizedSegmentFiles` to prevent `ConcurrentModificationException`.
- Holds a bounded 4-hour `PARTIAL_WAKE_LOCK` during active recording and releases it reliably on stop/error/destroy.
- Cancels `startJob` countdown coroutine immediately if Stop is tapped during countdown.
- Validates every output MP4 with `MediaValidator` before adding it to Room or exporting to public `MediaStore`.
