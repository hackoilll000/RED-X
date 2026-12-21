package com.example.core.storage

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ManifestSegment(
    val segmentId: String,
    val segmentIndex: Int,
    val filePath: String,
    val status: String,
    val startedAtMs: Long,
    val finalizedAtMs: Long? = null,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
)

data class SessionManifest(
    val sessionId: String,
    val title: String,
    val mode: String,
    val status: String,
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val targetWidth: Int,
    val targetHeight: Int,
    val targetFps: Int,
    val codec: String,
    val segments: List<ManifestSegment>,
)

/**
 * Atomic JSON manifest persisted alongside Room so session state and segment order survive
 * sudden process termination or power loss.
 */
class SegmentManifestStore(private val manifestsDir: File) {

    private fun manifestFile(sessionId: String): File {
        manifestsDir.mkdirs()
        return File(manifestsDir, "${sessionId.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.json")
    }

    @Synchronized
    fun write(manifest: SessionManifest) {
        val target = manifestFile(manifest.sessionId)
        val tmp = File(manifestsDir, "${target.name}.tmp")
        val json = JSONObject().apply {
            put("sessionId", manifest.sessionId)
            put("title", manifest.title)
            put("mode", manifest.mode)
            put("status", manifest.status)
            put("startedAtMs", manifest.startedAtMs)
            put("updatedAtMs", manifest.updatedAtMs)
            put("targetWidth", manifest.targetWidth)
            put("targetHeight", manifest.targetHeight)
            put("targetFps", manifest.targetFps)
            put("codec", manifest.codec)
            val arr = JSONArray()
            manifest.segments.forEach { seg ->
                arr.put(
                    JSONObject().apply {
                        put("segmentId", seg.segmentId)
                        put("segmentIndex", seg.segmentIndex)
                        put("filePath", seg.filePath)
                        put("status", seg.status)
                        put("startedAtMs", seg.startedAtMs)
                        if (seg.finalizedAtMs != null) put("finalizedAtMs", seg.finalizedAtMs)
                        put("durationMs", seg.durationMs)
                        put("sizeBytes", seg.sizeBytes)
                    },
                )
            }
            put("segments", arr)
        }
        tmp.writeText(json.toString(2))
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    @Synchronized
    fun read(sessionId: String): SessionManifest? {
        val file = manifestFile(sessionId)
        if (!file.exists()) return null
        return parseFile(file)
    }

    @Synchronized
    fun readAll(): List<SessionManifest> {
        if (!manifestsDir.exists()) return emptyList()
        return manifestsDir.listFiles { f -> f.isFile && f.extension == "json" }
            ?.mapNotNull { parseFile(it) }
            .orEmpty()
    }

    @Synchronized
    fun delete(sessionId: String) {
        manifestFile(sessionId).delete()
    }

    private fun parseFile(file: File): SessionManifest? = runCatching {
        val obj = JSONObject(file.readText())
        val arr = obj.optJSONArray("segments") ?: JSONArray()
        val segments = (0 until arr.length()).map { idx ->
            val s = arr.getJSONObject(idx)
            ManifestSegment(
                segmentId = s.getString("segmentId"),
                segmentIndex = s.getInt("segmentIndex"),
                filePath = s.getString("filePath"),
                status = s.getString("status"),
                startedAtMs = s.getLong("startedAtMs"),
                finalizedAtMs = if (s.has("finalizedAtMs")) s.getLong("finalizedAtMs") else null,
                durationMs = s.optLong("durationMs", 0L),
                sizeBytes = s.optLong("sizeBytes", 0L),
            )
        }
        SessionManifest(
            sessionId = obj.getString("sessionId"),
            title = obj.optString("title", "Untitled Session"),
            mode = obj.optString("mode", "SCREEN"),
            status = obj.optString("status", "ACTIVE"),
            startedAtMs = obj.optLong("startedAtMs", 0L),
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
            targetWidth = obj.optInt("targetWidth", 1920),
            targetHeight = obj.optInt("targetHeight", 1080),
            targetFps = obj.optInt("targetFps", 60),
            codec = obj.optString("codec", "H.264"),
            segments = segments,
        )
    }.getOrNull()
}
