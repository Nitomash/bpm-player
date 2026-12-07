package com.nitomash.bpmplayer.data.music

import com.nitomash.bpmplayer.data.db.dao.FolderDao
import com.nitomash.bpmplayer.data.db.dao.TrackDao
import com.nitomash.bpmplayer.data.db.dao.TrackSourceDao
import com.nitomash.bpmplayer.data.db.entity.LocalSourceRole
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import com.nitomash.bpmplayer.data.linkimport.publishDownloadedFile
import com.nitomash.bpmplayer.data.linkimport.restoreInterruptedPublication
import com.nitomash.bpmplayer.data.linkimport.removeInterruptedTemporaryFile
import com.nitomash.bpmplayer.data.linkimport.temporaryFileName
import com.nitomash.bpmplayer.data.linkimport.remoteAccessUri
import com.nitomash.bpmplayer.domain.linkimport.ImportDestination
import com.nitomash.bpmplayer.domain.linkimport.DownloadedFileVerifier
import com.nitomash.bpmplayer.domain.linkimport.ImportFileKind
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkProviderRegistry
import com.nitomash.bpmplayer.domain.linkimport.RemoteFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OfflineTrackRepository @Inject constructor(
    private val folderDao: FolderDao,
    private val trackDao: TrackDao,
    private val sourceDao: TrackSourceDao,
    private val providers: PublicLinkProviderRegistry,
    private val destination: ImportDestination,
    private val verifier: DownloadedFileVerifier,
) {
    suspend fun state(trackId: Long): OfflineTrackState = withContext(Dispatchers.IO) {
        val sources = sourceDao.getByTrackId(trackId)
        offlineTrackState(sources)
    }

    suspend fun download(
        trackId: Long,
        operationId: String,
        onProgress: suspend (name: String, downloadedBytes: Long, totalBytes: Long?) -> Unit = { _, _, _ -> },
    ): Boolean = withContext(Dispatchers.IO) {
        val track = trackDao.getById(trackId) ?: return@withContext false
        if (sourceDao.getByTrackId(trackId).any {
                it.kind == TrackSourceKind.LOCAL_SAF &&
                    it.availability == TrackSourceAvailability.AVAILABLE &&
                    !it.localUri.isNullOrBlank()
            }
        ) return@withContext true
        val remote = sourceDao.getByTrackId(trackId).firstOrNull {
            it.kind == TrackSourceKind.REMOTE_PROVIDER && it.availability == TrackSourceAvailability.AVAILABLE
        } ?: return@withContext false
        val provider = remote.providerId?.let(providers::findById) ?: return@withContext false
        val remoteId = remote.remoteId ?: return@withContext false
        val folder = folderDao.getById(track.folderId) ?: return@withContext false
        val names = track.relativePath.split('/').filter(String::isNotBlank)
        if (names.isEmpty()) return@withContext false
        var parent = folder.rootUri
        names.dropLast(1).forEach { name ->
            parent = destination.findChild(parent, name) ?: destination.createDirectory(parent, name)
        }
        val name = names.last()
        removeInterruptedTemporaryFile(destination, parent, name, operationId)
        onProgress(name, 0L, remote.sizeBytes)
        restoreInterruptedPublication(destination, parent, name)
        val existing = destination.findChild(parent, name)
        if (existing != null && !isValidOfflineFile(existing, remote.sizeBytes)) return@withContext false
        val target = existing ?: run {
            val part = destination.createFile(parent, temporaryFileName(name, operationId), "audio/*")
            var complete = false
            try {
                destination.openOutput(part).use { output ->
                    provider.openDownload(RemoteFile(provider.id, remoteId, remote.fileName, remote.modifiedAtMs, remote.sizeBytes)).use {
                        it.copyTo(output) { bytes -> onProgress(name, bytes, remote.sizeBytes) }
                    }
                }
                if (!isValidOfflineFile(part, remote.sizeBytes)) return@withContext false
                val published = publishDownloadedFile(destination, parent, part, name, null)
                complete = true
                published
            } finally {
                if (!complete) withContext(NonCancellable) { destination.delete(part) }
            }
        }
        sourceDao.insertIgnore(TrackSourceEntity(trackId = trackId, kind = TrackSourceKind.LOCAL_SAF, localUri = target, localRole = if (existing == null) LocalSourceRole.OFFLINE_COPY else LocalSourceRole.INDEXED, fileName = name, availability = TrackSourceAvailability.AVAILABLE))
        true
    }

    private suspend fun isValidOfflineFile(uri: String, expectedSize: Long?): Boolean {
        if (expectedSize != null && destination.sizeOf(uri) != expectedSize) return false
        return verifier.verify(uri, ImportFileKind.AUDIO)
    }

    suspend fun remove(trackId: Long): Boolean = withContext(Dispatchers.IO) {
        val sources = sourceDao.getByTrackId(trackId).filter {
            it.kind == TrackSourceKind.LOCAL_SAF && it.localRole == LocalSourceRole.OFFLINE_COPY && !it.localUri.isNullOrBlank()
        }
        var success = sources.isNotEmpty()
        sources.forEach { source ->
            val uri = source.localUri ?: return@forEach
            val shared = sourceDao.countOtherLocalReferences(uri, source.id) > 0
            if (shared || destination.delete(uri) || destination.isMissing(uri)) {
                sourceDao.deleteByIds(listOf(source.id))
            } else {
                success = false
            }
        }
        if (success) {
            val remaining = sourceDao.getByTrackId(trackId)
            if (remaining.none { it.kind == TrackSourceKind.LOCAL_SAF && it.availability == TrackSourceAvailability.AVAILABLE }) {
                remaining.firstOrNull {
                    it.kind == TrackSourceKind.REMOTE_PROVIDER && it.availability == TrackSourceAvailability.AVAILABLE &&
                        !it.providerId.isNullOrBlank() && !it.remoteId.isNullOrBlank()
                }?.let { trackDao.updateAccessUri(trackId, remoteAccessUri(it.providerId.orEmpty(), it.remoteId.orEmpty())) }
            }
        }
        success
    }
}

enum class OfflineTrackState {
    UNAVAILABLE,
    ONLINE,
    DOWNLOADED,
}

internal fun offlineTrackState(sources: List<TrackSourceEntity>): OfflineTrackState {
    val hasRemote = sources.any { it.kind == TrackSourceKind.REMOTE_PROVIDER && it.availability == TrackSourceAvailability.AVAILABLE }
    val local = sources.filter { it.kind == TrackSourceKind.LOCAL_SAF && it.availability == TrackSourceAvailability.AVAILABLE && !it.localUri.isNullOrBlank() }
    return when {
        !hasRemote -> OfflineTrackState.UNAVAILABLE
        local.any { it.localRole == LocalSourceRole.OFFLINE_COPY } -> OfflineTrackState.DOWNLOADED
        local.isNotEmpty() -> OfflineTrackState.UNAVAILABLE
        else -> OfflineTrackState.ONLINE
    }
}
