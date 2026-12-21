# Camera & Facecam System

**Sources:** `ui/screens/CameraRecordScreen.kt`, `service/FacecamOverlayService.kt`.

- **In-App Camera Recorder:** CameraX `Preview` + `VideoCapture` (`camera-video:1.5.0`) with lens switch, AF/AE lock toggle, Video Stabilization toggle, live audio VU meter, and `MediaValidator` verification on save.
- **Floating Facecam Overlay:** Real CameraX `Preview` bound to a custom `Service` `LifecycleOwner`, supporting front/rear switch, `CIRCLE` / `ROUNDED_RECT` / `SQUARE` shapes, front mirror flip, 3 quick sizes (`104/128/160dp`), dragging with rotation clamping, and independent close `×`.
- Gracefully logs `FACECAM-PERM-001` or `FACECAM-BIND-001` and stops if permissions or camera hardware are unavailable.
