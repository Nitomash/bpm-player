package com.nitomash.bpmplayer.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nitomash.bpmplayer.data.db.dao.FolderDao
import com.nitomash.bpmplayer.data.db.dao.ImportJobDao
import com.nitomash.bpmplayer.data.db.dao.PlaylistDao
import com.nitomash.bpmplayer.data.db.dao.TagDao
import com.nitomash.bpmplayer.data.db.dao.TrackDao
import com.nitomash.bpmplayer.data.db.dao.TrackSourceDao
import com.nitomash.bpmplayer.data.db.dao.TrackTagDao
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.ConditionEntity
import com.nitomash.bpmplayer.data.db.entity.ConditionTagEntity
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.db.entity.ImportJobEntity
import com.nitomash.bpmplayer.data.db.entity.PlaylistEntity
import com.nitomash.bpmplayer.data.db.entity.PlaylistOrderEntity
import com.nitomash.bpmplayer.data.db.entity.PlaylistTrackEntity
import com.nitomash.bpmplayer.data.db.entity.TagEntity
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackTagEntity
import com.nitomash.bpmplayer.data.bpm.MassBpmDao
import com.nitomash.bpmplayer.data.bpm.MassBpmSession
import com.nitomash.bpmplayer.data.bpm.MassBpmItem
import com.nitomash.bpmplayer.data.bpm.PendingSidecar
import com.nitomash.bpmplayer.data.bpm.MassBpmOriginal

