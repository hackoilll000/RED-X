package com.example.core.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import com.example.core.data.MediaItemEntity
import com.example.core.model.StorageStats
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StorageManager(private val context: Context) {

    // Durable app-private storage (NEVER cacheDir!)
    val recordingsDir: File
        get() = File(context.filesDir, "recordings").apply { mkdirs() }

    val screenshotsDir: File
        get() = File(context.filesDir, "screenshots").apply { mkdirs() }

    val exportsDir: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    val tempDir: File
        get() = File(context.filesDir, "temp_work").apply { mkdirs() }

    val manifestsDir: File
        get() = File(context.filesDir, "manifests").apply { mkdirs() }

    fun getAvailableBytes(): Long = runCatching {
        val stat = StatFs(recordingsDir.absolutePath)
        stat.availableBlocksLong * stat.blockSizeLong
    }.getOrDefault(0L)

    fun getTotalBytes(): Long = runCatching {
        val stat = StatFs(recordingsDir.absolutePath)
        stat.blockCountLong * stat.blockSizeLong
    }.getOrDefault(0L)

    /**
     * Computes estimated remaining recording time in seconds based on total video+audio bitrate
     * and keeping the safety reserve untouched.
     */
    fun estimateRemainingSeconds(
        availableBytes: Long,
        minFreeSpaceMb: Int,
        videoBitrateBps: Int,
        audioBitrateBps: Int,
    ): Long {
        val reserveBytes = minFreeSpaceMb.coerceAtLeast(64).toLong() * 1_048_576L
        val usableBytes = (availableBytes - reserveBytes).coerceAtLeast(0L)
        val totalBps = (videoBitrateBps.toLong() + audioBitrateBps.toLong()).coerceAtLeast(100_000L)
        val bytesPerSecond = totalBps / 8L
        return if (bytesPerSecond <= 0L) 0L else usableBytes / bytesPerSecond
    }

    fun estimateFileSizeBytes(
        durationSeconds: Long,
        videoBitrateBps: Int,
        audioBitrateBps: Int,
    ): Long {
        val totalBps = (videoBitrateBps.toLong() + audioBitrateBps.toLong()).coerceAtLeast(0L)
        return ((totalBps / 8L) * durationSeconds.coerceAtLeast(0L) * 1.03).toLong() // +3% MP4 container overhead
    }

    fun hasSufficientSpace(minFreeSpaceMb: Int): Boolean {
        val requiredBytes = minFreeSpaceMb.coerceAtLeast(64).toLong() * 1_048_576L
        return getAvailableBytes() > requiredBytes
    }

    fun buildRecordingName(template: String, prefixFallback: String = "CS"): String {
        val now = Date()
        val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(now)
        val time = SimpleDateFormat("HHmmss", Locale.US).format(now)
        val raw = template
            .ifBlank { "${prefixFallback}_{date}_{time}" }
            .replace("{date}", date)
            .replace("{time}", time)
        return sanitizeFileName(raw)
    }

    fun sanitizeFileName(name: String): String {
        return name.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(64)
            .ifBlank { "recording_${System.currentTimeMillis()}" }
    }

    fun createSegmentFile(sessionId: String, segmentIndex: Int): File {
        val sessionFolder = File(recordingsDir, sanitizeFileName(sessionId)).apply { mkdirs() }
        val idx = segmentIndex.toString().padStart(3, '0')
        return File(sessionFolder, "seg_$idx.mp4")
    }

    fun createExportFile(baseName: String, extension: String = "mp4"): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(exportsDir, "${sanitizeFileName(baseName)}_$stamp.$extension")
    }

    fun createScreenshotFile(baseName: String = "shot"): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return File(screenshotsDir, "${sanitizeFileName(baseName)}_$stamp.png")
    }

    fun computeDirectorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun computeStats(knownDbPaths: Set<String>, allMedia: List<MediaItemEntity>): StorageStats {
        val orphanFiles = scanOrphanFiles(knownDbPaths)
        val dupGroups = findDuplicateGroups(allMedia)
        return StorageStats(
            totalBytes = getTotalBytes(),
            freeBytes = getAvailableBytes(),
            appPrivateRecordingsBytes = computeDirectorySize(recordingsDir),
            screenshotsBytes = computeDirectorySize(screenshotsDir),
            exportsBytes = computeDirectorySize(exportsDir),
            tempBytes = computeDirectorySize(tempDir),
            recordingCount = allMedia.size,
            orphanFilesCount = orphanFiles.size,
            orphanFilesBytes = orphanFiles.sumOf { it.length() },
            duplicateGroupsCount = dupGroups.size,
        )
    }

    fun scanOrphanFiles(knownDbPaths: Set<String>): List<File> {
        val normalizedKnown = knownDbPaths.map { File(it).absolutePath }.toSet()
        return listOf(recordingsDir, exportsDir, screenshotsDir)
            .flatMap { root ->
                root.walkTopDown().filter { f ->
                    f.isFile &&
                        (f.extension.equals("mp4", true) ||
                            f.extension.equals("m4a", true) ||
                            f.extension.equals("png", true)) &&
                        f.absolutePath !in normalizedKnown
                }.toList()
            }
    }

    fun findDuplicateGroups(allMedia: List<MediaItemEntity>): List<List<MediaItemEntity>> {
        return allMedia
            .filter { it.sizeBytes > 0L && it.durationMs > 0L }
            .groupBy { "${it.sizeBytes}_${it.durationMs / 1000L}" }
            .values
            .filter { it.size > 1 }
    }

    fun cleanTempDirectory(): Int {
        var deleted = 0
        tempDir.listFiles()?.forEach { file ->
            if (file.deleteRecursively()) deleted++
        }
        return deleted
    }

    /**
     * Safely exports an app-private recording or image into public MediaStore using Scoped Storage.
     * Original private file is NEVER deleted or modified.
     */
    fun exportToPublicMediaStore(sourceFile: File, displayTitle: String, mimeType: String): Uri? {
        if (!sourceFile.exists() || sourceFile.length() == 0L) return null
        val resolver = context.contentResolver
        val isVideo = mimeType.startsWith("video/")
        val isAudio = mimeType.startsWith("audio/")

        val collection = when {
            isVideo -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
            isAudio -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
        }

        val extension = sourceFile.extension.ifBlank {
            when {
                isVideo -> "mp4"
                isAudio -> "m4a"
                else -> "png"
            }
        }
        val cleanName = "${sanitizeFileName(displayTitle)}.$extension"
        val relativePath = when {
            isVideo -> "${Environment.DIRECTORY_MOVIES}/CaptureStudio"
            isAudio -> "${Environment.DIRECTORY_MUSIC}/CaptureStudio"
            else -> "${Environment.DIRECTORY_PICTURES}/CaptureStudio"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(collection, values) ?: return null
        return runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: error("Cannot open MediaStore output stream")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            uri
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    fun deleteFileSafely(filePath: String): Boolean {
        val target = File(filePath).canonicalFile
        val allowedRoots = listOf(
            recordingsDir.canonicalPath,
            screenshotsDir.canonicalPath,
            exportsDir.canonicalPath,
            tempDir.canonicalPath,
        )
        if (allowedRoots.none { target.path.startsWith(it) }) return false
        return if (target.exists()) target.delete() else true
    }
}
