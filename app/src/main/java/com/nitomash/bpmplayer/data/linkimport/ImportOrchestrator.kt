package com.nitomash.bpmplayer.data.linkimport

import android.net.Uri
import com.nitomash.bpmplayer.data.music.MusicRepository
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRootRepository
import com.nitomash.bpmplayer.domain.linkimport.DownloadedFileVerifier
import com.nitomash.bpmplayer.domain.linkimport.ImportCounters
import com.nitomash.bpmplayer.domain.linkimport.ImportDestination
import com.nitomash.bpmplayer.domain.linkimport.ImportEntry
import com.nitomash.bpmplayer.domain.linkimport.ImportFileKind
import com.nitomash.bpmplayer.domain.linkimport.ImportFolderName
import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStore
import com.nitomash.bpmplayer.domain.linkimport.ImportJobUpdate
import com.nitomash.bpmplayer.domain.linkimport.ImportLimits
import com.nitomash.bpmplayer.domain.linkimport.ImportNameKey
import com.nitomash.bpmplayer.domain.linkimport.ImportOutcome
import com.nitomash.bpmplayer.domain.linkimport.ImportOrigin
import com.nitomash.bpmplayer.domain.linkimport.ImportPlanBuilder
import com.nitomash.bpmplayer.domain.linkimport.ImportProgress
import com.nitomash.bpmplayer.domain.linkimport.PlannedFile
import com.nitomash.bpmplayer.domain.linkimport.PlaylistImportSupport
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkProviderRegistry
import com.nitomash.bpmplayer.domain.linkimport.RelativeImportPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImportOrchestrator @Inject constructor(
    private val roots: AppLibraryRootRepository,
    private val providers: PublicLinkProviderRegistry,
    private val planBuilder: ImportPlanBuilder,
    private val destination: ImportDestination,
    private val verifier: DownloadedFileVerifier,
    private val musicRepository: MusicRepository,
    private val playlistImport: PlaylistImportSupport,
    private val jobStore: ImportJobStore,
    private val limits: ImportLimits,
) {

    suspend fun run(
        jobId: ImportJobId,
        link: String,
        targetFolderName: String?,
        targetDirectoryUri: String? = null,
        onProgress: suspend (ImportProgress) -> Unit,
    ): ImportOutcome {
        val root = roots.getRoot() ?: throw PublicLinkException.RootMissing
        val provider = providers.find(link) ?: throw PublicLinkException.UnsupportedLink
        ensureNotCancelled(jobId)

        jobStore.update(jobId, ImportJobUpdate(status = ImportJobStatus.PLANNING))
        val source = provider.inspect(link)
        jobStore.update(jobId, ImportJobUpdate(sourceName = source.displayName))
        val plan = planBuilder.build(source, limits)
        if (plan.supportedFileCount == 0) throw PublicLinkException.Protocol("no supported files")

        val targetDir = if (!targetDirectoryUri.isNullOrBlank()) {
            targetDirectoryUri
        } else {
            val folderName = ImportFolderName.resolve(targetFolderName, source)
            destination.findChild(root.uri, folderName)
                ?: destination.createDirectory(root.uri, folderName)
        }
        jobStore.update(
            jobId,
            ImportJobUpdate(
                status = ImportJobStatus.DOWNLOADING,
                sourceName = source.displayName,
                destinationUri = targetDir,
                totalFiles = plan.files.size,
                totalBytes = plan.knownTotalBytes,
            ),
        )

        val directoryUris = mutableMapOf("" to targetDir)
        for (directory in plan.directories.sortedBy { it.relativePath.value.length }) {
            ensureNotCancelled(jobId)
            val path = directory.relativePath
            val parent = directoryUris[RelativeImportPath.parentOf(path).value] ?: targetDir
            val name = RelativeImportPath.nameOf(path)
            val created = destination.findChild(parent, name)
                ?: destination.createDirectory(parent, name)
            directoryUris[path.value] = created
        }

        var counters = ImportCounters()
        val operationId = jobStore.get(jobId)?.operationId?.takeIf { it.isNotBlank() } ?: jobId.value
        var lastCancelCheckMs = 0L
        val downloadedUris = mutableMapOf<String, String>()
        val entryCache = mutableMapOf<String, MutableMap<String, MutableList<ImportEntry>>>()
        suspend fun entriesOf(parent: String): MutableMap<String, MutableList<ImportEntry>> {
            entryCache[parent]?.let { return it }
            val entries = destination.listChildren(parent)
            val indexed = entries.groupBy { ImportNameKey.of(it.name) }
                .mapValues { (_, matches) -> matches.toMutableList() }
                .toMutableMap()
            entryCache[parent] = indexed
            return indexed
        }

        for (file in plan.files) {
            ensureNotCancelled(jobId)
            val parent = directoryUris[RelativeImportPath.parentOf(file.relativePath).value] ?: targetDir
            val name = RelativeImportPath.nameOf(file.relativePath)
            if (removeInterruptedTemporaryFile(destination, parent, name, operationId, entriesOf(parent).values.flatten())) {
                entryCache.remove(parent)
            }
            val remoteSize = file.source.sizeBytes
            if (entriesOf(parent)[ImportNameKey.of(name)] == null &&
                restoreInterruptedPublication(destination, parent, name, entriesOf(parent).values.flatten())
            ) entryCache.remove(parent)
            val present = entriesOf(parent)[ImportNameKey.of(name)]?.let { matches ->
                if (matches.size != 1) {
                    throw PublicLinkException.Protocol("ambiguous local file name: $name")
                }
                matches.single()
            }
            val upToDate = present != null && remoteSize != null && present.size == remoteSize &&
                verifier.verify(present.uri, file.kind)
            if (upToDate) {
                counters = counters.fileAlreadyPresent()
                downloadedUris[file.relativePath.value] = present!!.uri
                jobStore.update(
                    jobId,
                    ImportJobUpdate(
                        currentPath = file.relativePath.value,
                        downloadedFiles = counters.downloadedFiles,
                        skippedFiles = counters.skippedFiles,
                        upToDateFiles = counters.upToDateFiles,
                        downloadedBytes = counters.downloadedBytes,
                        totalFiles = plan.files.size,
                        totalBytes = plan.knownTotalBytes,
                    ),
                )
                onProgress(
                    ImportProgress(
                        currentPath = file.relativePath.value,
                        completedFiles = counters.processedFiles,
                        totalFiles = plan.files.size,
                        downloadedBytes = counters.downloadedBytes,
                        totalBytes = plan.knownTotalBytes,
                    ),
                )
                continue
            }
            val partName = temporaryFileName(name, operationId)
            val part = destination.createFile(parent, partName, mimeOf(file))
            var finished = false
            var copiedBytes = 0L
            var lastStoredProgressMs = 0L
            try {
                jobStore.update(jobId, ImportJobUpdate(currentPath = file.relativePath.value))
                destination.openOutput(part).use { output ->
                    provider.openDownload(file.source).use { download ->
                        download.copyTo(output) { bytes ->
                            copiedBytes = bytes
                            val now = System.currentTimeMillis()
                            if (now - lastCancelCheckMs >= CANCEL_CHECK_INTERVAL_MS) {
                                lastCancelCheckMs = now
                                ensureNotCancelled(jobId)
                            }
                            if (now - lastStoredProgressMs >= PROGRESS_STORE_INTERVAL_MS) {
                                lastStoredProgressMs = now
                                jobStore.update(jobId, ImportJobUpdate(
                                    currentPath = file.relativePath.value,
                                    downloadedBytes = counters.downloadedBytes + bytes,
                                ))
                            }
                            onProgress(
                                ImportProgress(
                                    currentPath = file.relativePath.value,
                                    completedFiles = counters.processedFiles,
                                    totalFiles = plan.files.size,
                                    downloadedBytes = counters.downloadedBytes + bytes,
                                    totalBytes = plan.knownTotalBytes,
                                ),
                            )
                        }
                    }
                }
                if (remoteSize != null && copiedBytes != remoteSize) {
                    throw PublicLinkException.Protocol("downloaded file size does not match source")
                }
                if (!verifier.verify(part, file.kind)) {
                    counters = counters.fileRejected()
                    jobStore.update(
                        jobId,
                        ImportJobUpdate(skippedFiles = counters.skippedFiles, downloadedBytes = counters.downloadedBytes),
                    )
                    onProgress(
                        ImportProgress(
                            currentPath = file.relativePath.value,
                            completedFiles = counters.processedFiles,
                            totalFiles = plan.files.size,
                            downloadedBytes = counters.downloadedBytes,
                            totalBytes = plan.knownTotalBytes,
                        ),
                    )
                    continue
                }
                val published = publishDownloadedFile(destination, parent, part, name, present?.uri)
                if (present != null) entriesOf(parent).remove(ImportNameKey.of(name))
                finished = true
                downloadedUris[file.relativePath.value] = published
                entriesOf(parent)[ImportNameKey.of(name)] = mutableListOf(
                    ImportEntry(name, published, file.source.sizeBytes),
                )
                counters = counters.fileDownloaded(copiedBytes)
                jobStore.update(
                    jobId,
                    ImportJobUpdate(
                        currentPath = file.relativePath.value,
                        downloadedFiles = counters.downloadedFiles,
                        skippedFiles = counters.skippedFiles,
                        downloadedBytes = counters.downloadedBytes,
                        totalFiles = plan.files.size,
                        totalBytes = plan.knownTotalBytes,
                    ),
                )
            } finally {
                if (!finished) {
                    withContext(NonCancellable) { destination.delete(part) }
                }
            }
        }

        val totalSkipped = counters.skippedFiles
        ensureNotCancelled(jobId)
        jobStore.update(jobId, ImportJobUpdate(status = ImportJobStatus.INDEXING))
        val scanResult = musicRepository.addFolder(Uri.parse(targetDir))
        ensureNotCancelled(jobId)
        musicRepository.addSourceLinks(scanResult.folderId, listOf(link))
        ensureNotCancelled(jobId)
        if (jobStore.get(jobId)?.origin == ImportOrigin.UPDATE) {
            val localSizes = mutableMapOf<String, Long>()
            downloadedUris.values.distinct().forEach { uri ->
                ensureNotCancelled(jobId)
                destination.sizeOf(uri)?.let { localSizes[uri] = it }
            }
            musicRepository.linkRemoteTracks(
                scanResult.folderId,
                plan.files.filter { it.kind == ImportFileKind.AUDIO },
                localSizes,
            )
        }
        ensureNotCancelled(jobId)
        val importedPlaylists = playlistImport.import(plan.files, downloadedUris)
        ensureNotCancelled(jobId)

        jobStore.update(
            jobId,
            ImportJobUpdate(
                status = if (totalSkipped > 0) ImportJobStatus.COMPLETED_WITH_ERRORS else ImportJobStatus.COMPLETED,
                destinationUri = targetDir,
                folderId = scanResult.folderId,
                addedTracks = scanResult.addedTracks,
                hasAudio = plan.files.any { it.kind == ImportFileKind.AUDIO },
                hasBpmmeta = plan.files.any { it.kind == ImportFileKind.SIDECAR && it.relativePath.value in downloadedUris },
                downloadedFiles = counters.downloadedFiles,
                skippedFiles = totalSkipped,
                upToDateFiles = counters.upToDateFiles,
            ),
        )
        if (totalSkipped > 0) return ImportOutcome.CompletedWithErrors
        return ImportOutcome.Success(
            folderId = scanResult.folderId,
            destinationUri = targetDir,
            downloadedFiles = counters.downloadedFiles,
            skippedFiles = totalSkipped,
            importedPlaylists = importedPlaylists,
            upToDateFiles = counters.upToDateFiles,
        )
    }

    private suspend fun ensureNotCancelled(jobId: ImportJobId) {
        currentCoroutineContext().ensureActive()
        if (jobStore.getStatus(jobId) in setOf(ImportJobStatus.CANCELLING, ImportJobStatus.CANCELLED)) {
            throw CancellationException("import cancelled")
        }
    }

    private fun mimeOf(file: PlannedFile): String = when (file.kind) {
        ImportFileKind.AUDIO -> file.source.mimeType?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg"
        ImportFileKind.SIDECAR -> "application/octet-stream"
        ImportFileKind.PLAYLIST -> "application/xspf+xml"
    }

    private companion object {
        const val CANCEL_CHECK_INTERVAL_MS = 500L
        const val PROGRESS_STORE_INTERVAL_MS = 1_000L
    }
}
