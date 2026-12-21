# Project Overview

**Capture Studio** (Application ID `com.aistudio.capturestudio.aymndl`) is an offline-first Android media capture suite combining screen recording, CameraX video recording, standalone AAC audio recording, live screen annotations, floating facecam, crash recovery, Media3 playback, and Media3 Transformer editing.

## Non-Negotiable Principles
1. Never carelessly lose a recording (segmented MP4 + persistent manifests + `MediaValidator`).
2. Never advertise unsupported hardware encoders, codecs, or frame rates.
3. No mandatory account, ads, analytics, watermarks, or cloud lock-in.
4. Respect Android privacy, `MediaProjection` single-use consent, and Play Protect / OEM battery rules.
