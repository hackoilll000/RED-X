package com.example.core.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "media_items")
data class MediaItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val title: String,
    val filePath: String,
    val thumbnailPath: String? = null,
    val mimeType: String = "video/mp4",
    val captureMode: String = "SCREEN", // SCREEN, CAMERA, AUDIO, EXPORT, SCREENSHOT
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f,
    val bitrateBps: Long = 0L,
    val sizeBytes: Long = 0L,
    val hasAudio: Boolean = false,
    val codec: String = "H.264",
    val folderName: String = "Default",
    val isFavorite: Boolean = false,
    val isPrivate: Boolean = true,
    val isValidated: Boolean = false,
    val exportedUri: String? = null,
    val segmentCount: Int = 1,
    val createdAtMs: Long = System.currentTimeMillis(),
    val hashSignature: String = "",
)

@Entity(tableName = "recording_sessions")
data class RecordingSessionEntity(
    @PrimaryKey val sessionId: String,
    val title: String,
    val mode: String, // SCREEN, CAMERA, AUDIO
    val status: String, // ACTIVE, COMPLETED, INTERRUPTED, RECOVERED, FAILED
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val completedAtMs: Long? = null,
    val targetWidth: Int,
    val targetHeight: Int,
    val targetFps: Int,
    val targetBitrateBps: Int,
    val codec: String,
    val audioSource: String,
    val encoderName: String,
    val failureReason: String? = null,
    val segmentDurationSec: Int = 300,
)

@Entity(tableName = "recording_segments")
data class RecordingSegmentEntity(
    @PrimaryKey val segmentId: String,
    val sessionId: String,
    val segmentIndex: Int,
    val filePath: String,
    val status: String, // RECORDING, FINALIZED, CORRUPT, MISSING, RECOVERED
    val startedAtMs: Long,
    val finalizedAtMs: Long? = null,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val hasVideoTrack: Boolean = false,
    val hasAudioTrack: Boolean = false,
)

@Entity(tableName = "media_collections")
data class MediaCollectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "diagnostic_events")
data class DiagnosticEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val errorCode: String,
    val severity: String, // INFO, WARNING, ERROR
    val subsystem: String, // ENCODER, PROJECTION, AUDIO, STORAGE, CAMERA, RECOVERY, THERMAL, EDITOR
    val timestampMs: Long = System.currentTimeMillis(),
    val userMessage: String,
    val technicalDetails: String,
    val correctiveAction: String,
)

@Dao
interface MediaDao {
    @Query("SELECT * FROM media_items ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE id = :id")
    suspend fun getById(id: Long): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE filePath = :path LIMIT 1")
    suspend fun getByPath(path: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE isFavorite = 1 ORDER BY createdAtMs DESC")
    fun observeFavorites(): Flow<List<MediaItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: MediaItemEntity): Long

    @Update
    suspend fun update(item: MediaItemEntity)

    @Query("UPDATE media_items SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    @Query("UPDATE media_items SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE media_items SET folderName = :folder WHERE id = :id")
    suspend fun moveToFolder(id: Long, folder: String)

    @Query("UPDATE media_items SET exportedUri = :uri WHERE id = :id")
    suspend fun markExported(id: Long, uri: String)

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM media_items")
    suspend fun getAllSnapshot(): List<MediaItemEntity>
}

@Dao
interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: RecordingSessionEntity)

    @Query("SELECT * FROM recording_sessions WHERE sessionId = :sessionId")
    suspend fun getSession(sessionId: String): RecordingSessionEntity?

    @Query("SELECT * FROM recording_sessions WHERE status IN ('ACTIVE', 'INTERRUPTED') ORDER BY startedAtMs DESC")
    suspend fun getUnfinishedSessions(): List<RecordingSessionEntity>

    @Query("SELECT * FROM recording_sessions ORDER BY startedAtMs DESC LIMIT 50")
    fun observeRecentSessions(): Flow<List<RecordingSessionEntity>>

    @Query("UPDATE recording_sessions SET status = :status, updatedAtMs = :updatedAtMs, failureReason = :reason WHERE sessionId = :sessionId")
    suspend fun updateStatus(sessionId: String, status: String, updatedAtMs: Long, reason: String?)

    @Query("UPDATE recording_sessions SET status = 'COMPLETED', updatedAtMs = :completedAt, completedAtMs = :completedAt WHERE sessionId = :sessionId")
    suspend fun markCompleted(sessionId: String, completedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSegment(segment: RecordingSegmentEntity)

    @Query("SELECT * FROM recording_segments WHERE sessionId = :sessionId ORDER BY segmentIndex ASC")
    suspend fun getSegmentsForSession(sessionId: String): List<RecordingSegmentEntity>

    @Query("SELECT * FROM recording_segments WHERE status = 'FINALIZED' ORDER BY startedAtMs DESC")
    suspend fun getAllFinalizedSegments(): List<RecordingSegmentEntity>

    @Query("UPDATE recording_segments SET status = :status WHERE segmentId = :segmentId")
    suspend fun updateSegmentStatus(segmentId: String, status: String)
}

@Dao
interface CollectionDao {
    @Query("SELECT * FROM media_collections ORDER BY name ASC")
    fun observeCollections(): Flow<List<MediaCollectionEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCollection(collection: MediaCollectionEntity)

    @Query("DELETE FROM media_collections WHERE id = :id")
    suspend fun deleteCollection(id: Long)
}

@Dao
interface DiagnosticDao {
    @Query("SELECT * FROM diagnostic_events ORDER BY timestampMs DESC LIMIT 200")
    fun observeEvents(): Flow<List<DiagnosticEventEntity>>

    @Query("SELECT * FROM diagnostic_events ORDER BY timestampMs DESC LIMIT 200")
    suspend fun getRecentSnapshot(): List<DiagnosticEventEntity>

    @Insert
    suspend fun insert(event: DiagnosticEventEntity)

    @Query("DELETE FROM diagnostic_events")
    suspend fun clearAll()
}

@Database(
    entities = [
        MediaItemEntity::class,
        RecordingSessionEntity::class,
        RecordingSegmentEntity::class,
        MediaCollectionEntity::class,
        DiagnosticEventEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class CaptureStudioDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
    abstract fun sessionDao(): SessionDao
    abstract fun collectionDao(): CollectionDao
    abstract fun diagnosticDao(): DiagnosticDao
}
