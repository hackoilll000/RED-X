# Architecture

Capture Studio uses a single-module Android app organized into clear feature & core packages under `app/src/main/java/com/example/`.

## Overall Application Architecture
```mermaid
flowchart TB
    UI[Jetpack Compose UI Screens] --> VM[StudioViewModel]
    VM --> RC[RecordingController]
    FO[FloatingControlService] --> RC
    QS[CaptureStudioTileService] --> RC
    NOTIF[Notification Actions] --> RC
    RC --> SRS[ScreenRecordService]
    SRS --> SCP[ScreenCapturePipeline]
    SCP --> MP[MediaProjection + VirtualDisplay]
    SCP --> MC[MediaCodec Video/AAC + MediaMuxer]
    SRS --> VAL[MediaValidator]
    SRS --> DB[(Room: CaptureStudioDatabase)]
    SRS --> MS[SegmentManifestStore]
    VM --> DS[(DataStore: SettingsRepository)]
    FO --> DS
    FO --> AO[AnnotationOverlayService]
    FO --> FC[FacecamOverlayService]
    AO --> AE[AnnotationEngine + AnnotationCanvasView]
    FC --> CX[CameraX Preview]
    VM --> VE[VideoEditEngine / Media3 Transformer]
```

## Recording Lifecycle & State Machine
Source: `core/reliability/RecordingStateMachine.kt`
```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> PERMISSION_REQUESTED
    PERMISSION_REQUESTED --> INITIALIZING
    INITIALIZING --> RECORDING
    INITIALIZING --> ERROR
    RECORDING --> PAUSED
    PAUSED --> RECORDING
    RECORDING --> FINALIZING
    PAUSED --> FINALIZING
    FINALIZING --> COMPLETED
    FINALIZING --> ERROR
    RECORDING --> RECOVERY
    COMPLETED --> IDLE
    ERROR --> IDLE
    RECOVERY --> IDLE
```

## Floating Overlay Communication
```mermaid
sequenceDiagram
    participant U as User
    participant FO as FloatingControlService
    participant RC as RecordingController
    participant SRS as ScreenRecordService
    participant P as ScreenCapturePipeline
    U->>FO: Tap Red Stop Button (46dp*scale)
    FO->>FO: Haptic buzz + Amber SAVING icon
    FO->>RC: dispatchStop(context)
    RC->>SRS: activeInstance.executeAction(ACTION_STOP) on MainLooper
    SRS->>SRS: @Synchronized handleStop() cancels startJob
    SRS->>FO: stopService(FloatingControlService)
    SRS->>P: stopAndFinalize() (joins drain threads + stops muxer safely)
    SRS->>SRS: Validate MP4 via MediaValidator & insert Room row
```

## Annotation Rendering & Capture Pipeline
```mermaid
flowchart LR
    T[User Touch] --> M{Interaction Mode}
    M -->|DRAWING / POINTER| C[AnnotationCanvasView Layer 1]
    M -->|INTERACTION| PASS[FLAG_NOT_TOUCHABLE -> Underlying App]
    C --> ENG[AnnotationEngine Bounded History 120]
    C --> DISP[Screen Surface]
    PASS --> DISP
    DISP --> MP[MediaProjection Full-Screen Capture]
```

## Audio / Video & Recovery Pipeline
```mermaid
flowchart TB
    VD[VirtualDisplay] --> VENC[MediaCodec H.264/H.265]
    MIC[AudioRecord MIC] --> MIX[PCM16 Mix / Live Mic Mute]
    INT[AudioPlaybackCapture API 29+] --> MIX
    MIX --> AENC[MediaCodec AAC]
    VENC --> MUX[MediaMuxer Segment MP4]
    AENC --> MUX
    MUX --> MAN[SegmentManifestStore Atomic JSON]
    MAN --> REC[RecordingReliabilityManager Recovery]
```

## Main Navigation
Routes defined in `MainActivity.kt`: `onboarding`, `permissions`, `home`, `screen_setup`, `live`, `camera`, `audio`, `library`, `player/{mediaId}`, `editor/{mediaId}`, `storage`, `profiles`, `settings`, `diagnostics`, `recovery`, `about`, `complete/{mediaId}`.