@Database(
    entities = [
        FolderEntity::class,
        TrackEntity::class,
        TagEntity::class,
        TrackTagEntity::class,
        ConditionEntity::class,
        ConditionTagEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        PlaylistOrderEntity::class,
        ImportJobEntity::class,
        TrackSourceEntity::class,
        MassBpmSession::class,
        MassBpmItem::class,
        PendingSidecar::class,
        MassBpmOriginal::class,
    ],
    version = 26,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class BpmDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun trackDao(): TrackDao
    abstract fun trackSourceDao(): TrackSourceDao
    abstract fun tagDao(): TagDao
    abstract fun trackTagDao(): TrackTagDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun importJobDao(): ImportJobDao
    abstract fun massBpmDao(): MassBpmDao

    companion object {
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS mass_bpm_session (id TEXT NOT NULL PRIMARY KEY, allTracks INTEGER NOT NULL, folderIds TEXT NOT NULL, state TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS mass_bpm_items (sessionId TEXT NOT NULL, trackId INTEGER NOT NULL, originalBpm REAL, originalSource INTEGER, bpm REAL, source INTEGER, state TEXT NOT NULL, edited INTEGER NOT NULL, PRIMARY KEY(sessionId, trackId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mass_bpm_items_sessionId ON mass_bpm_items(sessionId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS sidecar_pending (folderId INTEGER NOT NULL PRIMARY KEY, revision INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS mass_bpm_originals (sessionId TEXT NOT NULL, selectedId INTEGER NOT NULL, trackId INTEGER NOT NULL, bpm REAL, source INTEGER, PRIMARY KEY(sessionId, selectedId, trackId))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mass_bpm_originals_sessionId ON mass_bpm_originals(sessionId)")
            }
        }
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN has_audio INTEGER")
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN has_bpmmeta INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN added_tracks INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE folders SET display_name = storage_path WHERE storage_path != ''")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN bpm_source INTEGER")
                db.execSQL("UPDATE tracks SET bpm_source = ${BpmSource.TAP.value} WHERE bpm IS NOT NULL")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE playlists ADD COLUMN track_sort_mode INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "ALTER TABLE playlist_tracks ADD COLUMN added_at_ms INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL(
                    "UPDATE playlist_tracks SET added_at_ms = COALESCE(" +
                        "(SELECT p.created_at_ms FROM playlists p WHERE p.id = playlist_tracks.playlist_id), 0)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS playlist_order (" +
                        "playlist_id INTEGER NOT NULL, " +
                        "position INTEGER NOT NULL, " +
                        "PRIMARY KEY(playlist_id), " +
                        "FOREIGN KEY(playlist_id) REFERENCES playlists(id) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO playlist_order (playlist_id, position) " +
                        "SELECT p.id, (SELECT COUNT(*) FROM playlists p2 " +
                        "WHERE p2.created_at_ms > p.created_at_ms " +
                        "OR (p2.created_at_ms = p.created_at_ms AND p2.id > p.id)) " +
                        "FROM playlists p",
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS import_jobs (" +
                        "id TEXT NOT NULL PRIMARY KEY, " +
                        "source_link TEXT, " +
                        "provider_id TEXT, " +
                        "target_folder_name TEXT, " +
                        "destination_uri TEXT, " +
                        "folder_id INTEGER NOT NULL, " +
                        "status TEXT NOT NULL, " +
                        "source_name TEXT, " +
                        "current_path TEXT, " +
                        "created_at_ms INTEGER NOT NULL, " +
                        "updated_at_ms INTEGER NOT NULL, " +
                        "downloaded_files INTEGER NOT NULL, " +
                        "skipped_files INTEGER NOT NULL, " +
                        "downloaded_bytes INTEGER NOT NULL, " +
                        "total_files INTEGER NOT NULL, " +
                        "total_bytes INTEGER, " +
                        "error_message TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_import_jobs_status ON import_jobs(status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_import_jobs_created_at_ms ON import_jobs(created_at_ms)")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE import_jobs ADD COLUMN up_to_date_files INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE folders ADD COLUMN source_links TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN duplicate_key TEXT NOT NULL DEFAULT ''")
                db.query("SELECT id, file_name FROM tracks").use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow("id")
                    val nameIndex = cursor.getColumnIndexOrThrow("file_name")
                    db.compileStatement("UPDATE tracks SET duplicate_key = ? WHERE id = ?").use { statement ->
                        while (cursor.moveToNext()) {
                            statement.bindString(1, trackDuplicateKey(cursor.getString(nameIndex)))
                            statement.bindLong(2, cursor.getLong(idIndex))
                            statement.executeUpdateDelete()
                            statement.clearBindings()
                        }
                    }
                }
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tracks_folder_id_duplicate_key_relative_path` " +
                        "ON `tracks` (`folder_id`, `duplicate_key`, `relative_path`)",
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE import_jobs ADD COLUMN duplicate_name_files INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE import_jobs_new (" +
                        "id TEXT NOT NULL PRIMARY KEY, " +
                        "source_link TEXT, " +
                        "provider_id TEXT, " +
                        "target_folder_name TEXT, " +
                        "destination_uri TEXT, " +
                        "folder_id INTEGER NOT NULL, " +
                        "status TEXT NOT NULL, " +
                        "source_name TEXT, " +
                        "current_path TEXT, " +
                        "created_at_ms INTEGER NOT NULL, " +
                        "updated_at_ms INTEGER NOT NULL, " +
                        "downloaded_files INTEGER NOT NULL, " +
                        "skipped_files INTEGER NOT NULL, " +
                        "up_to_date_files INTEGER NOT NULL, " +
                        "downloaded_bytes INTEGER NOT NULL, " +
                        "total_files INTEGER NOT NULL, " +
                        "total_bytes INTEGER, " +
                        "error_message TEXT)",
                )
                db.execSQL(
                    "INSERT INTO import_jobs_new (" +
                        "id, source_link, provider_id, target_folder_name, destination_uri, folder_id, " +
                        "status, source_name, current_path, created_at_ms, updated_at_ms, downloaded_files, " +
                        "skipped_files, up_to_date_files, downloaded_bytes, total_files, total_bytes, error_message) " +
                        "SELECT id, source_link, provider_id, target_folder_name, destination_uri, folder_id, " +
                        "status, source_name, current_path, created_at_ms, updated_at_ms, downloaded_files, " +
                        "skipped_files, up_to_date_files, downloaded_bytes, total_files, total_bytes, error_message " +
                        "FROM import_jobs",
                )
                db.execSQL("DROP TABLE import_jobs")
                db.execSQL("ALTER TABLE import_jobs_new RENAME TO import_jobs")
                db.execSQL("CREATE INDEX index_import_jobs_status ON import_jobs(status)")
                db.execSQL("CREATE INDEX index_import_jobs_created_at_ms ON import_jobs(created_at_ms)")
                db.query("SELECT id, file_name FROM tracks").use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow("id")
                    val nameIndex = cursor.getColumnIndexOrThrow("file_name")
                    db.compileStatement("UPDATE tracks SET duplicate_key = ? WHERE id = ?").use { statement ->
                        while (cursor.moveToNext()) {
                            statement.bindString(1, trackDuplicateKey(cursor.getString(nameIndex)))
                            statement.bindLong(2, cursor.getLong(idIndex))
                            statement.executeUpdateDelete()
                            statement.clearBindings()
                        }
                    }
                }
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS track_sources (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "track_id INTEGER NOT NULL, " +
                        "kind TEXT NOT NULL, " +
                        "provider_id TEXT, " +
                        "remote_id TEXT, " +
                        "local_uri TEXT, " +
                        "file_name TEXT NOT NULL, " +
                        "size_bytes INTEGER, " +
                        "modified_at_ms INTEGER, " +
                        "availability TEXT NOT NULL, " +
                        "FOREIGN KEY(track_id) REFERENCES tracks(id) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_track_sources_track_id ON track_sources(track_id)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_track_sources_provider_id_remote_id " +
                        "ON track_sources(provider_id, remote_id)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_track_sources_kind_availability " +
                        "ON track_sources(kind, availability)",
                )
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE folders ADD COLUMN kind TEXT NOT NULL DEFAULT 'LOCAL'")
                db.execSQL("ALTER TABLE folders ADD COLUMN remote_provider_id TEXT")
                db.execSQL("ALTER TABLE folders ADD COLUMN remote_root_id TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_folders_remote_provider_id_remote_root_id " +
                        "ON folders(remote_provider_id, remote_root_id)",
                )
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_track_sources_provider_id_remote_id")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_track_sources_provider_id_remote_id " +
                        "ON track_sources(provider_id, remote_id)",
                )
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_tracks_access_uri")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_access_uri ON tracks(access_uri)")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE track_sources ADD COLUMN local_role TEXT")
                db.execSQL("UPDATE track_sources SET kind = 'LOCAL_SAF' WHERE kind = 'LOCAL'")
                db.execSQL("UPDATE track_sources SET kind = 'REMOTE_PROVIDER' WHERE kind = 'YANDEX_DISK'")
                db.execSQL("UPDATE folders SET kind = 'HYBRID' WHERE kind = 'REMOTE'")
                db.execSQL(
                    "INSERT INTO track_sources (track_id, kind, local_uri, local_role, file_name, availability) " +
                        "SELECT t.id, 'LOCAL_SAF', t.access_uri, 'INDEXED', t.file_name, 'AVAILABLE' " +
                        "FROM tracks AS t " +
                        "WHERE t.access_uri NOT LIKE 'remote://%' " +
                        "AND NOT EXISTS (" +
                        "SELECT 1 FROM track_sources AS s " +
                        "WHERE s.track_id = t.id AND s.kind = 'LOCAL_SAF' AND s.local_uri = t.access_uri)"
                )
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE folders ADD COLUMN storage_path TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE folders SET storage_path = display_name WHERE storage_path = ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_folders_storage_path ON folders(storage_path)")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "DELETE FROM track_sources WHERE local_uri IS NOT NULL AND id NOT IN (" +
                        "SELECT MIN(id) FROM track_sources WHERE local_uri IS NOT NULL " +
                        "GROUP BY track_id, kind, local_uri)",
                )
                db.execSQL(
                    "DELETE FROM track_sources WHERE provider_id IS NOT NULL AND remote_id IS NOT NULL " +
                        "AND id NOT IN (SELECT MIN(id) FROM track_sources " +
                        "WHERE provider_id IS NOT NULL AND remote_id IS NOT NULL " +
                        "GROUP BY track_id, kind, provider_id, remote_id)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_track_sources_track_id_kind_local_uri " +
                        "ON track_sources(track_id, kind, local_uri)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_track_sources_track_id_kind_provider_id_remote_id " +
                        "ON track_sources(track_id, kind, provider_id, remote_id)",
                )
            }
        }

        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN origin TEXT NOT NULL DEFAULT 'NEW'")
                db.execSQL("UPDATE import_jobs SET origin = 'OFFLINE' WHERE offline_track_id IS NOT NULL")
                db.execSQL("UPDATE import_jobs SET origin = 'COLLECTION' WHERE offline_track_id IS NULL AND (SELECT COUNT(DISTINCT other.source_index) FROM import_jobs AS other WHERE other.operation_id = import_jobs.operation_id) > 1")
            }
        }

        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN operation_id TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN source_index INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE import_jobs SET operation_id = chain_id")
                db.execSQL("UPDATE import_jobs SET source_index = (SELECT COUNT(*) FROM import_jobs AS earlier WHERE earlier.chain_id = import_jobs.chain_id AND earlier.rowid < import_jobs.rowid)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_import_jobs_operation_id_source_index ON import_jobs(operation_id, source_index)")
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN offline_track_id INTEGER")
            }
        }

        val MIGRATION_17_19 = object : Migration(17, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN online INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN target_directory_uri TEXT")
            }
        }

        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN online INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE import_jobs ADD COLUMN target_directory_uri TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_import_jobs_chain_id ON import_jobs(chain_id)")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE import_jobs_new (" +
                        "id TEXT NOT NULL PRIMARY KEY, chain_id TEXT NOT NULL, source_link TEXT, " +
                        "provider_id TEXT, target_folder_name TEXT, destination_uri TEXT, " +
                        "folder_id INTEGER NOT NULL, status TEXT NOT NULL, source_name TEXT, " +
                        "current_path TEXT, created_at_ms INTEGER NOT NULL, updated_at_ms INTEGER NOT NULL, " +
                        "downloaded_files INTEGER NOT NULL, skipped_files INTEGER NOT NULL, " +
                        "up_to_date_files INTEGER NOT NULL, downloaded_bytes INTEGER NOT NULL, " +
                        "total_files INTEGER NOT NULL, total_bytes INTEGER, error_message TEXT)",
                )
                db.execSQL(
                    "INSERT INTO import_jobs_new (id, chain_id, source_link, provider_id, target_folder_name, " +
                        "destination_uri, folder_id, status, source_name, current_path, created_at_ms, " +
                        "updated_at_ms, downloaded_files, skipped_files, up_to_date_files, downloaded_bytes, " +
                        "total_files, total_bytes, error_message) SELECT id, id, source_link, provider_id, " +
                        "target_folder_name, destination_uri, folder_id, status, source_name, current_path, " +
                        "created_at_ms, updated_at_ms, downloaded_files, skipped_files, up_to_date_files, " +
                        "downloaded_bytes, total_files, total_bytes, error_message FROM import_jobs",
                )
                db.execSQL("DROP TABLE import_jobs")
                db.execSQL("ALTER TABLE import_jobs_new RENAME TO import_jobs")
                db.execSQL("CREATE INDEX index_import_jobs_status ON import_jobs(status)")
                db.execSQL("CREATE INDEX index_import_jobs_created_at_ms ON import_jobs(created_at_ms)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_import_jobs_chain_id ON import_jobs(chain_id)")
            }
        }

    }
}
