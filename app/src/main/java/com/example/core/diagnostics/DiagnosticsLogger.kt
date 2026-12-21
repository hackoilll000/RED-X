package com.example.core.diagnostics

import android.content.Context
import android.os.Build
import com.example.core.data.DiagnosticDao
import com.example.core.data.DiagnosticEventEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticsLogger(
    private val context: Context,
    private val diagnosticDao: DiagnosticDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var loggingEnabled: Boolean = true

    fun observeEvents(): Flow<List<DiagnosticEventEntity>> = diagnosticDao.observeEvents()

    fun log(
        errorCode: String,
        severity: String,
        subsystem: String,
        userMessage: String,
        technicalDetails: String = "",
        correctiveAction: String = "",
    ) {
        if (!loggingEnabled && severity == "INFO") return
        scope.launch {
            runCatching {
                diagnosticDao.insert(
                    DiagnosticEventEntity(
                        errorCode = errorCode,
                        severity = severity,
                        subsystem = subsystem,
                        timestampMs = System.currentTimeMillis(),
                        userMessage = userMessage,
                        technicalDetails = technicalDetails,
                        correctiveAction = correctiveAction,
                    ),
                )
            }
        }
    }

    suspend fun clear() = diagnosticDao.clearAll()

    suspend fun exportReportFile(): File {
        val dir = File(context.filesDir, "diagnostics").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "capture_studio_diag_$stamp.txt")
        val events = diagnosticDao.getRecentSnapshot()
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        val sb = StringBuilder()
        sb.appendLine("Red T-Rex Recorder Diagnostic Report")
        sb.appendLine("Generated: ${df.format(Date())}")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString()}")
        sb.appendLine("Privacy Notice: No screen frames, audio content, or credentials are logged.")
        sb.appendLine("--------------------------------------------------")
        if (events.isEmpty()) {
            sb.appendLine("No diagnostic events recorded.")
        } else {
            events.forEach { ev ->
                sb.appendLine("[${df.format(Date(ev.timestampMs))}] ${ev.severity} ${ev.errorCode} (${ev.subsystem})")
                sb.appendLine("  Message: ${ev.userMessage}")
                if (ev.technicalDetails.isNotBlank()) {
                    sb.appendLine("  Detail:  ${ev.technicalDetails}")
                }
                if (ev.correctiveAction.isNotBlank()) {
                    sb.appendLine("  Action:  ${ev.correctiveAction}")
                }
            }
        }
        file.writeText(sb.toString())
        return file
    }
}
