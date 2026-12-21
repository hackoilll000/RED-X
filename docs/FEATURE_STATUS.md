# Feature Status Matrix

Status labels: `IMPLEMENTED`, `PARTIALLY_IMPLEMENTED`, `NOT_IMPLEMENTED`, `BROKEN`, `NEEDS_TESTING`, `UNSUPPORTED_ON_DEVICE`, `DEPRECATED`.

| Feature | Status | Source Files | Notes / Limitations |
| --- | --- | --- | --- |
| MediaProjection Screen Recording (H.264/H.265) | IMPLEMENTED / NEEDS_TESTING | `ScreenRecordService.kt`, `ScreenCapturePipeline.kt` | Needs real-device hardware verification |
| Segmented MP4 Recording & Crash Recovery | IMPLEMENTED / NEEDS_TESTING | `SegmentManifestStore.kt`, `RecordingReliabilityManager.kt` | Unit/Robolectric tested; needs kill-test on phone |
| Reliable Stop / Pause / Resume Bridge | IMPLEMENTED / NEEDS_TESTING | `RecordingController.kt`, `ScreenRecordService.kt` | Fixes background `startService()` stop blocks |
| Customizable Floating Overlay (Themes/Layouts/Opacity/Size/Snap/Auto-Dim) | IMPLEMENTED / NEEDS_TESTING | `FloatingControlService.kt`, `FloatingOverlaySettingsCard.kt` | Position persisted in `SharedPreferences` |
| Live Screen Drawing & Annotation Overlay | IMPLEMENTED / NEEDS_TESTING | `AnnotationModels.kt`, `AnnotationCanvasView.kt`, `AnnotationOverlayService.kt` | 17 tools + Draw/Interact/Laser modes + Undo/Redo |
| Floating CameraX Facecam Overlay | IMPLEMENTED / NEEDS_TESTING | `FacecamOverlayService.kt` | Front/rear, Circle/RoundRect/Square, mirror, resize |
| Quick Settings Tile | IMPLEMENTED / NEEDS_TESTING | `CaptureStudioTileService.kt` | API 24+ live state tile |
| Mic / Internal Audio / Mix / Live Mute | IMPLEMENTED / NEEDS_TESTING | `ScreenCapturePipeline.kt`, `AudioCaptureEngine.kt` | Internal audio respects Android 10+ app opt-out |
| Device Capability Validation & Low-End Optimizer | IMPLEMENTED | `DeviceCapabilityInspector.kt`, `DevicePerformanceOptimizer.kt` | Honest hardware checks |
| Media Library (Search/Sort/Filter/Folders/ExoPlayer) | IMPLEMENTED | `LibraryAndPlayerScreens.kt`, `CaptureStudioDatabase.kt` | Room-backed offline vault |
| Video Editor (Media3 Transformer Trim/FPS/Text) | IMPLEMENTED / NEEDS_TESTING | `VideoEditEngine.kt`, `EditorScreen.kt` | Preserves original clips |
| Separate RGB/HSV Wheel & Polygon Tool | PARTIALLY_IMPLEMENTED | `AnnotationModels.kt` | 8 curated color presets shipped; full HSV wheel & polygon tool on roadmap |
| Home-Screen App Widget | NOT_IMPLEMENTED | — | Quick Settings tile provided instead |
| Excluding Floating Toolbar from Full-Screen Capture | UNSUPPORTED_ON_DEVICE | — | Stock Android `MediaProjection` captures `TYPE_APPLICATION_OVERLAY` by default |
