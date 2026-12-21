# Debugging Guide

Open **Health (Diagnostics)** inside the app to inspect live encoder capabilities, error events, and export a sanitized diagnostic report via `FileProvider`.

## Common Error Codes
- `PROJ-CONSENT-001` / `PROJ-INIT-001`: Missing or rejected single-use `MediaProjection` consent token.
- `PROJ-REVOKED-001`: OS revoked screen capture mid-session; completed segments finalized.
- `ENC-INIT-001` / `ENC-VIDEO-001`: Encoder rejected config or stopped unexpectedly; lower resolution/FPS or apply recommended profile.
- `STR-LOW-001` / `STR-CRIT-002`: Free space below `minFreeSpaceMb` safety threshold.
- `VAL-FAIL-001`: Output MP4 failed `MediaValidator` check.
- `MEM-LOW-001`: OS memory pressure callback during recording.
- `FACECAM-PERM-001` / `FACECAM-BIND-001`: Missing Camera/Overlay permission or CameraX bind error.
- `SVC-DUP-001`: Attempted duplicate start while a session is active.
