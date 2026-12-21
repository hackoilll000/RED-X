# Capture Studio Documentation Index

Every document in this directory is derived from the actual source code in `app/src/main/java/com/example/`. Items that require physical-device verification are explicitly labeled `NEEDS_TESTING` or `NOT VERIFIED`.

| Document | Purpose |
| --- | --- |
| [AI_CODEBASE_GUIDE.md](AI_CODEBASE_GUIDE.md) | Primary index and call-chain guide for external AI reviewers |
| [PROJECT_OVERVIEW.md](PROJECT_OVERVIEW.md) | Goals, scope, and non-negotiable engineering principles |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Layered package structure and Mermaid system diagrams |
| [APPLICATION_FLOW.md](APPLICATION_FLOW.md) | Navigation routes, state flows, and user journeys |
| [MODULE_REFERENCE.md](MODULE_REFERENCE.md) | Detailed class-by-class reference with real file paths |
| [RECORDING_ENGINE.md](RECORDING_ENGINE.md) | MediaProjection, VirtualDisplay, MediaCodec, MediaMuxer pipeline |
| [FLOATING_OVERLAY_SYSTEM.md](FLOATING_OVERLAY_SYSTEM.md) | Root-cause bug fixes, drag/touch system, customization & themes |
| [ANNOTATION_ENGINE.md](ANNOTATION_ENGINE.md) | Live drawing tools, pass-through modes, and capture caveats |
| [AUDIO_SYSTEM.md](AUDIO_SYSTEM.md) | Mic, internal playback capture, mixing, mute & VU metering |
| [CAMERA_SYSTEM.md](CAMERA_SYSTEM.md) | CameraX recorder & floating facecam overlay |
| [STORAGE_SYSTEM.md](STORAGE_SYSTEM.md) | Private vault, public MediaStore export, FileProvider & quotas |
| [MEDIA_LIBRARY.md](MEDIA_LIBRARY.md) | Room schema, search/sort/filter, folders & ExoPlayer playback |
| [VIDEO_EDITOR.md](VIDEO_EDITOR.md) | Media3 Transformer trim, FPS conversion & export engine |
| [RECORDING_RECOVERY.md](RECORDING_RECOVERY.md) | Segmented manifests, crash recovery & MP4 integrity checks |
| [PERFORMANCE.md](PERFORMANCE.md) | Device tier optimizer, wake lock, thermal & memory monitoring |
| [ANDROID_COMPATIBILITY.md](ANDROID_COMPATIBILITY.md) | API 24–37 behavior differences and OEM battery guidance |
| [PERMISSIONS.md](PERMISSIONS.md) | Manifest permissions, runtime prompts & Play policy compliance |
| [SECURITY_AND_PRIVACY.md](SECURITY_AND_PRIVACY.md) | Offline guarantees, logging hygiene & FileProvider boundaries |
| [DEPENDENCIES.md](DEPENDENCIES.md) | Active vs commented dependencies from `gradle/libs.versions.toml` |
| [BUILD_INSTRUCTIONS.md](BUILD_INSTRUCTIONS.md) | Local Gradle builds, APK location & environment constraints |
| [TESTING_GUIDE.md](TESTING_GUIDE.md) | Unit/Robolectric suite + 30-point physical overlay test matrix |
| [DEBUGGING_GUIDE.md](DEBUGGING_GUIDE.md) | Error codes, log export & troubleshooting playbook |
| [KNOWN_ISSUES.md](KNOWN_ISSUES.md) | Verified bugs fixed, remaining warnings & device-verification gaps |
| [FEATURE_STATUS.md](FEATURE_STATUS.md) | Honest status matrix across every requested capability |
| [ROADMAP.md](ROADMAP.md) | Prioritized engineering improvements |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Coding conventions, modularity & PR rules |
| [CHANGELOG.md](CHANGELOG.md) | Chronological summary of engineering upgrades |
| [FAQ.md](FAQ.md) | Common questions on overlay, audio capture & storage |
