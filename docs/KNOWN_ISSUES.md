# Known Issues & Verification Gaps

## Confirmed Bugs Fixed
1. **Dead Red Stop Button on Floating Overlay** (`FloatingControlService.kt`): Previously invoked `startService(ACTION_STOP)` from a background overlay window and used a tiny `30dp` button inside a parent collapse handler. Fixed via `RecordingController` → `ScreenRecordService.activeInstance` direct dispatch + `46dp × scale` target + separated drag handle.
2. **Thread Race on `finalizedSegmentFiles`** (`ScreenRecordService.kt`): Changed to `CopyOnWriteArrayList`.
3. **Countdown Stop Leak** (`ScreenRecordService.kt`): `startJob` is now cancelled on Stop.
4. **Empty Segment `MediaMuxer.stop()` Crash Risk** (`ScreenCapturePipeline.kt`): Guarded with `muxerStarted && samplesWrittenInSegment > 0L` and enforced strictly monotonic PTS across pause/resume.
5. **Nullable `muxer!!` Force-Unwrap** (`ScreenCapturePipeline.kt`): Replaced with safe local references.
6. **`MediaProjection.Callback` Looper** (`ScreenRecordService.kt`): Explicitly bound to `Handler(Looper.getMainLooper())`.
7. **Library Details Close Button Bug** (`LibraryAndPlayerScreens.kt`): Previously triggered folder move; fixed with dedicated dialog.

## Remaining Limitations / Needs Physical Testing
- **No Emulator / ADB in Cloud Build:** All runtime media flows (`MediaProjection`, `MediaCodec`, `CameraX`, `WindowManager` overlays, `TileService`, MIUI/ColorOS battery behavior) are **`NOT VERIFIED` on physical hardware**.
- **Android 14+ Single-App Capture:** Overlay annotations and facecam may be excluded when capturing a single app window rather than the entire screen.
- **Android Lint Warnings:** Last full Lint pass reported **0 errors, 89 warnings** (primarily minor KTX/deprecation/string-extraction advisories).
- **Annotation Text Input:** Uses a centered `EditText` overlay without `FLAG_NOT_FOCUSABLE` so keyboard input works; tapping outside requires `Add` or `×`.
- **Full HSV Color Picker & Polygon Drawing:** Currently ships 8 preset colors and standard shapes (Line, Arrow, Rect, RoundRect, Circle, Ellipse); full HSV picker and arbitrary polygon tool remain future enhancements.
