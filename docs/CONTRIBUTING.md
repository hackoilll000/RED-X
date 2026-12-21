# Contributing

1. Inspect actual source files before changing architecture; keep edits focused and modular.
2. Never add mock buttons, fake telemetry, or bypass Android security/consent flows.
3. Never commit keystores, `.env` secrets, `local.properties`, or personal recordings.
4. Run `./gradlew assembleDebug`, `./gradlew :app:testDebugUnitTest`, and `./gradlew lintDebug` before opening a PR.
5. Update `docs/FEATURE_STATUS.md` and `docs/KNOWN_ISSUES.md` when behavior or verification status changes.
