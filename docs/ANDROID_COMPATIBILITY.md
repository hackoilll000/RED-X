# Android Compatibility

- **Min SDK:** `24` (Android 7.0)
- **Target / Compile SDK:** `37`
- **API 24–28:** Uses legacy `WRITE_EXTERNAL_STORAGE` (capped `maxSdkVersion="28"`) for optional public export.
- **API 26+:** `TYPE_APPLICATION_OVERLAY` window type for floating controls, annotation canvas, and facecam.
- **API 29+:** `AudioPlaybackCaptureConfiguration` internal audio capture (where permitted by target app); typed `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`.
- **API 30+:** Combines `FOREGROUND_SERVICE_TYPE_MICROPHONE` only when `RECORD_AUDIO` permission is granted.
- **API 33+:** Runtime `POST_NOTIFICATIONS` permission for recording controls & completion alerts.
- **API 34+:** Supports single-app vs entire-screen consent sheet; `CaptureStudioTileService` uses `PendingIntent` with `startActivityAndCollapse`.
- **OEM Battery Guidance:** `BatteryAndOemHelper` links users to standard App Battery & Power settings (MIUI/ColorOS/OneUI) without bypassing OS controls.
