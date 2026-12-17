package com.nitomash.bpmplayer.data.music

import android.net.Uri
import androidx.room.withTransaction
import com.nitomash.bpmplayer.data.db.BpmDatabase
import com.nitomash.bpmplayer.data.db.dao.FolderDao
import com.nitomash.bpmplayer.data.db.dao.TrackDao
import com.nitomash.bpmplayer.data.db.dao.TrackSourceDao
import com.nitomash.bpmplayer.data.db.dao.TrackTagDao
import com.nitomash.bpmplayer.data.db.firstTrackOccurrences
import com.nitomash.bpmplayer.data.db.trackDuplicateKey
import com.nitomash.bpmplayer.data.db.entity.BpmSource
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.db.entity.FolderKind
import com.nitomash.bpmplayer.data.db.entity.LocalSourceRole
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import com.nitomash.bpmplayer.domain.linkimport.PlannedFile
import com.nitomash.bpmplayer.domain.linkimport.ImportDestination
import com.nitomash.bpmplayer.data.linkimport.matchLocalRemoteSources
import com.nitomash.bpmplayer.data.linkimport.matchedLocalSourceIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MusicRepositoryImpl @Inject constructor(
    private val database: BpmDatabase,
    private val folderDao: FolderDao,
    private val trackDao: TrackDao,
    private val trackSourceDao: TrackSourceDao,
    private val trackTagDao: TrackTagDao,
    private val folderScanner: FolderScanner,
    private val sidecarStore: SidecarStore,
    private val tagBatchApplier: TagBatchApplier,
    private val appLibraryRootRepository: AppLibraryRootRepository,
    private val importDestination: ImportDestination,
) : MusicRepository {

    override fun observeFolders(): Flow<List<FolderEntity>> = folderDao.observeAll()

    override fun observeTracks(): Flow<List<TrackEntity>> = trackDao.observeFirstOccurrences()

    override fun observeNetworkPlaybackTrackIds(): Flow<Set<Long>> =
        trackSourceDao.observeNetworkPlaybackTrackIds().map { it.toSet() }

    override fun observeById(id: Long): Flow<TrackEntity?> = trackDao.observeById(id)

    override suspend fun getById(id: Long): TrackEntity? = trackDao.getById(id)

    override suspend fun getTracksWithBpm(): List<TrackEntity> = trackDao.getWithBpm()

    override suspend fun getFolders(): List<FolderEntity> = folderDao.getAll()

    override suspend fun getFolder(id: Long): FolderEntity? = folderDao.getById(id)

    override suspend fun getByFolder(folderId: Long): List<TrackEntity> =
        trackDao.getFirstOccurrencesByFolder(folderId)

    override suspend fun addFolder(uri: Uri): FolderScanResult {
        val rootUri = uri.toString()

        val root = appLibraryRootRepository.getRoot()
        val storagePath = root?.let { FolderScanner.relativePath(Uri.parse(it.uri), uri) }
            ?: collectionLeafName(FolderScanner.displayName(uri))
        val displayName = storagePath
        val existingFolder = folderDao.getByRootUri(rootUri)
            ?: folderDao.getAll().firstOrNull { existing ->
                FolderScanner.isSameDocument(Uri.parse(existing.rootUri), uri)
            }
        val folderId = existingFolder?.let { existing ->
            if (existing.storagePath != storagePath || existing.displayName != displayName) {
                folderDao.updateLocation(existing.id, rootUri, storagePath, displayName)
            }
            existing.id
        } ?: folderDao.insert(
            FolderEntity(
                rootUri = rootUri,
                displayName = displayName,
                storagePath = storagePath,
                addedAtMs = System.currentTimeMillis(),
            ),
        )

        val folder = folderDao.getById(folderId) ?: return FolderScanResult(folderId, 0)
        val tracksBefore = trackDao.getByFolder(folderId)
        val existingPaths = tracksBefore.map { it.relativePath }.toSet()
        val drafts = folderScanner.scan(uri)

        val attachment = attachLocalDrafts(folderId, drafts)
        val scannedPaths = drafts.map { it.relativePath }.toSet()
        val stalePaths = if (folder.kind == FolderKind.LOCAL) {
            removeStaleLocalTracks(folderId, tracksBefore, staleTrackPaths(existingPaths, scannedPaths + attachment.matchedPaths))
        } else {
            emptySet()
        }
        importSidecars(uri, folderId)
        val newUndefined = firstTrackOccurrences(trackDao.getByFolder(folderId)).count { it.bpm == null }

        return FolderScanResult(folderId = folderId, newUndefinedTracks = newUndefined, addedTracks = attachment.addedTracks)
    }

    override suspend fun addSourceLinks(folderId: Long, links: List<String>) {
        val folder = folderDao.getById(folderId) ?: return
        val merged = (folder.sourceLinks + links).distinct()
        if (merged != folder.sourceLinks) folderDao.updateSourceLinks(folderId, merged)
    }

    override suspend fun linkRemoteTracks(folderId: Long, files: List<PlannedFile>, localSizes: Map<String, Long>) {
        val tracks = trackDao.getByFolder(folderId)
        val sources = trackSourceDao.getLocalByTrackIds(tracks.map { it.id })
        val matches = matchLocalRemoteSources(tracks, sources, files, localSizes)
        trackSourceDao.attachRemoteAndMarkOffline(matches.map { (file, trackId) ->
            TrackSourceEntity(
                trackId = trackId,
                kind = TrackSourceKind.REMOTE_PROVIDER,
                providerId = file.source.providerId,
                remoteId = file.source.remoteId,
                fileName = file.source.displayName,
                sizeBytes = file.source.sizeBytes,
                modifiedAtMs = file.source.modifiedAtMs,
                availability = TrackSourceAvailability.AVAILABLE,
            )
        }, matchedLocalSourceIds(matches, sources, localSizes))
    }

    override suspend fun renameFolder(folderId: Long, displayName: String) {
        val value = displayName.trim()
        if (value.isBlank() || '/' in value || '\\' in value) return
        val folder = folderDao.getById(folderId) ?: return
        val renamedUri = folderScanner.renameDirectory(Uri.parse(folder.rootUri), value) ?: return
        val storagePath = appLibraryRootRepository.getRoot()
            ?.let { FolderScanner.relativePath(Uri.parse(it.uri), renamedUri) }
            ?: renamedCollectionPath(folder.storagePath, value)
        folderDao.updateLocation(folderId, renamedUri.toString(), storagePath, storagePath)
    }

    override suspend fun rescanFolder(folderId: Long): FolderScanResult? {
        val folder = folderDao.getById(folderId) ?: return null
        val tracksBefore = trackDao.getByFolder(folderId)
        val existingPaths = tracksBefore.map { it.relativePath }.toSet()
        val visiblePathsBefore = firstTrackOccurrences(tracksBefore).map { it.relativePath }.toSet()
        val drafts = folderScanner.scan(Uri.parse(folder.rootUri))

        val attachment = attachLocalDrafts(folderId, drafts)
        val scannedPaths = drafts.map { it.relativePath }.toSet()
        val stalePaths = if (folder.kind == FolderKind.LOCAL) {
            removeStaleLocalTracks(folderId, tracksBefore, staleTrackPaths(existingPaths, scannedPaths + attachment.matchedPaths))
        } else {
            emptySet()
        }
        importSidecars(Uri.parse(folder.rootUri), folderId)
        val newUndefined = firstTrackOccurrences(trackDao.getByFolder(folderId))
            .count { it.relativePath !in visiblePathsBefore && it.bpm == null }

        return FolderScanResult(folderId = folderId, newUndefinedTracks = newUndefined, addedTracks = attachment.addedTracks)
    }

    private suspend fun importSidecars(rootUri: Uri, folderId: Long) {
        val sources = sidecarStore.readAllSources(rootUri)
        val records = mergeSidecarSources(sources)
        fillMissingBpm(folderId)
        if (records.isNotEmpty()) applySidecarRecordsInternal(folderId, records, preserveBpm = true)
        fillMissingBpm(folderId)
    }

    private suspend fun fillMissingBpm(folderId: Long) {
        database.withTransaction {
            planMissingBpm(trackDao.getByFolder(folderId)).forEach { (target, source) ->
                trackDao.fillBpmIfUnknown(target.id, source.bpm!!, source.bpmSource)
            }
        }
    }

    private suspend fun removeStaleLocalTracks(folderId: Long, tracks: List<TrackEntity>, stale: Set<String>): Set<String> {
        val candidates = tracks.filter { it.relativePath in stale }
        val remoteIds = trackSourceDao.getByTrackIds(candidates.map { it.id })
            .filter { it.kind == TrackSourceKind.REMOTE_PROVIDER && it.availability == TrackSourceAvailability.AVAILABLE }
            .map { it.trackId }.toSet()
        val removable = candidates.filterNot { it.id in remoteIds }.map { it.relativePath }.toSet()
        trackDao.deleteByPaths(folderId, removable.toList())
        return removable
    }

    private suspend fun insertDrafts(folderId: Long, drafts: List<TrackDraft>): Int {
        val now = System.currentTimeMillis()
        var addedTracks = 0
        drafts.chunked(BATCH_SIZE).forEach { chunk ->
            val ids = trackDao.insertTracks(chunk.map { draft ->
                TrackEntity(
                    folderId = folderId,
                    accessUri = draft.accessUri,
                    relativePath = draft.relativePath,
                    fileName = draft.fileName,
                    title = draft.fileName.substringBeforeLast('.'),
                    artist = "",
                    album = "",
                    durationMs = 0,
                    bpm = null,
                    addedAtMs = now,
                )
            })
            addedTracks += ids.count { it > 0 }
            trackSourceDao.insertIgnore(
                chunk.zip(ids).mapNotNull { (draft, trackId) ->
                    trackId.takeIf { it > 0 }?.let { draft.toIndexedSource(it) }
                },
            )
        }
        return addedTracks
    }

    private data class LocalDraftAttachment(val matchedPaths: Set<String>, val addedTracks: Int)

    private suspend fun attachLocalDrafts(folderId: Long, drafts: List<TrackDraft>): LocalDraftAttachment {
        val tracksByPath = trackDao.getByFolder(folderId).associateBy { it.relativePath }
        val normalized = uniqueNormalizedPathMatches(tracksByPath.keys, drafts.map { it.relativePath })
        val candidateIds = (normalized.values + drafts.map { it.relativePath }).mapNotNull { tracksByPath[it]?.id }.distinct()
        val remoteSources = trackSourceDao.getByTrackIds(candidateIds)
            .filter { it.kind == TrackSourceKind.REMOTE_PROVIDER }.groupBy { it.trackId }
        val existingDrafts = drafts.mapNotNull { draft ->
            val oldPath = draft.relativePath.takeIf(tracksByPath::containsKey)
                ?: normalized[draft.relativePath] ?: return@mapNotNull null
            val track = tracksByPath[oldPath] ?: return@mapNotNull null
            val remote = remoteSources[track.id].orEmpty()
            if (remote.isNotEmpty()) {
                val size = try {
                    importDestination.sizeOf(draft.accessUri)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                } ?: return@mapNotNull null
                if (remote.none { it.sizeBytes == size && normalizedTrackPath(it.fileName) == normalizedTrackPath(draft.fileName) }) {
                    return@mapNotNull null
                }
            }
            track to draft
        }
        existingDrafts.filter { (track, draft) -> track.relativePath != draft.relativePath }.forEach { (track, draft) ->
            trackDao.updatePath(
                track.id,
                draft.relativePath,
                draft.fileName,
                trackDuplicateKey(draft.fileName),
                if (track.accessUri.startsWith("remote://")) track.accessUri else draft.accessUri,
            )
        }
        val existingSources = trackSourceDao.getLocalByTrackIds(existingDrafts.map { it.first.id })
            .mapNotNull { source -> source.localUri?.let { source.trackId to it } }
            .toHashSet()
        trackSourceDao.insertIgnore(
            existingDrafts.mapNotNull { (track, draft) ->
                draft.toIndexedSource(track.id).takeIf {
                    (track.id to draft.accessUri) !in existingSources
                }
            },
        )
        val matchedDraftPaths = existingDrafts.map { it.second.relativePath }.toSet()
        val addedTracks = insertDrafts(folderId, drafts.filter { it.relativePath !in matchedDraftPaths && it.relativePath !in tracksByPath })
        return LocalDraftAttachment(existingDrafts.map { it.first.relativePath }.toSet(), addedTracks)
    }

    private fun TrackDraft.toIndexedSource(trackId: Long) = TrackSourceEntity(
        trackId = trackId,
        kind = TrackSourceKind.LOCAL_SAF,
        localUri = accessUri,
        localRole = LocalSourceRole.INDEXED,
        fileName = fileName,
        availability = TrackSourceAvailability.AVAILABLE,
    )

    override suspend fun removeFolder(folderId: Long) {
        folderDao.delete(folderId)
    }

    override suspend fun updateBpm(trackId: Long, bpm: Double, source: BpmSource) {
        updateBpmBatch(mapOf(trackId to bpm), source)
    }

    override suspend fun updateDurationIfUnknown(trackId: Long, durationMs: Long) {
        if (durationMs > 0L) trackDao.updateDurationIfUnknown(trackId, durationMs)
    }

    override suspend fun updateBpmBatch(updates: Map<Long, Double>, source: BpmSource): Set<Long> {
        return updateBpmBatches(mapOf(source to updates))
    }

    override suspend fun updateBpmBatches(updates: Map<BpmSource, Map<Long, Double>>): Set<Long> {
        return database.withTransaction {
            val folders = linkedSetOf<Long>()
            for ((source, values) in updates) {
                if (values.isEmpty()) continue
                val selectedById = trackDao.getByIds(values.keys.toList()).associateBy { it.id }
                val selected = values.keys.mapNotNull(selectedById::get)
                val candidates = selected.groupBy { it.folderId }.flatMap { (folderId, tracks) ->
                    trackDao.getByDuplicateKeys(folderId, tracks.map { it.duplicateKey })
                }
                trackDao.updateBpmBatch(planBpmUpdates(selected, candidates, values, source), source)
                folders += selected.map { it.folderId }
            }
            folders
        }
    }

    override suspend fun buildSidecarRecords(folderId: Long): List<SidecarTrackRecord> {
        val tracks = trackDao.getByFolder(folderId)
        val tagsByTrack = trackTagDao.getByFolder(folderId).groupBy { it.trackId }
        return tracks.map { track ->
            trackToRecord(
                track = track,
                tags = tagsByTrack[track.id]?.map { SidecarTag(it.name, it.rating) }.orEmpty(),
            )
        }
    }

    override suspend fun applySidecarRecords(folderId: Long, records: List<SidecarTrackRecord>) =
        applySidecarRecordsInternal(folderId, records, preserveBpm = false)

    private suspend fun applySidecarRecordsInternal(folderId: Long, records: List<SidecarTrackRecord>, preserveBpm: Boolean) =
        withContext(Dispatchers.IO) {
            if (records.isEmpty()) return@withContext
            importRecords(folderId, records, preserveBpm)
        }

    override suspend fun importSidecarFile(folderId: Long, fileUri: Uri): Int {
        val records = sidecarStore.readFileRecords(fileUri) ?: return 0
        return withContext(Dispatchers.IO) {
            importRecords(folderId, records, preserveBpm = false)
        }
    }

    private suspend fun importRecords(folderId: Long, records: List<SidecarTrackRecord>, preserveBpm: Boolean): Int {
        val snapshot = trackDao.getByFolder(folderId)
        val planned = planImport(snapshot, records)
        return database.withTransaction {
            val current = trackDao.getByFolder(folderId)
            val patches = if (current == snapshot) planned else planImport(current, records)
            applyPatches(folderId, current, patches, preserveBpm)
            countImportedTracks(current, patches)
        }
    }

    override suspend fun exportSidecarFile(folderId: Long, fileUri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val records = buildSidecarRecords(folderId)
            val content = SidecarCodec.encodeAll(records)
            sidecarStore.writeContent(fileUri, content)
        }

    private suspend fun applyPatches(
        folderId: Long,
        tracks: List<TrackEntity>,
        patches: List<SidecarPatch>,
        preserveBpm: Boolean = false,
    ) {
        if (patches.isEmpty()) return
        val byId = tracks.associateBy { it.id }
        val updated = mutableListOf<TrackEntity>()
        val tagged = mutableListOf<TaggedTrackTags>()
        for (patch in patches) {
            val track = byId[patch.trackId] ?: continue
            val merged = track.copy(
                title = patch.title ?: track.title,
                artist = patch.artist ?: track.artist,
                durationMs = patch.durationMs ?: track.durationMs,
                bpm = if (preserveBpm && track.bpm != null) track.bpm else patch.bpm ?: track.bpm,
                bpmSource = if (preserveBpm && track.bpm != null || patch.bpm == null) track.bpmSource else patch.source,
            )
            if (merged != track) updated += merged
            patch.tags?.let { tagged += TaggedTrackTags(patch.trackId, it) }
        }
        trackDao.updateAll(updated)
        tagBatchApplier.apply(folderId, tagged)

    }

    private companion object {
        const val TAG = "BpmLibrary"
        const val BATCH_SIZE = 500
    }
}
