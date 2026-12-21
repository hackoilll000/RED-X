# AI Codebase Guide

## Project Identity
- **Name:** Red T-Rex Recorder (formerly Rex Recorder / Capture Studio)
- **Application ID:** `com.aistudio.capturestudio.aymndl`
- **Namespace:** `com.example`
- **Languages:** Kotlin `2.4.21` (100% Kotlin + Compose UI; legacy Android View/Canvas only for `WindowManager` overlays)
- **Build System:** Gradle Kotlin DSL (`build.gradle.kts`, `app/build.gradle.kts`, `gradle/libs.versions.toml`)
- **SDKs:** `minSdk = 24`, `targetSdk = 37`, `compileSdk = 37`
- **UI Framework:** Jetpack Compose + Material 3 (`composeBom = 2026.06.01`)
- **Persistence:** Room `2.7.0` (`capture_studio.db`), DataStore Preferences `1.1.7`, JSON session manifests (`SegmentManifestStore`), `SharedPreferences` (`floating_overlay_pos`)

## Authoritative Source-Code Index

| Component | Actual File Path | Responsibility |
| --- | --- | --- |
| Application & DI | `app/src/main/java/com/example/CaptureStudioApp.kt` | Initializes Room, DataStore, Storage, ManifestStore, Diagnostics, ReliabilityManager, `stateMachine`, `telemetry`, single-use `MediaProjection` consent holder |
| Main Activity & Nav | `app/src/main/java/com/example/MainActivity.kt` | Single-activity Compose host, adaptive `NavigationBar`/`NavigationRail`, Navigation Compose routes, handles `EXTRA_OPEN_SCREEN_SETUP` on cold start and `onNewIntent` |
| Shared ViewModel | `app/src/main/java/com/example/ui/StudioViewModel.kt` | Exposes StateFlows for settings, media, diagnostics, permissions, encoders, storage, telemetry, audio recorder, and video editor |
| Recording Controller | `app/src/main/java/com/example/core/reliability/RecordingController.kt` | Single authoritative command gateway routing Stop/Pause/Resume/ToggleMic/Screenshot to `ScreenRecordService` |
| Recording Service | `app/src/main/java/com/example/service/ScreenRecordService.kt` | Typed ForegroundService (`mediaProjection|microphone`), in-process `activeInstance` bridge, `PARTIAL_WAKE_LOCK`, countdown job, health monitor, notifications, MP4 validation & MediaStore export |
| Screen Pipeline | `app/src/main/java/com/example/core/media/ScreenCapturePipeline.kt` | `MediaProjection` + `VirtualDisplay` + `MediaCodec` video/AAC + `MediaMuxer` segmented MP4, monotonic PTS across pause/resume, live `micMuted`, PNG screenshot |
| Audio Engine | `app/src/main/java/com/example/core/media/AudioCaptureEngine.kt` | Standalone AAC recorder + `AudioMeterMath` RMS dB/clipping/mixing |
| Capability Inspector | `app/src/main/java/com/example/core/media/DeviceCapabilityInspector.kt` | Queries `MediaCodecList` honestly for supported encoders, sizes, FPS, bitrates |
| Media Validator | `app/src/main/java/com/example/core/media/MediaValidator.kt` | Validates finalized MP4/M4A via `MediaMetadataRetriever` / `MediaExtractor` and generates thumbnails |
| Video Edit Engine | `app/src/main/java/com/example/core/media/VideoEditEngine.kt` | Media3 `Transformer` export with trim, FPS drop effect, text overlay & ETA |
| Floating Overlay | `app/src/main/java/com/example/service/FloatingControlService.kt` | Draggable/edge-snapping toolbar with live DataStore sync, position memory, auto-dim, Draw/Facecam/Pause/Mic/Shot/OpenApp/Stop/Close controls |
| Overlay Icons | `app/src/main/java/com/example/service/FloatingIconDrawable.kt` | Resolution-independent Canvas vector icons |
| Annotation Models | `app/src/main/java/com/example/core/annotation/AnnotationModels.kt` | Tools, brush styles, interaction modes & bounded undo/redo `AnnotationEngine` |
| Annotation Canvas | `app/src/main/java/com/example/core/annotation/AnnotationCanvasView.kt` | Hardware-accelerated View drawing freehand, shapes, arrows, laser trail, spotlight, step markers & text |
| Annotation Service | `app/src/main/java/com/example/service/AnnotationOverlayService.kt` | Two-layer `WindowManager` service (pass-through Canvas + draggable tool strip) |
| Facecam Service | `app/src/main/java/com/example/service/FacecamOverlayService.kt` | Draggable/resizable CameraX floating preview (`CIRCLE`, `ROUNDED_RECT`, `SQUARE`, front/rear, mirror) |
| Quick Settings Tile | `app/src/main/java/com/example/service/CaptureStudioTileService.kt` | API 24+ QS tile displaying live status & dispatching Stop or opening Screen Setup |
| State Machine | `app/src/main/java/com/example/core/reliability/RecordingStateMachine.kt` | Validated transitions between IDLE, PERMISSION_REQUESTED, INITIALIZING, RECORDING, PAUSED, FINALIZING, COMPLETED, ERROR, RECOVERY |
| Reliability & Recovery | `app/src/main/java/com/example/core/reliability/RecordingReliabilityManager.kt` | Scans unfinished sessions, validates surviving segments, recovers valid clips |
| Performance Optimizer | `app/src/main/java/com/example/core/reliability/DevicePerformanceOptimizer.kt` | Evaluates RAM/storage tier to recommend safe profiles for low-end devices |
| Storage Manager | `app/src/main/java/com/example/core/storage/StorageManager.kt` | Private directories, MediaStore export, free-space estimates, temp cleanup |
| Manifest Store | `app/src/main/java/com/example/core/storage/SegmentManifestStore.kt` | Atomic JSON segment manifests for crash survival |
| Diagnostics Logger | `app/src/main/java/com/example/core/diagnostics/DiagnosticsLogger.kt` | Privacy-safe Room-backed structured events + report export |
| Overlay Settings UI | `app/src/main/java/com/example/ui/components/FloatingOverlaySettingsCard.kt` | Live Compose preview, theme/layout selectors, Show/Hide, Draw, Facecam, Reset Pos |
| Settings/Diag/Recovery | `app/src/main/java/com/example/ui/screens/SettingsDiagnosticsRecoveryAbout.kt` | Settings, Encoder Diagnostics, Recovery Centre, About & Privacy screens |

