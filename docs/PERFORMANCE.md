# Performance & Optimization

**Sources:** `core/reliability/DevicePerformanceOptimizer.kt`, `core/reliability/BatteryAndOemHelper.kt`, `core/annotation/AnnotationCanvasView.kt`.

- `DevicePerformanceOptimizer` inspects RAM/storage tiers and recommends a lower-cost profile on low-end/low-storage phones (`720p30`/`540p`) to avoid dropped frames or OOM kills.
- `AnnotationEngine` bounds undo history to `120` elements and `AnnotationCanvasView` uses hardware layer rendering + throttled laser-trail invalidation (`32ms`).
- `ScreenRecordService` holds a bounded 4-hour `PARTIAL_WAKE_LOCK`, polls thermal/memory/storage every `2.5s`, and logs `MEM-LOW-001` on `onTrimMemory(TRIM_MEMORY_RUNNING_LOW)`.
- Real-device FPS, thermal throttling, and battery impact are `NOT VERIFIED` in this cloud environment.
