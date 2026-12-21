# Changelog

## Unreleased (Current Engineering Upgrade)
- Added `RecordingController` in-process command bridge to eliminate background `startService()` stop blocks on Android 8–15.
- Rebuilt `FloatingControlService` with persistent position memory, edge snapping, auto-dim, 3 layouts, 5 themes, live DataStore sync, crisp Canvas icons (`FloatingIconDrawable`), mic mute, live FPS/file-size/storage warning, Draw Tools & Facecam shortcuts, and reliable `46dp × scale` red Stop button.
- Added live annotation & drawing engine (`AnnotationModels.kt`, `AnnotationCanvasView.kt`, `AnnotationOverlayService.kt`) with 17 tools, Draw/Interact/Laser modes, and bounded undo/redo history.
- Added real CameraX draggable/resizable `FacecamOverlayService` (front/rear, 3 shapes, mirror flip).
- Added API 24+ `CaptureStudioTileService` Quick Settings tile.
- Added `FloatingOverlaySettingsCard` with live Compose preview.
- Added complete `docs/` AI-readiness suite, Mermaid diagrams, `SECURITY.md`, GitHub Actions CI, PR template, and 5 Issue templates.
