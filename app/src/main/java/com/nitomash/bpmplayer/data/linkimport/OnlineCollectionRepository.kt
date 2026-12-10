package com.nitomash.bpmplayer.data.linkimport

import android.net.Uri
import com.nitomash.bpmplayer.data.db.dao.FolderDao
import com.nitomash.bpmplayer.data.db.dao.TrackDao
import com.nitomash.bpmplayer.data.db.dao.TrackSourceDao
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.db.entity.FolderKind
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceAvailability
import com.nitomash.bpmplayer.data.db.entity.TrackSourceEntity
import com.nitomash.bpmplayer.data.db.entity.TrackSourceKind
import com.nitomash.bpmplayer.data.music.FolderScanner
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import com.nitomash.bpmplayer.domain.linkimport.DownloadedFileVerifier
import com.nitomash.bpmplayer.domain.linkimport.ImportFileKind
import com.nitomash.bpmplayer.domain.linkimport.ImportDestination
import com.nitomash.bpmplayer.domain.linkimport.ImportLimits
import com.nitomash.bpmplayer.domain.linkimport.ImportNameKey
import com.nitomash.bpmplayer.domain.linkimport.ImportPlanBuilder
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkProviderRegistry
import com.nitomash.bpmplayer.domain.linkimport.PlannedFile
import com.nitomash.bpmplayer.domain.linkimport.RemoteFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

data class OnlineCollectionResult(
    val folderId: Long,
    val addedTracks: Int,
    val hasAudio: Boolean,
    val hasBpmmeta: Boolean,
)

