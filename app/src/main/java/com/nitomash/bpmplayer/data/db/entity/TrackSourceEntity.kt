package com.nitomash.bpmplayer.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "track_sources",
    indices = [
        Index(value = ["track_id"]),
        Index(value = ["provider_id", "remote_id"]),
        Index(value = ["kind", "availability"]),
        Index(value = ["track_id", "kind", "local_uri"], unique = true),
        Index(value = ["track_id", "kind", "provider_id", "remote_id"], unique = true),
    ],
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["track_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TrackSourceEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "track_id")
    val trackId: Long,
    val kind: TrackSourceKind,
    @ColumnInfo(name = "provider_id")
    val providerId: String? = null,
    @ColumnInfo(name = "remote_id")
    val remoteId: String? = null,
    @ColumnInfo(name = "local_uri")
    val localUri: String? = null,
    @ColumnInfo(name = "local_role")
    val localRole: LocalSourceRole? = null,
    @ColumnInfo(name = "file_name")
    val fileName: String,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long? = null,
    @ColumnInfo(name = "modified_at_ms")
    val modifiedAtMs: Long? = null,
    val availability: TrackSourceAvailability = TrackSourceAvailability.UNKNOWN,
)
