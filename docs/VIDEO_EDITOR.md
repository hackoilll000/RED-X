# Video Editor

**Sources:** `core/media/VideoEditEngine.kt`, `ui/screens/EditorScreen.kt`.

- Powered by **Media3 Transformer** (`1.5.1`).
- Supports trimming, target FPS conversion (`FrameDropEffect`), text overlay burning, audio extraction, cancellation, and live export ETA.
- Outputs are written as new files in the `Exports` folder and verified with `MediaValidator`; original source recordings are never overwritten or deleted.