## Critical Call Chains
- **Start Recording:** `ScreenSetupScreen` → `MediaProjectionManager.createScreenCaptureIntent()` → `StudioViewModel.launchScreenRecording()` → `CaptureStudioApp.setPendingProjectionConsent()` → `ContextCompat.startForegroundService(ScreenRecordService, ACTION_START)` → `ScreenRecordService.handleStart()` consumes token once → `ScreenCapturePipeline.start()` → `FloatingControlService.start()`.
- **Stop Recording (Overlay / UI / QS Tile):** Button tap → `RecordingController.dispatchStop(context)` → `ScreenRecordService.dispatchAction(ACTION_STOP)` → invokes `activeInstance.executeAction(ACTION_STOP)` directly on `MainLooper` (bypasses Android 8–15 background `startService()` restrictions) → `@Synchronized handleStop()` cancels `startJob`, transitions to `FINALIZING`, stops `FloatingControlService`, calls `pipeline.stopAndFinalize()`, validates each MP4 via `MediaValidator`, inserts into Room, deletes manifest, notifies user.
- **Live Annotation Capture:** `FloatingControlService` Draw button → `AnnotationOverlayService.toggle()` → Layer 1 full-screen `AnnotationCanvasView` (`TYPE_APPLICATION_OVERLAY`, toggles `FLAG_NOT_TOUCHABLE` for Interaction pass-through) + Layer 2 draggable toolbar. Note: `MediaProjection` captures `TYPE_APPLICATION_OVERLAY` windows by default in full-screen capture; single-app capture on Android 14+ may exclude overlays depending on OS behavior (`NOT VERIFIED` on physical devices).

## Instructions for External AI Reviewers
1. Read the actual source files listed above before proposing changes.
2. Trace bugs through the full call chain (`UI/Overlay → RecordingController → ScreenRecordService → ScreenCapturePipeline`).
3. Distinguish confirmed source-level bugs from device-specific hypotheses requiring physical hardware testing.
4. Preserve working features, single-use `MediaProjection` tokens, Room schemas, and signing configs in `app/build.gradle.kts`.
5. Never suggest bypassing Android security controls, Play Protect, or `MediaProjection` consent.
