# Floating Overlay System

**Source Files:**
- `app/src/main/java/com/example/service/FloatingControlService.kt`
- `app/src/main/java/com/example/service/FloatingIconDrawable.kt`
- `app/src/main/java/com/example/core/model/FloatingOverlayModels.kt`
- `app/src/main/java/com/example/ui/components/FloatingOverlaySettingsCard.kt`

## Root Causes Found & Fixed
1. **Unresponsive Red Stop Button on Android 8–15:** Previously called `startService(ACTION_STOP)` directly from a background overlay context, which modern Android and OEM ROMs can block silently. Fixed by introducing `RecordingController` + `ScreenRecordService.activeInstance` in-process dispatch on `MainLooper`.
2. **Accidental Collapse / Tiny Touch Targets:** Previously used `30dp` `TextView` Unicode glyphs inside a parent container `OnTouchListener` that collapsed the bar when a tap missed by 1dp. Fixed with `42–46dp × scale` `ImageView` buttons, crisp Canvas `FloatingIconDrawable` vectors, press-scale animation, haptic feedback, and a dedicated drag handle using `ViewConfiguration.scaledTouchSlop`.
3. **Settings Not Updating Live:** Previously read `settingsFlow.first()` only once in `onCreate()`. Now collects `settingsFlow` and `telemetry` continuously.
4. **Lost Position Across Sessions:** Added `SharedPreferences` (`floating_overlay_pos`) persistence, smooth `ValueAnimator` edge snapping, and `onConfigurationChanged` boundary clamping.

## Available Controls
- Drag Handle + Pulsing Tally Dot + Live Timer + FPS/File-Size/Low-Storage badge
- **Pause / Resume** (active recording)
- **Mic Mute / Unmute** (live zeroing of mic PCM in `ScreenCapturePipeline`)
- **Screenshot** (PNG via `ImageReader`)
- **Draw Tools** (toggles `AnnotationOverlayService`)
- **Facecam** (toggles `FacecamOverlayService`)
- **Open Studio** (`MainActivity`)
- **Stop (Red)** — stops & finalizes recording, or launches Screen Setup when idle
- **Hide (`×`)** — closes overlay only; recording continues with notification controls
- **Collapse / Expand chevron**

## Customization Options (DataStore Persisted)
- Layouts: `Horizontal`, `Vertical`, `Compact Pill`
- Themes: `Dark Studio`, `Glass`, `Teal Pro`, `Tally Red`, `Light`
- Opacity (`40%–100%`), Size (`0.80x–1.35x`), Snap to Edge, Auto-Dim after 4s
- Per-button visibility toggles + live Compose preview + `Reset Pos`

## Known Limitation
- `MediaProjection` captures `TYPE_APPLICATION_OVERLAY` windows by default in full-screen mode. Collapse the toolbar if you want minimal screen obstruction. Excluding only the toolbar from video capture without Android system-signature flags is not universally possible across stock Android builds (`NOT VERIFIED`).