@Singleton
class OnlineCollectionRepository @Inject constructor(
    private val providers: PublicLinkProviderRegistry,
    private val planBuilder: ImportPlanBuilder,
    private val limits: ImportLimits,
    private val folderDao: FolderDao,
    private val trackDao: TrackDao,
    private val trackSourceDao: TrackSourceDao,
    private val appLibraryRootRepository: AppLibraryRootRepository,
    private val importDestination: ImportDestination,
    private val verifier: DownloadedFileVerifier,
    private val musicRepository: MusicRepository,
) {

    suspend fun add(
        link: String,
        folderPath: String,
        operationId: String,
        onSourceName: suspend (String) -> Unit,
    ): OnlineCollectionResult {
        val provider = providers.find(link) ?: throw PublicLinkException.UnsupportedLink
        val root = provider.inspect(link)
        onSourceName(root.displayName)
        val plan = planBuilder.build(root, limits)
        val audio = plan.files.filter { it.kind == ImportFileKind.AUDIO }
        val sidecars = plan.files.filter { it.kind == ImportFileKind.SIDECAR }

        val storagePath = folderPath.trim('/').ifBlank { plan.sourceName }
        val appRoot = appLibraryRootRepository.getRoot()
            ?: throw PublicLinkException.Protocol("local collection root is not selected")
        val folders = folderDao.getAll()
        val existingDirectory = importDestination.findChild(appRoot.uri, storagePath)
        val localFolder = existingDirectory?.let { directory ->
            folders.firstOrNull { folder ->
                FolderScanner.isSameDocument(Uri.parse(folder.rootUri), Uri.parse(directory))
            }
        } ?: folders.firstOrNull { folder ->
            folder.storagePath == storagePath ||
                FolderScanner.relativePath(Uri.parse(appRoot.uri), Uri.parse(folder.rootUri)) == storagePath
        }
        if (!canAttachOnlineCollection(audio, sidecars, localFolder != null)) {
            throw PublicLinkException.Protocol("no audio files")
        }
        localFolder?.takeIf {
            it.storagePath != storagePath || it.displayName != storagePath
        }?.let {
            folderDao.updateLocation(
                id = it.id,
                rootUri = it.rootUri,
                storagePath = storagePath,
                displayName = storagePath,
            )
        }
        var scannedAddedTracks = 0
        val folder = localFolder ?: existingDirectory?.let { directory ->
            val scan = musicRepository.addFolder(Uri.parse(directory))
            scannedAddedTracks = scan.addedTracks
            folderDao.getById(scan.folderId)
                ?: throw PublicLinkException.Protocol("cannot create collection")
        }
        val folderId = if (folder == null) {
            val localRootUri = existingDirectory
                ?: importDestination.createDirectory(appRoot.uri, storagePath)
            folderDao.insert(
                FolderEntity(
                    rootUri = localRootUri,
                    kind = FolderKind.HYBRID,
                    remoteProviderId = provider.id,
                    remoteRootId = root.remoteId,
                    displayName = storagePath,
                    storagePath = storagePath,
                    addedAtMs = System.currentTimeMillis(),
                    sourceLinks = listOf(link),
                ),
            )
        } else {
            folderDao.updateRemoteSource(folder.id, FolderKind.HYBRID, provider.id, root.remoteId)
            folderDao.updateSourceLinks(folder.id, (folder.sourceLinks + link).distinct())
            folder.id
        }
        if (folderId <= 0) throw PublicLinkException.Protocol("cannot create collection")

        val existingTracks = trackDao.getByFolder(folderId)
        val existingSources = trackSourceDao.getByTrackIds(existingTracks.map { it.id })
        val localSources = existingSources.filter { it.kind == TrackSourceKind.LOCAL_SAF }
        val localSizes = mutableMapOf<String, Long>()
        localSources.mapNotNull { it.localUri }.distinct().takeIf { audio.isNotEmpty() }.orEmpty().forEach { uri ->
            try {
                importDestination.sizeOf(uri)?.let { localSizes[uri] = it }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                Unit
            }
        }
        val trackIdsByFile = matchExistingRemoteSources(existingSources, audio).toMutableMap()
        val localMatches = matchLocalRemoteSources(
            existingTracks,
            localSources,
            audio,
            localSizes,
        )
        trackIdsByFile.putAll(localMatches)

        val newFiles = audio.filter { it !in trackIdsByFile }
        val insertedIds = trackDao.insertTracks(
            newFiles.map { file -> file.toTrack(folderId) },
        )
        newFiles.zip(insertedIds).forEach { (file, trackId) ->
            if (trackId > 0) trackIdsByFile[file] = trackId
        }
        trackSourceDao.attachRemoteAndMarkOffline(
            audio.mapNotNull { file ->
                trackIdsByFile[file]?.let { file.source.toTrackSource(it) }
            },
            matchedLocalSourceIds(localMatches, localSources, localSizes),
        )
        val added = scannedAddedTracks + insertedIds.count { it > 0 }
        sidecars.forEach { file ->
            downloadSidecar(provider, folderId, file, operationId)
        }
        if (sidecars.isNotEmpty()) musicRepository.rescanFolder(folderId)
        return OnlineCollectionResult(folderId, added, audio.isNotEmpty(), sidecars.isNotEmpty())
    }

    private suspend fun downloadSidecar(
        provider: com.nitomash.bpmplayer.domain.linkimport.PublicLinkProvider,
        folderId: Long,
        file: PlannedFile,
        operationId: String,
    ) {
        val folder = folderDao.getById(folderId)
            ?: throw PublicLinkException.Protocol("collection folder is missing")
        val names = file.relativePath.value.split('/').filter(String::isNotBlank)
        if (names.isEmpty()) throw PublicLinkException.Protocol("invalid sidecar path")
        var parent = folder.rootUri
        names.dropLast(1).forEach { name ->
            parent = importDestination.findChild(parent, name) ?: importDestination.createDirectory(parent, name)
        }
        val name = names.last()
        removeInterruptedTemporaryFile(importDestination, parent, name, operationId)
        restoreInterruptedPublication(importDestination, parent, name)
        val temporary = importDestination.createFile(
            parent,
            temporaryFileName(name, operationId),
            "application/octet-stream",
        )
        var complete = false
        try {
            importDestination.openOutput(temporary).use { output ->
                provider.openDownload(file.source).use { download ->
                    download.copyTo(output) { }
                }
            }
            val expectedSize = file.source.sizeBytes
            if ((expectedSize != null && importDestination.sizeOf(temporary) != expectedSize) ||
                !verifier.verify(temporary, ImportFileKind.SIDECAR)
            ) {
                throw PublicLinkException.Protocol("invalid downloaded sidecar")
            }
            publishDownloadedFile(importDestination, parent, temporary, name, importDestination.findChild(parent, name))
            complete = true
        } finally {
            if (!complete) withContext(NonCancellable) { importDestination.delete(temporary) }
        }
    }
}

