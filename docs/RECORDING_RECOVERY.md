# Recording Recovery

**Sources:** `core/reliability/RecordingReliabilityManager.kt`, `core/storage/SegmentManifestStore.kt`, `ui/screens/SettingsDiagnosticsRecoveryAbout.kt` (`RecoveryScreen`).

- Every active screen-recording session writes an atomic JSON manifest listing segment indices, paths, and statuses.
- Completed segments are finalized independently (`MediaMuxer.stop()`), so a crash or kill in segment N preserves segments `1..N-1`.
- On startup or manual scan in **Recovery Centre**, unfinished sessions are audited via `MediaValidator`. Playable clips can be recovered into the Library; corrupt/incomplete files are flagged cleanly rather than silently deleted.
