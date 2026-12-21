# Storage System

**Sources:** `core/storage/StorageManager.kt`, `core/storage/SegmentManifestStore.kt`, `ui/screens/StorageAndProfilesScreens.kt`.

- Default storage uses persistent **app-private** files (never cache!) for recordings, screenshots, exports, thumbnails, and JSON manifests.
- Optional **public `MediaStore`** export copies finalized media while leaving originals safe until deleted by the user.
- `FileProvider` (`${applicationId}.fileprovider`, `res/xml/file_paths.xml`) enables secure sharing.
- Active recording health monitor checks free space every `2.5s` and gracefully finalizes if space hits `minFreeSpaceMb` (error code `STR-CRIT-002`).
- Low-storage amber warning also renders live inside the floating overlay status badge.
