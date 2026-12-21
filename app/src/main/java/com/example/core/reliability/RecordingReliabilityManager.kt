package com.example.core.reliability

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.example.core.data.MediaDao
import com.example.core.data.MediaItemEntity
import com.example.core.data.SessionDao
import com.example.core.diagnostics.DiagnosticsLogger
import com.example.core.media.MediaValidator
import com.example.core.model.CaptureMode
import com.example.core.model.RecoverableSession
import com.example.core.model.SegmentStatus
import com.example.core.model.SegmentValidationInfo
import com.example.core.model.SessionStatus
import com.example.core.model.ThermalLevel
import com.example.core.storage.SegmentManifestStore
import com.example.core.storage.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Highest-priority reliability subsystem.
 * Monitors thermal status, memory pressure, storage thresholds, unfinished sessions,
 * and validates every finalized segment before offering recovery.
 */
class RecordingReliabilityManager(
    private val context: Context,
    private val sessionDao: SessionDao,
    private val mediaDao: MediaDao,
    private val storageManager: StorageManager,
    private val manifestStore: SegmentManifestStore,
    private val logger: DiagnosticsLogger,
) {
    private val _recoverableSessions = MutableStateFlow<List<RecoverableSession>>(emptyList())
    val recoverableSessions: StateFlow<List<RecoverableSession>> = _recoverableSessions.asStateFlow()

    fun readThermalLevel(): ThermalLevel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalLevel.NOMINAL
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return ThermalLevel.NOMINAL
        return when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NOMINAL
            PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN,
            -> ThermalLevel.CRITICAL
            else -> ThermalLevel.NOMINAL
        }
    }

    fun isMemoryPressureHigh(): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.lowMemory || (info.totalMem > 0 && info.availMem.toFloat() / info.totalMem.toFloat() < 0.12f)
    }

    /**
     * Scans both Room and atomic JSON manifests for unfinished recording sessions
     * and rigorously validates each segment file on disk.
     */
    suspend fun scanForRecoverableSessions(): List<RecoverableSession> = withContext(Dispatchers.IO) {
        val dbUnfinished = sessionDao.getUnfinishedSessions()
        val manifestUnfinished = manifestStore.readAll().filter {
            it.status == SessionStatus.ACTIVE.name || it.status == SessionStatus.INTERRUPTED.name
        }

        val allIds = (dbUnfinished.map { it.sessionId } + manifestUnfinished.map { it.sessionId }).distinct()
        val results = mutableListOf<RecoverableSession>()

        for (sessionId in allIds) {
            val dbSession = dbUnfinished.firstOrNull { it.sessionId == sessionId }
            val manifest = manifestUnfinished.firstOrNull { it.sessionId == sessionId }
            val title = dbSession?.title ?: manifest?.title ?: "Interrupted Session"
            val startedAt = dbSession?.startedAtMs ?: manifest?.startedAtMs ?: 0L
            val mode = runCatching {
                CaptureMode.valueOf(dbSession?.mode ?: manifest?.mode ?: "SCREEN")
            }.getOrDefault(CaptureMode.SCREEN)
            val reason = dbSession?.failureReason ?: "Session did not finalize cleanly (possible process termination)."

            val dbSegments = sessionDao.getSegmentsForSession(sessionId)
            val segmentPaths = (dbSegments.map { it.segmentId to it.filePath } +
                manifest?.segments.orEmpty().map { it.segmentId to it.filePath })
                .distinctBy { it.second }

            val validatedSegments = segmentPaths.mapIndexed { idx, (segId, path) ->
                val file = File(path)
                val meta = MediaValidator.validate(file)
                val status = when {
                    !file.exists() -> SegmentStatus.MISSING
                    meta.isValid -> SegmentStatus.FINALIZED
                    else -> SegmentStatus.CORRUPT
                }
                SegmentValidationInfo(
                    segmentId = segId,
                    segmentIndex = idx + 1,
                    filePath = path,
                    status = status,
                    durationMs = meta.durationMs,
                    width = meta.width,
                    height = meta.height,
                    sizeBytes = meta.sizeBytes,
                    hasVideoTrack = meta.hasVideoTrack,
                    hasAudioTrack = meta.hasAudioTrack,
                    detail = meta.reason,
                )
            }

            if (validatedSegments.isNotEmpty() || dbSession != null) {
                results.add(
                    RecoverableSession(
                        sessionId = sessionId,
                        title = title,
                        startedAtMs = startedAt,
                        mode = mode,
                        status = SessionStatus.INTERRUPTED,
                        segments = validatedSegments,
                        reason = reason,
                    ),
                )
            }
        }

        _recoverableSessions.value = results
        if (results.isNotEmpty()) {
            logger.log(
                errorCode = "REC-SCAN-001",
                severity = "WARNING",
                subsystem = "RECOVERY",
                userMessage = "Detected ${results.size} unfinished recording session(s).",
                technicalDetails = results.joinToString { "${it.sessionId}: ${it.validSegments.size} valid / ${it.corruptSegments.size} invalid" },
                correctiveAction = "Open Recovery Centre to inspect and save verified segments.",
            )
        }
        results
    }

    /**
     * Recovers ONLY segments that pass real MediaValidator verification.
     * Returns count of recovered media items. Never marks invalid files as recovered.
     */
    suspend fun recoverValidSegments(session: RecoverableSession): Int = withContext(Dispatchers.IO) {
        var recoveredCount = 0
        for (seg in session.validSegments) {
            val file = File(seg.filePath)
            val meta = MediaValidator.validate(file)
            if (!meta.isValid) continue

            val existing = mediaDao.getByPath(file.absolutePath)
            if (existing == null) {
                val thumbFile = File(storageManager.screenshotsDir, "thumb_${seg.segmentId}.jpg")
                val generatedThumb = if (meta.hasVideoTrack) {
                    MediaValidator.generateThumbnail(file, thumbFile)
                } else null

                val segLabel = if (session.validSegments.size > 1) {
                    "${session.title} (Part ${seg.segmentIndex})"
                } else {
                    "${session.title} (Recovered)"
                }

                mediaDao.insert(
                    MediaItemEntity(
                        sessionId = session.sessionId,
                        title = segLabel,
                        filePath = file.absolutePath,
                        thumbnailPath = generatedThumb?.absolutePath,
                        mimeType = meta.mimeType,
                        captureMode = session.mode.name,
                        durationMs = meta.durationMs,
                        width = meta.width,
                        height = meta.height,
                        fps = meta.fps,
                        bitrateBps = meta.bitrateBps,
                        sizeBytes = meta.sizeBytes,
                        hasAudio = meta.hasAudioTrack,
                        codec = meta.codec,
                        folderName = "Recovered",
                        isPrivate = true,
                        isValidated = true,
                        segmentCount = 1,
                        createdAtMs = System.currentTimeMillis(),
                    ),
                )
            }
            sessionDao.updateSegmentStatus(seg.segmentId, SegmentStatus.RECOVERED.name)
            recoveredCount++
        }

        val finalStatus = if (recoveredCount > 0) SessionStatus.RECOVERED else SessionStatus.FAILED
        sessionDao.updateStatus(
            sessionId = session.sessionId,
            status = finalStatus.name,
            updatedAtMs = System.currentTimeMillis(),
            reason = if (recoveredCount > 0) "Recovered $recoveredCount validated segment(s)." else "No valid playable segments found.",
        )
        manifestStore.delete(session.sessionId)
        logger.log(
            errorCode = if (recoveredCount > 0) "REC-OK-002" else "REC-FAIL-003",
            severity = if (recoveredCount > 0) "INFO" else "ERROR",
            subsystem = "RECOVERY",
            userMessage = if (recoveredCount > 0) {
                "Recovered $recoveredCount verified segment(s) into the Recovered folder."
            } else {
                "No playable segments could be recovered from ${session.title}."
            },
            technicalDetails = "sessionId=${session.sessionId}",
            correctiveAction = if (recoveredCount > 0) "Inspect clips in Media Library." else "Corrupt partial files were not falsely marked saved.",
        )
        scanForRecoverableSessions()
        recoveredCount
    }

    suspend fun discardSession(session: RecoverableSession, deleteCorruptFiles: Boolean) = withContext(Dispatchers.IO) {
        if (deleteCorruptFiles) {
            session.corruptSegments.forEach { seg ->
                storageManager.deleteFileSafely(seg.filePath)
            }
        }
        sessionDao.updateStatus(
            sessionId = session.sessionId,
            status = SessionStatus.FAILED.name,
            updatedAtMs = System.currentTimeMillis(),
            reason = "Dismissed by user in Recovery Centre.",
        )
        manifestStore.delete(session.sessionId)
        scanForRecoverableSessions()
    }
}
