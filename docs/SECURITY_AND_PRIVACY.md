# Security & Privacy

- Offline-first: no network permissions (`INTERNET` is not declared in `AndroidManifest.xml`), no ads, no analytics, no Firebase runtime calls (dependencies commented out in `app/build.gradle.kts`).
- `android:allowBackup="false"` prevents unintended cloud backup of private recordings.
- `DiagnosticsLogger` records only structured error codes, subsystems, timestamps, and sanitized technical notes — never screenshots, audio, passwords, or tokens.
- `FileProvider` grants scoped read-only sharing URIs for user-initiated exports only.
- Release signing reads credentials strictly from environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`).
