# FAQ

- **Why didn't the red Stop button work before?** Older overlay code invoked `startService(ACTION_STOP)` from a background window and used a tiny `30dp` button inside a parent collapse listener. It now uses `RecordingController` direct in-process dispatch and a dedicated `46dp × scale` button.
- **Why can't some apps' internal audio be recorded?** Android 10+ allows apps (e.g., DRM streaming or banking apps) to opt out of `AudioPlaybackCaptureConfiguration`. Capture Studio respects OS policy.
- **Do my drawings appear in the saved MP4?** Yes on standard full-screen `MediaProjection` captures where `TYPE_APPLICATION_OVERLAY` is composited; Android 14+ single-app capture should be verified on your specific phone.
- **Does closing the floating overlay stop recording?** No — tapping `×` hides only the toolbar. Use the red Stop button, notification action, Quick Settings tile, or Live Monitor to stop.
