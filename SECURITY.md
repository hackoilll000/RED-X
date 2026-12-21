# Security Policy

## Privacy & Data Handling
Capture Studio is designed to be **offline-first** with no mandatory account, ads, analytics, or cloud upload.
- Recordings, screenshots, exports, and manifests are stored in app-private storage by default (`StorageManager`), with optional user-initiated export to public `MediaStore`.
- Diagnostic reports (`DiagnosticsLogger`) record structured error codes, subsystem names, and timestamps — never passwords, tokens, screen pixels, or microphone content.
- `android:allowBackup="false"` is set in `app/src/main/AndroidManifest.xml`.

## Repository Safety Checklist
- Never commit `*.jks`, `*.keystore` signing credentials (note: `debug.keystore` is AI Studio's local debug-only template), `.env` with real API keys, or user recordings.
- Release signing in `app/build.gradle.kts` reads `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` strictly from environment variables.
- Firebase dependencies in `app/build.gradle.kts` are commented out and unused.

## Reporting a Vulnerability
Please open a **private security advisory** on GitHub rather than a public issue, and include:
1. Affected version and Android API level.
2. Steps to reproduce (without sharing personal recordings).
3. Impact assessment and suggested remediation (if known).
