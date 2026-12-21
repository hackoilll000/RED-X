# Live Annotation & Drawing Engine

**Source Files:**
- `app/src/main/java/com/example/core/annotation/AnnotationModels.kt`
- `app/src/main/java/com/example/core/annotation/AnnotationCanvasView.kt`
- `app/src/main/java/com/example/service/AnnotationOverlayService.kt`

## Two-Layer Overlay Design
1. **Canvas Layer (`AnnotationCanvasView`)**: Full-screen hardware-accelerated `View` (`LAYER_TYPE_HARDWARE`) mounted as `TYPE_APPLICATION_OVERLAY`.
2. **Draggable Tool Strip**: Separate `WindowManager` window with mode switch, tool chips, color presets, size `SeekBar`, Undo/Redo, 2-step Clear confirmation, collapse toggle, and Close `×`.

## Interaction Modes
- **Draw:** Touches draw strokes, shapes, numbered steps, or text callouts on the canvas.
- **Interact:** Adds `FLAG_NOT_TOUCHABLE` so touches pass directly to the underlying app while annotations remain visible.
- **Laser / Pointer:** Renders a fading red laser trail or pointer circle without saving permanent strokes.

## Supported Tools
`PEN`, `SMOOTH_BRUSH`, `HIGHLIGHTER`, `FINE_PEN`, `MARKER`, `ERASER`, `LASER`, `POINTER`, `SPOTLIGHT`, `ARROW`, `LINE`, `RECT`, `ROUNDED_RECT`, `CIRCLE`, `ELLIPSE`, `NUMBERED_MARKER`, `TEXT`.

## Memory & Reliability
- `AnnotationEngine` caps active history at `120` elements to prevent unbounded memory growth during long sessions.
- Eraser uses proximity hit-testing against stroke points and shape bounding boxes.
- Opening or collapsing the toolbar preserves active strokes.

## Capture Caveat (`NEEDS_TESTING`)
Full-screen `MediaProjection` normally captures `TYPE_APPLICATION_OVERLAY` windows, so drawings appear in the resulting MP4 on standard Android builds. On Android 14+ **Single App** capture or OEM devices with custom secure-layer policies, overlay capture behavior must be verified on physical hardware (`NOT VERIFIED`).
