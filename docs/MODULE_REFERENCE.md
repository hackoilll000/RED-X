# Module Reference

All packages live under `app/src/main/java/com/example/`:
- `core/annotation/`: `AnnotationModels.kt`, `AnnotationCanvasView.kt`
- `core/data/`: `CaptureStudioDatabase.kt` (Room entities/DAOs), `SettingsRepository.kt` (DataStore)
- `core/diagnostics/`: `DiagnosticsLogger.kt`
- `core/media/`: `ScreenCapturePipeline.kt`, `AudioCaptureEngine.kt`, `DeviceCapabilityInspector.kt`, `MediaValidator.kt`, `VideoEditEngine.kt`
- `core/model/`: `StudioModels.kt`, `FloatingOverlayModels.kt`
- `core/permissions/`: `PermissionHelper.kt`
- `core/reliability/`: `RecordingController.kt`, `RecordingStateMachine.kt`, `RecordingReliabilityManager.kt`, `BatteryAndOemHelper.kt`, `DevicePerformanceOptimizer.kt`
- `core/storage/`: `StorageManager.kt`, `SegmentManifestStore.kt`
- `service/`: `ScreenRecordService.kt`, `FloatingControlService.kt`, `FloatingIconDrawable.kt`, `AnnotationOverlayService.kt`, `FacecamOverlayService.kt`, `CaptureStudioTileService.kt`
- `ui/`: `StudioViewModel.kt`, `theme/`, `components/`, `screens/`