internal fun matchedLocalSourceIds(
    matches: Map<PlannedFile, Long>,
    sources: List<TrackSourceEntity>,
    localSizes: Map<String, Long>,
): List<Long> {
    val filesByTrack = matches.entries.groupBy({ it.value }, { it.key })
    return sources.filter { source ->
        source.kind == TrackSourceKind.LOCAL_SAF &&
            source.availability == TrackSourceAvailability.AVAILABLE &&
            source.localUri?.let { uri ->
                val size = localSizes[uri]
                size != null && filesByTrack[source.trackId].orEmpty().any { file ->
                    file.source.sizeBytes == size &&
                        ImportNameKey.of(file.source.displayName.trim()).lowercase() ==
                        ImportNameKey.of(source.fileName.trim()).lowercase()
                }
            } == true
    }.map { it.id }
}

internal fun matchExistingRemoteSources(
    sources: List<TrackSourceEntity>,
    files: List<PlannedFile>,
): Map<PlannedFile, Long> {
    val remote = sources.filter { it.kind == TrackSourceKind.REMOTE_PROVIDER }
        .groupBy { it.providerId to it.remoteId }
    return files.mapNotNull { file ->
        val trackIds = remote[file.source.providerId to file.source.remoteId].orEmpty()
            .map { it.trackId }.distinct()
        trackIds.singleOrNull()?.let { file to it }
    }.toMap()
}

internal fun canAttachOnlineCollection(
    audio: List<PlannedFile>,
    sidecars: List<PlannedFile>,
    hasExistingFolder: Boolean,
): Boolean = audio.isNotEmpty() || (sidecars.isNotEmpty() && hasExistingFolder)

internal fun matchLocalRemoteSources(
    tracks: List<TrackEntity>,
    sources: List<TrackSourceEntity>,
    files: List<PlannedFile>,
    localSizes: Map<String, Long>,
): Map<PlannedFile, Long> {
    data class Key(val path: String, val name: String, val size: Long)
    fun name(value: String) = ImportNameKey.of(value.trim()).lowercase()
    fun path(value: String) = value.split('/').joinToString("/") { name(it) }

    val tracksById = tracks.associateBy { it.id }
    val local = sources.mapNotNull { source ->
        val track = tracksById[source.trackId] ?: return@mapNotNull null
        val size = source.localUri?.let(localSizes::get) ?: return@mapNotNull null
        if (source.kind != TrackSourceKind.LOCAL_SAF || source.availability != TrackSourceAvailability.AVAILABLE) {
            return@mapNotNull null
        }
        Key(path(track.relativePath), name(track.fileName), size) to track.id
    }.groupBy({ it.first }, { it.second }).mapValues { it.value.distinct() }
    val remote = files.mapNotNull { file ->
        val size = file.source.sizeBytes ?: return@mapNotNull null
        Key(path(file.relativePath.value), name(file.source.displayName), size) to file
    }.groupBy({ it.first }, { it.second })
    return remote.mapNotNull { (key, matchingFiles) ->
        val matchingTracks = local[key].orEmpty()
        if (matchingFiles.size == 1 && matchingTracks.size == 1) matchingFiles.single() to matchingTracks.single() else null
    }.toMap()
}

internal fun remoteAccessUri(providerId: String, remoteId: String): String =
    "remote://$providerId/${Base64.getUrlEncoder().withoutPadding().encodeToString(remoteId.toByteArray(StandardCharsets.UTF_8))}"

private fun RemoteFile.toTrackSource(trackId: Long): TrackSourceEntity = TrackSourceEntity(
    trackId = trackId,
    kind = TrackSourceKind.REMOTE_PROVIDER,
    providerId = providerId,
    remoteId = remoteId,
    fileName = displayName,
    sizeBytes = sizeBytes,
    modifiedAtMs = modifiedAtMs,
    availability = TrackSourceAvailability.AVAILABLE,
)

private fun PlannedFile.toTrack(folderId: Long): TrackEntity =
    TrackEntity(
        folderId = folderId,
        accessUri = remoteAccessUri(source.providerId, source.remoteId),
        relativePath = relativePath.value,
        fileName = source.displayName,
        title = source.displayName.substringBeforeLast('.'),
        artist = "",
        album = "",
        durationMs = 0L,
        bpm = null,
        addedAtMs = System.currentTimeMillis(),
    )
