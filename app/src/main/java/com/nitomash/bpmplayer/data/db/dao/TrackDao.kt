package com.nitomash.bpmplayer.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {

    @Query("UPDATE tracks SET relative_path = :path, file_name = :fileName, duplicate_key = :duplicateKey, access_uri = :accessUri WHERE id = :id")
    suspend fun updatePath(id: Long, path: String, fileName: String, duplicateKey: String, accessUri: String)

    @Query("UPDATE tracks SET access_uri = :accessUri WHERE id = :id")
    suspend fun updateAccessUri(id: Long, accessUri: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTracks(tracks: List<TrackEntity>): List<Long>

    @Query("SELECT * FROM tracks WHERE folder_id = :folderId ORDER BY title")
    fun observeByFolder(folderId: Long): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE folder_id = :folderId ORDER BY title")
    suspend fun getByFolder(folderId: Long): List<TrackEntity>

    @Query(
        """
        SELECT t.* FROM tracks AS t
        WHERE t.folder_id = :folderId
          AND NOT EXISTS (
              SELECT 1 FROM tracks AS earlier
              WHERE earlier.folder_id = t.folder_id
                AND earlier.duplicate_key = t.duplicate_key
                AND earlier.relative_path < t.relative_path
          )
        ORDER BY t.title
        """,
    )
    fun observeFirstOccurrencesByFolder(folderId: Long): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT t.* FROM tracks AS t
        WHERE t.folder_id = :folderId
          AND NOT EXISTS (
              SELECT 1 FROM tracks AS earlier
              WHERE earlier.folder_id = t.folder_id
                AND earlier.duplicate_key = t.duplicate_key
                AND earlier.relative_path < t.relative_path
          )
        ORDER BY t.title
        """,
    )
    suspend fun getFirstOccurrencesByFolder(folderId: Long): List<TrackEntity>

    @Query("DELETE FROM tracks WHERE folder_id = :folderId AND relative_path IN (:paths)")
    suspend fun deleteByPathsChunk(folderId: Long, paths: List<String>)

    @Transaction
    suspend fun deleteByPaths(folderId: Long, paths: List<String>) {
        paths.sqlChunks().forEach { deleteByPathsChunk(folderId, it) }
    }

    @Query("SELECT * FROM tracks ORDER BY title")
    fun observeAll(): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT t.* FROM tracks AS t
        WHERE NOT EXISTS (
            SELECT 1 FROM tracks AS earlier
            WHERE earlier.folder_id = t.folder_id
              AND earlier.duplicate_key = t.duplicate_key
              AND earlier.relative_path < t.relative_path
        )
        ORDER BY t.title
        """,
    )
    fun observeFirstOccurrences(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks")
    suspend fun getAll(): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM tracks")
    suspend fun count(): Int

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observeById(id: Long): Flow<TrackEntity?>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getById(id: Long): TrackEntity?

    @Query(
        """
        SELECT t.* FROM tracks AS t
        WHERE t.bpm IS NOT NULL
          AND NOT EXISTS (
              SELECT 1 FROM tracks AS earlier
              WHERE earlier.folder_id = t.folder_id
                AND earlier.duplicate_key = t.duplicate_key
                AND earlier.relative_path < t.relative_path
          )
        """,
    )
    suspend fun getWithBpm(): List<TrackEntity>

    @Query("UPDATE tracks SET bpm = :bpm, bpm_source = :bpmSource WHERE id = :trackId")
    suspend fun updateBpm(trackId: Long, bpm: Double, bpmSource: BpmSource)

    @Query("UPDATE tracks SET duration_ms = :durationMs WHERE id = :trackId AND duration_ms <= 0")
    suspend fun updateDurationIfUnknown(trackId: Long, durationMs: Long)

    @Transaction
    suspend fun updateBpmBatch(updates: List<Pair<Long, Double>>, bpmSource: BpmSource) {
        for ((trackId, bpm) in updates) {
            updateBpm(trackId, bpm, bpmSource)
        }
    }

    @Query("SELECT DISTINCT folder_id FROM tracks WHERE id IN (:trackIds)")
    suspend fun getFolderIdsByIdsChunk(trackIds: List<Long>): List<Long>

    @Transaction
    suspend fun getFolderIdsByIds(trackIds: List<Long>): List<Long> =
        trackIds.sqlChunks().flatMap { getFolderIdsByIdsChunk(it) }.distinct()

    @Update
    suspend fun update(track: TrackEntity)

    @Update
    suspend fun updateAll(tracks: List<TrackEntity>)
}
