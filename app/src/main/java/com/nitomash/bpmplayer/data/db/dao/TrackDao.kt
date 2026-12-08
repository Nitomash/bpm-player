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

private const val VISIBLE_TRACKS = """
    SELECT t.id, t.folder_id, t.access_uri, t.relative_path, t.file_name, t.title,
           t.artist, t.album, t.duration_ms, COALESCE(t.bpm, fallback.bpm) AS bpm,
           CASE WHEN t.bpm IS NOT NULL THEN t.bpm_source ELSE fallback.bpm_source END AS bpm_source,
           t.added_at_ms, t.duplicate_key
    FROM tracks AS t
    LEFT JOIN tracks AS fallback ON fallback.id = (
        SELECT candidate.id FROM tracks AS candidate
        WHERE candidate.folder_id = t.folder_id AND candidate.duplicate_key = t.duplicate_key
          AND candidate.bpm IS NOT NULL
          AND (t.duration_ms <= 0 OR candidate.duration_ms <= 0 OR ABS(t.duration_ms - candidate.duration_ms) <= 2000)
        ORDER BY candidate.relative_path LIMIT 1
    )
    WHERE NOT EXISTS (
        SELECT 1 FROM tracks AS earlier
        WHERE earlier.folder_id = t.folder_id AND earlier.duplicate_key = t.duplicate_key
          AND earlier.relative_path < t.relative_path
    )
"""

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

    @Query(VISIBLE_TRACKS + " AND t.folder_id = :folderId ORDER BY t.title")
    fun observeFirstOccurrencesByFolder(folderId: Long): Flow<List<TrackEntity>>

    @Query(VISIBLE_TRACKS + " AND t.folder_id = :folderId ORDER BY t.title")
    suspend fun getFirstOccurrencesByFolder(folderId: Long): List<TrackEntity>

    @Query("DELETE FROM tracks WHERE folder_id = :folderId AND relative_path IN (:paths)")
    suspend fun deleteByPathsChunk(folderId: Long, paths: List<String>)

    @Transaction
    suspend fun deleteByPaths(folderId: Long, paths: List<String>) {
        paths.sqlChunks().forEach { deleteByPathsChunk(folderId, it) }
    }

    @Query("SELECT * FROM tracks ORDER BY title")
    fun observeAll(): Flow<List<TrackEntity>>

    @Query(VISIBLE_TRACKS + " ORDER BY t.title")
    fun observeFirstOccurrences(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks")
    suspend fun getAll(): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM tracks")
    suspend fun count(): Int

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observeById(id: Long): Flow<TrackEntity?>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getById(id: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun getByIdsChunk(ids: List<Long>): List<TrackEntity>

    suspend fun getByIds(ids: List<Long>): List<TrackEntity> =
        ids.distinct().sqlChunks().flatMap { getByIdsChunk(it) }

    @Query("SELECT * FROM tracks WHERE folder_id = :folderId AND duplicate_key = :key")
    suspend fun getByDuplicateKey(folderId: Long, key: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE folder_id = :folderId AND duplicate_key IN (:keys)")
    suspend fun getByDuplicateKeysChunk(folderId: Long, keys: List<String>): List<TrackEntity>

    suspend fun getByDuplicateKeys(folderId: Long, keys: List<String>): List<TrackEntity> =
        keys.distinct().sqlChunks().flatMap { getByDuplicateKeysChunk(folderId, it) }

    @Query(VISIBLE_TRACKS + " AND COALESCE(t.bpm, fallback.bpm) IS NOT NULL")
    suspend fun getWithBpm(): List<TrackEntity>

    @Query("UPDATE tracks SET bpm = :bpm, bpm_source = :bpmSource WHERE id = :trackId")
    suspend fun updateBpm(trackId: Long, bpm: Double, bpmSource: BpmSource)

    @Query("UPDATE tracks SET bpm = :bpm, bpm_source = :bpmSource WHERE id = :trackId AND bpm IS NULL")
    suspend fun fillBpmIfUnknown(trackId: Long, bpm: Double, bpmSource: BpmSource?)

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
