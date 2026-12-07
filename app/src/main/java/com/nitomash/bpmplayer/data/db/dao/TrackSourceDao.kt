package com.nitomash.bpmplayer.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.LocalSourceRole
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackSourceDao {

    @Query(
        """
        SELECT DISTINCT remote.track_id
        FROM track_sources AS remote
        WHERE remote.kind = 'REMOTE_PROVIDER'
          AND remote.availability = 'AVAILABLE'
          AND NOT EXISTS (
              SELECT 1
              FROM track_sources AS local
              WHERE local.track_id = remote.track_id
                AND local.kind = 'LOCAL_SAF'
                AND local.availability = 'AVAILABLE'
                AND local.local_uri IS NOT NULL
                AND local.local_uri != ''
          )
        """,
    )
    fun observeNetworkPlaybackTrackIds(): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(source: TrackSourceEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(source: TrackSourceEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(sources: List<TrackSourceEntity>): List<Long>

    @Query("UPDATE track_sources SET local_role = :role WHERE id IN (:ids) AND kind = 'LOCAL_SAF'")
    suspend fun updateLocalRoleChunk(ids: List<Long>, role: LocalSourceRole)

    @Transaction
    suspend fun attachRemoteAndMarkOffline(sources: List<TrackSourceEntity>, localIds: List<Long>): List<Long> {
        val inserted = insertIgnore(sources)
        localIds.distinct().sqlChunks().forEach { updateLocalRoleChunk(it, LocalSourceRole.OFFLINE_COPY) }
        return inserted
    }

    @Query("SELECT * FROM track_sources WHERE track_id = :trackId")
    suspend fun getByTrackId(trackId: Long): List<TrackSourceEntity>

    @Query("SELECT COUNT(*) FROM track_sources WHERE local_uri = :uri AND id != :sourceId")
    suspend fun countOtherLocalReferences(uri: String, sourceId: Long): Int

    @Query("SELECT * FROM track_sources WHERE track_id IN (:trackIds)")
    suspend fun getByTrackIdsChunk(trackIds: List<Long>): List<TrackSourceEntity>

    @Transaction
    suspend fun getByTrackIds(trackIds: List<Long>): List<TrackSourceEntity> =
        trackIds.distinct().sqlChunks().flatMap { getByTrackIdsChunk(it) }

    @Query("DELETE FROM track_sources WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE track_sources SET availability = :availability WHERE id = :sourceId")
    suspend fun updateAvailability(sourceId: Long, availability: TrackSourceAvailability)

    @Query(
        "SELECT * FROM track_sources WHERE track_id = :trackId AND kind = :kind AND local_uri = :localUri LIMIT 1",
    )
    suspend fun getByTrackAndLocalUri(
        trackId: Long,
        kind: com.nitomash.bpmplayer.data.db.entity.TrackSourceKind,
        localUri: String,
    ): TrackSourceEntity?

    @Query(
        "SELECT * FROM track_sources WHERE track_id IN (:trackIds) " +
            "AND kind = :kind AND local_uri IS NOT NULL",
    )
    suspend fun getLocalByTrackIdsChunk(
        trackIds: List<Long>,
        kind: com.nitomash.bpmplayer.data.db.entity.TrackSourceKind,
    ): List<TrackSourceEntity>

    @Transaction
    suspend fun getLocalByTrackIds(trackIds: List<Long>): List<TrackSourceEntity> =
        trackIds.distinct().sqlChunks().flatMap {
            getLocalByTrackIdsChunk(it, com.nitomash.bpmplayer.data.db.entity.TrackSourceKind.LOCAL_SAF)
        }
}
