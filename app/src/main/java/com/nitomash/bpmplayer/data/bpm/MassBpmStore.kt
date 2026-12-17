package com.nitomash.bpmplayer.data.bpm

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "mass_bpm_session")
data class MassBpmSession(
    @PrimaryKey val id: String,
    val allTracks: Boolean,
    val folderIds: String,
    val state: String,
)

@Entity(tableName = "mass_bpm_items", primaryKeys = ["sessionId", "trackId"], indices = [Index("sessionId")])
data class MassBpmItem(
    val sessionId: String,
    val trackId: Long,
    val originalBpm: Double?,
    val originalSource: BpmSource?,
    val bpm: Double? = null,
    val source: BpmSource? = null,
    val state: String = "waiting",
    val edited: Boolean = false,
)

@Entity(tableName = "mass_bpm_originals", primaryKeys = ["sessionId", "selectedId", "trackId"], indices = [Index("sessionId")])
data class MassBpmOriginal(
    val sessionId: String,
    val selectedId: Long,
    val trackId: Long,
    val bpm: Double?,
    val source: BpmSource?,
)

@Entity(tableName = "sidecar_pending")
data class PendingSidecar(@PrimaryKey val folderId: Long, val revision: Long)

@Dao
interface MassBpmDao {
    @Query("SELECT * FROM mass_bpm_session LIMIT 1")
    suspend fun current(): MassBpmSession?

    @Query("SELECT * FROM mass_bpm_session LIMIT 1")
    fun observeSession(): Flow<MassBpmSession?>

    @Query("SELECT * FROM mass_bpm_items WHERE sessionId = :sessionId ORDER BY trackId")
    suspend fun items(sessionId: String): List<MassBpmItem>

    @Query("SELECT * FROM mass_bpm_items WHERE sessionId = :sessionId ORDER BY trackId")
    fun observeItems(sessionId: String): Flow<List<MassBpmItem>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSession(session: MassBpmSession)

    @Insert
    suspend fun insertItems(items: List<MassBpmItem>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOriginals(items: List<MassBpmOriginal>)

    @Query("SELECT * FROM mass_bpm_originals WHERE sessionId = :id")
    suspend fun originals(id: String): List<MassBpmOriginal>

    @Query("DELETE FROM mass_bpm_originals WHERE sessionId = :id AND trackId = :trackId")
    suspend fun deleteOriginalTrack(id: String, trackId: Long)

    @Query("DELETE FROM mass_bpm_originals WHERE sessionId = :id AND selectedId = :selectedId")
    suspend fun deleteOriginalSelection(id: String, selectedId: Long)

    @Query("DELETE FROM mass_bpm_originals WHERE sessionId = :id")
    suspend fun deleteOriginals(id: String)

    @Query("UPDATE mass_bpm_session SET state = :state WHERE id = :id")
    suspend fun setState(id: String, state: String): Int

    @Query("UPDATE mass_bpm_session SET state = :state WHERE id = :id AND state = :expected")
    suspend fun transition(id: String, expected: String, state: String): Int

    @Query("UPDATE mass_bpm_items SET state = :state WHERE sessionId = :id AND trackId = :trackId")
    suspend fun setItemState(id: String, trackId: Long, state: String)

    @Query("UPDATE mass_bpm_items SET bpm = CASE WHEN edited = 0 THEN :bpm ELSE bpm END, source = CASE WHEN edited = 0 THEN :source ELSE source END, state = :state WHERE sessionId = :id AND trackId = :trackId AND EXISTS (SELECT 1 FROM mass_bpm_session WHERE id = :id AND state = 'running')")
    suspend fun setResult(id: String, trackId: Long, bpm: Double?, source: BpmSource?, state: String)

    @Query("UPDATE mass_bpm_items SET bpm = :bpm, source = :source, edited = 1 WHERE sessionId = :id AND trackId = :trackId")
    suspend fun edit(id: String, trackId: Long, bpm: Double, source: BpmSource)

    @Query("UPDATE mass_bpm_items SET originalBpm = :bpm, originalSource = :source WHERE sessionId = :id AND trackId = :trackId")
    suspend fun updateOriginal(id: String, trackId: Long, bpm: Double?, source: BpmSource?)

    @Query("DELETE FROM mass_bpm_items WHERE sessionId = :id AND trackId = :trackId")
    suspend fun deleteItem(id: String, trackId: Long)

    @Query("DELETE FROM mass_bpm_items WHERE sessionId = :id")
    suspend fun deleteItems(id: String)

    @Query("DELETE FROM mass_bpm_session WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSidecar(item: PendingSidecar): Long

    @Query("UPDATE sidecar_pending SET revision = revision + 1 WHERE folderId = :folderId")
    suspend fun bumpSidecar(folderId: Long)

    @androidx.room.Transaction
    suspend fun enqueueSidecar(folderId: Long) {
        if (insertSidecar(PendingSidecar(folderId, 1)) == -1L) bumpSidecar(folderId)
    }

    @Query("SELECT * FROM sidecar_pending")
    suspend fun pendingSidecars(): List<PendingSidecar>

    @Query("SELECT * FROM sidecar_pending")
    fun observePendingSidecars(): Flow<List<PendingSidecar>>

    @Query("DELETE FROM sidecar_pending WHERE folderId = :folderId AND revision = :revision")
    suspend fun finishSidecar(folderId: Long, revision: Long)
}
