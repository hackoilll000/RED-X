# Build Instructions

## Prerequisites
- JDK 11+ (Gradle compiles with `JavaVersion.VERSION_11`)
- Android SDK with API 37 installed (`ANDROID_SDK_ROOT`)

## Commands
```bash
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew lintDebug
```

## Outputs
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Unit/Robolectric XML reports: `app/build/test-results/testDebugUnitTest/`
- Lint HTML report: `app/build/reports/lint-results-debug.html`

> Do **not** commit `local.properties` or signing keystores. Note that `processDebugGoogleServices` logs a harmless warning if `google-services.json` is absent (`MissingGoogleServicesStrategy.WARN`), as Firebase is disabled.
