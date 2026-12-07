package com.nitomash.bpmplayer.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(folder: FolderEntity): Long

    @Query(
        "UPDATE folders SET root_uri = :rootUri, storage_path = :storagePath, display_name = :displayName WHERE id = :id",
    )
    suspend fun updateLocation(
        id: Long,
        rootUri: String,
        storagePath: String,
        displayName: String,
    )

    @Query("UPDATE folders SET source_links = :links WHERE id = :id")
    suspend fun updateSourceLinks(id: Long, links: List<String>)

    @Query(
        "UPDATE folders SET kind = :kind, remote_provider_id = :providerId, remote_root_id = :remoteRootId WHERE id = :id",
    )
    suspend fun updateRemoteSource(
        id: Long,
        kind: com.nitomash.bpmplayer.data.db.entity.FolderKind,
        providerId: String,
        remoteRootId: String,
    )

    @Query("SELECT * FROM folders WHERE root_uri = :rootUri LIMIT 1")
    suspend fun getByRootUri(rootUri: String): FolderEntity?

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun getById(id: Long): FolderEntity?

    @Query("SELECT * FROM folders ORDER BY display_name")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders")
    suspend fun getAll(): List<FolderEntity>

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)
}
