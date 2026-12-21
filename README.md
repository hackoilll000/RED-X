# Red T-Rex Recorder

Minimalist offline-first Android screen recorder, CameraX video recorder, AAC audio recorder, live annotation engine, crash-recovery vault, Media3 player, and Media3 Transformer editor.

- **Application ID:** `com.aistudio.capturestudio.aymndl`
- **Namespace:** `com.example`
- **Min / Target / Compile SDK:** `24 / 37 / 37`
- **Tech Stack:** Kotlin `2.4.21`, Jetpack Compose (Material 3), CameraX `1.5.0`, Media3 `1.5.1`, Room `2.7.0`, DataStore `1.1.7`, Coroutines `1.10.2`
- **Core Principle:** Recordings are valuable — segmented MP4 finalization, persistent manifests, and honest device-capability validation ensure sessions survive interruptions.

## Key Capabilities
- **Screen Recording (`ScreenRecordService` + `ScreenCapturePipeline`)**: MediaProjection + VirtualDisplay + MediaCodec (`H.264/AVC`, `H.265/HEVC`) + independent finalized MP4 segments with monotonic PTS across pause/resume.
- **Customizable Floating Overlay (`FloatingControlService`)**: Persistent drag position, edge snapping, Horizontal/Vertical/Compact layouts, 5 themes, opacity/scale sliders, auto-dim, direct in-process `RecordingController` bridge (fixing Android 8–15 background `startService()` stop blocks), Pause/Resume, Mic Mute/Unmute, Screenshot, Draw Tools, Facecam, Open Studio, Close `×`, live FPS/size/storage warning.
- **Live Annotation & Drawing Engine (`AnnotationOverlayService` + `AnnotationCanvasView` + `AnnotationEngine`)**: Freehand pen, smooth brush, highlighter, fine pen, marker, eraser, fading laser trail, pointer indicator, spotlight cutout, arrow, line, rect, rounded rect, circle, ellipse, numbered step markers, text annotations, Draw/Interact/Pointer mode switching, bounded undo/redo.
- **Floating Facecam (`FacecamOverlayService`)**: Real CameraX front/rear preview, Circle/RoundedRect/Square shapes, mirror flip, draggable/resizable, independent close.
- **Quick Settings Tile (`CaptureStudioTileService`)**: One-tap Start/Stop status tile.
- **Recovery & Diagnostics (`RecordingReliabilityManager`, `DiagnosticsLogger`)**: Orphan/incomplete segment detection, MP4 validation, privacy-safe structured logs & export.

## Documentation
Start with [`docs/AI_CODEBASE_GUIDE.md`](docs/AI_CODEBASE_GUIDE.md) or browse the full index in [`docs/README.md`](docs/README.md).

## Build & Test
```bash
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew lintDebug
```
> **Note:** Physical-device validation is required for MediaProjection, hardware encoders, OEM battery rules (MIUI/ColorOS/OneUI), and overlay capture behavior.
