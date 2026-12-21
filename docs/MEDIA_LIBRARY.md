# Media Library & Player

**Sources:** `core/data/CaptureStudioDatabase.kt`, `ui/screens/LibraryAndPlayerScreens.kt`.

- Room database `capture_studio.db` stores `MediaItemEntity`, `MediaCollectionEntity`, `RecordingSessionEntity`, `RecordingSegmentEntity`, and `DiagnosticEventEntity`.
- Supports grid/list style browsing, search, sorting, filtering, favorites, folder moves, rename, safe delete, export to public `MediaStore`, and sharing via `FileProvider`.
- Built-in Media3 `ExoPlayer` viewer includes ±100 ms and ±1 s frame-stepping controls.
