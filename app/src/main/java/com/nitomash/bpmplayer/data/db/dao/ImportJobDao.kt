package com.nitomash.bpmplayer.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.nitomash.bpmplayer.data.db.entity.ImportJobEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ImportJobDao {

    @Query("SELECT * FROM import_jobs WHERE id = :id")
    suspend fun get(id: String): ImportJobEntity?

    @Query("SELECT * FROM import_jobs AS job WHERE operation_id = :operationId AND rowid = " +
        "(SELECT MAX(rowid) FROM import_jobs AS candidate WHERE candidate.operation_id = job.operation_id " +
        "AND candidate.source_index = job.source_index) ORDER BY source_index")
    suspend fun chain(operationId: String): List<ImportJobEntity>

    @Query("SELECT * FROM import_jobs WHERE id = :id")
    fun observe(id: String): Flow<ImportJobEntity?>

    @Query("SELECT * FROM import_jobs ORDER BY created_at_ms DESC LIMIT 1")
    suspend fun latest(): ImportJobEntity?

    @Query(
        "SELECT * FROM import_jobs WHERE status IN ('QUEUED', 'PLANNING', 'DOWNLOADING', 'INDEXING', 'CANCELLING') " +
            "ORDER BY created_at_ms DESC LIMIT 1",
    )
    suspend fun active(): ImportJobEntity?

    @Query(
        "UPDATE import_jobs SET status = 'CANCELLING', updated_at_ms = :updatedAtMs " +
            "WHERE chain_id = :chainId AND status IN ('QUEUED', 'PLANNING', 'DOWNLOADING', 'INDEXING')",
    )
    suspend fun requestCancellation(chainId: String, updatedAtMs: Long)

    @Query(
        "UPDATE import_jobs SET status = 'CANCELLED', updated_at_ms = :updatedAtMs " +
            "WHERE chain_id = :chainId AND status IN ('QUEUED', 'PLANNING', 'DOWNLOADING', 'INDEXING', 'CANCELLING')",
    )
    suspend fun cancelActiveChain(chainId: String, updatedAtMs: Long)

    @Query(
        "UPDATE import_jobs SET status = :status, error_message = :message, updated_at_ms = :updatedAtMs " +
            "WHERE chain_id = :chainId AND status IN ('QUEUED', 'PLANNING', 'DOWNLOADING', 'INDEXING')",
    )
    suspend fun finishActiveChain(chainId: String, status: String, message: String?, updatedAtMs: Long)

    @Upsert
    suspend fun upsert(entity: ImportJobEntity)
}
