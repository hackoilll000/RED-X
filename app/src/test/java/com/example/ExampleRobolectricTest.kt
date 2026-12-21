package com.example

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.core.storage.StorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Red T-Rex Recorder`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Red T-Rex Recorder", context.getString(R.string.app_name))
    }

    @Test
    fun `storage manager uses durable filesDir and sanitizes names`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sm = StorageManager(context)
        assertTrue(sm.recordingsDir.absolutePath.contains(context.filesDir.absolutePath))
        val sanitized = sm.sanitizeFileName("My:Demo/Clip*01?")
        assertEquals("My_Demo_Clip_01", sanitized)
        val est = sm.estimateFileSizeBytes(60L, 12_000_000, 192_000)
        assertTrue("Expected realistic MP4 size estimate > 80MB", est > 80_000_000L)
    }

    @Test
    fun `manifest declares ScreenRecordService and no broad READ_MEDIA permissions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES,
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(perms.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"))
        assertTrue(perms.contains("android.permission.RECORD_AUDIO"))
        assertTrue(perms.contains("android.permission.CAMERA"))
        assertTrue(perms.contains("android.permission.WAKE_LOCK"))
        assertTrue(perms.contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
        assertTrue(!perms.contains("android.permission.READ_MEDIA_IMAGES"))
        assertTrue(!perms.contains("android.permission.READ_MEDIA_VIDEO"))
        assertTrue(!perms.contains("android.permission.QUERY_ALL_PACKAGES"))

        val services = pkgInfo.services?.map { it.name }.orEmpty()
        assertTrue(services.any { it.endsWith("ScreenRecordService") })
        assertTrue(services.any { it.endsWith("FloatingControlService") })
        assertTrue(services.any { it.endsWith("AnnotationOverlayService") })
        assertTrue(services.any { it.endsWith("FacecamOverlayService") })
        assertTrue(services.any { it.endsWith("CaptureStudioTileService") })

        val facecamInfo = pkgInfo.services?.firstOrNull { it.name.endsWith("FacecamOverlayService") }
        assertTrue(
            "FacecamOverlayService must declare foregroundServiceType=camera",
            (facecamInfo?.foregroundServiceType ?: 0) and
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA != 0,
        )

        assertEquals(
            com.example.core.reliability.AfterStartAction.HOME,
            com.example.core.reliability.AfterStartAction.fromId("home"),
        )
        assertEquals(
            com.example.core.reliability.AfterStartAction.APP,
            com.example.core.reliability.AfterStartAction.fromId("app"),
        )
        assertEquals(
            com.example.core.reliability.AfterStartAction.NONE,
            com.example.core.reliability.AfterStartAction.fromId("none"),
        )
        assertEquals(
            com.example.core.reliability.AfterStartAction.HOME,
            com.example.core.reliability.AfterStartAction.fromId("unknown"),
        )
    }

    @Test
    fun `segment manifest persists and reloads atomically`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = java.io.File(context.filesDir, "test_manifests").apply { mkdirs() }
        try {
            val store = com.example.core.storage.SegmentManifestStore(dir)
            val m = com.example.core.storage.SessionManifest(
                sessionId = "CS_TEST01",
                title = "Studio Demo",
                mode = "SCREEN",
                status = "ACTIVE",
                startedAtMs = 100L,
                updatedAtMs = 200L,
                targetWidth = 1920,
                targetHeight = 1080,
                targetFps = 60,
                codec = "H.264 / AVC",
                segments = listOf(
                    com.example.core.storage.ManifestSegment("seg1", 1, "/files/seg_001.mp4", "FINALIZED", 100L, 150L, 5000L, 102400L),
                ),
            )
            store.write(m)
            val loaded = store.read("CS_TEST01")
            assertEquals("Studio Demo", loaded?.title)
            assertEquals(1, loaded?.segments?.size)
            assertEquals("FINALIZED", loaded?.segments?.first()?.status)
            store.delete("CS_TEST01")
            assertEquals(0, store.readAll().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
