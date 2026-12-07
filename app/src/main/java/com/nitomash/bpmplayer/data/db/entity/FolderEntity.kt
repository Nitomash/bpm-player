package com.nitomash.bpmplayer.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "folders",
    indices = [
        Index(value = ["remote_provider_id", "remote_root_id"]),
        Index(value = ["storage_path"]),
    ],
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "root_uri")
    val rootUri: String,
    val kind: FolderKind = FolderKind.LOCAL,
    @ColumnInfo(name = "remote_provider_id")
    val remoteProviderId: String? = null,
    @ColumnInfo(name = "remote_root_id")
    val remoteRootId: String? = null,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "storage_path")
    val storagePath: String = displayName,
    @ColumnInfo(name = "added_at_ms")
    val addedAtMs: Long,
    @ColumnInfo(name = "source_links")
    val sourceLinks: List<String> = emptyList(),
)
