# Testing Guide

## Automated Tests (JVM / Robolectric)
Run `./gradlew :app:testDebugUnitTest`:
- `app/src/test/java/com/example/StudioCoreLogicTest.kt` (9 unit tests: state machine, formatters, audio math, etc.)
- `app/src/test/java/com/example/ExampleRobolectricTest.kt` (4 Robolectric tests at `@Config(sdk = [36])`, including atomic `SegmentManifestStore` persistence)
- `app/src/test/java/com/example/ExampleUnitTest.kt` (1 baseline test)

## Mandatory 30-Point Physical-Device Overlay & Recording Checklist (`NEEDS_TESTING`)
1. Start from main app · 2. Start from idle floating bubble · 3. Expand toolbar · 4. Drag to multiple positions · 5. Snap to left/right edge · 6. Tap every button · 7. Stop from floating toolbar · 8. Pause from toolbar · 9. Resume · 10. Screenshot during recording · 11. Open drawing mode · 12. Draw freehand · 13. Change color · 14. Change brush size · 15. Eraser · 16. Undo/redo · 17. Shapes & arrows · 18. Interact pass-through mode · 19. Minimize · 20. Restore · 21. Rotate portrait/landscape · 22. Switch apps during recording · 23. Stop from notification · 24. Low-storage safety stop · 25. Long segmented session · 26. Process-kill & Recovery Centre · 27. Verify MP4 playback · 28. Confirm annotations appear in MP4 · 29. Verify overlay obstruction/behavior · 30. Verify responsiveness under load.
