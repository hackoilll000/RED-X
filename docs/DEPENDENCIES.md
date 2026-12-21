# Dependencies

Source: `gradle/libs.versions.toml` and `app/build.gradle.kts`.

## Active Runtime Dependencies
- Jetpack Compose BOM `2026.06.01`, Material 3, Material Icons Extended, Activity Compose `1.10.1`, Navigation Compose `2.8.9`
- Lifecycle `2.8.7` (`runtime-ktx`, `runtime-compose`, `viewmodel-compose`)
- Coroutines `1.10.2` (`core`, `android`)
- Room `2.7.0` (`runtime`, `ktx`, KSP `compiler`)
- DataStore Preferences `1.1.7`
- CameraX `1.5.0` (`core`, `camera2`, `lifecycle`, `video`, `view`)
- Media3 `1.5.1` (`common`, `exoplayer`, `ui`, `transformer`, `effect`)
- Coil Compose `2.7.0`
- Core KTX `1.18.0`

## Active Test Dependencies
- JUnit `4.13.2`, Robolectric `4.16.1`, Coroutines Test `1.10.2`, AndroidX Test Core `1.6.1`, Runner `1.6.2`, Espresso `3.7.0`

## Commented / Unused Dependencies
Firebase BOM/AI/Firestore/Auth, Retrofit, OkHttp, Moshi, Accompanist Permissions, Play Services Location are commented out in `app/build.gradle.kts`.
