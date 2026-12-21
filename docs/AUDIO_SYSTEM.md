# Audio System

**Sources:** `core/media/ScreenCapturePipeline.kt`, `core/media/AudioCaptureEngine.kt`, `ui/screens/AudioStudioScreen.kt`.

- Supports **Microphone**, **Internal Audio** (`AudioPlaybackCaptureConfiguration`, API 29+), **Mic + Internal Mix** (`AudioMeterMath.mixPcm16`), and **Muted**.
- AAC-LC encoding with configurable sample rate, channels (mono/stereo), and bitrate (kbps).
- Live RMS dB metering, clipping detection, and >4s silence detection.
- **Live Mic Mute** during recording: `ScreenCapturePipeline.setMicMuted(Boolean)` zeroes mic PCM samples without interrupting internal playback audio or tearing down the AAC encoder.
- Respects Android playback-capture opt-outs; protected apps cannot be forced to emit capturable audio.
