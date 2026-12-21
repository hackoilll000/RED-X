# Permissions

Declared in `app/src/main/AndroidManifest.xml`:
- `RECORD_AUDIO` (runtime): mic capture in screen, camera, and audio modes.
- `CAMERA` (runtime, optional hardware feature): CameraX recorder & floating facecam.
- `POST_NOTIFICATIONS` (runtime API 33+): persistent Stop/Pause notification fallback & recovery alerts.
- `SYSTEM_ALERT_WINDOW` (special settings intent): optional floating overlay, live drawing tools, and facecam.
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (optional user-approved): helps prevent mid-recording kills.
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CAMERA`: Android 14+ typed FGS declarations.
- `WAKE_LOCK`, `VIBRATE`: normal install-time permissions.
- `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="28"`): legacy public MediaStore write support only.
- **Play Policy Compliance:** Zero broad storage permissions (`READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_EXTERNAL_STORAGE`).
