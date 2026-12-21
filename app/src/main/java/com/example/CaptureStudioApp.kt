package com.example

import android.app.Application
import android.content.Intent
import androidx.room.Room
import com.example.core.data.CaptureStudioDatabase
import com.example.core.data.SettingsRepository
import com.example.core.diagnostics.DiagnosticsLogger
import com.example.core.model.LiveTelemetry
import com.example.core.reliability.RecordingReliabilityManager
import com.example.core.reliability.RecordingStateMachine
import com.example.core.storage.SegmentManifestStore
import com.example.core.storage.StorageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PendingProjectionConsent(
    val resultCode: Int,
    val data: Intent,
)

class CaptureStudioApp : Application() {

    lateinit var database: CaptureStudioDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var storageManager: StorageManager
        private set
    lateinit var manifestStore: SegmentManifestStore
        private set
    lateinit var diagnosticsLogger: DiagnosticsLogger
        private set
    lateinit var reliabilityManager: RecordingReliabilityManager
        private set

    val stateMachine = RecordingStateMachine()

    private val _telemetry = MutableStateFlow(LiveTelemetry())
    val telemetry: StateFlow<LiveTelemetry> = _telemetry.asStateFlow()

    @Volatile
    private var pendingProjectionConsent: PendingProjectionConsent? = null

    override fun onCreate() {
        super.onCreate()
        database = Room.databaseBuilder(
            applicationContext,
            CaptureStudioDatabase::class.java,
            "capture_studio.db",
        ).build()
        settingsRepository = SettingsRepository(applicationContext)
        storageManager = StorageManager(applicationContext)
        manifestStore = SegmentManifestStore(storageManager.manifestsDir)
        diagnosticsLogger = DiagnosticsLogger(applicationContext, database.diagnosticDao())
        reliabilityManager = RecordingReliabilityManager(
            context = applicationContext,
            sessionDao = database.sessionDao(),
            mediaDao = database.mediaDao(),
            storageManager = storageManager,
            manifestStore = manifestStore,
            logger = diagnosticsLogger,
        )
    }

    fun updateTelemetry(block: (LiveTelemetry) -> LiveTelemetry) {
        _telemetry.update(block)
    }

    fun setPendingProjectionConsent(resultCode: Int, data: Intent) {
        pendingProjectionConsent = PendingProjectionConsent(resultCode, data)
    }

    /**
     * Single-use consumption so MediaProjection consent tokens are NEVER reused across sessions.
     */
    fun consumePendingProjectionConsent(): PendingProjectionConsent? {
        val c = pendingProjectionConsent
        pendingProjectionConsent = null
        return c
    }
}
