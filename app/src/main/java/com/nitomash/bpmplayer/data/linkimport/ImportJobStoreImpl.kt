package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.data.db.dao.ImportJobDao
import com.nitomash.bpmplayer.data.db.BpmDatabase
import androidx.room.withTransaction
import com.nitomash.bpmplayer.data.db.entity.ImportJobEntity
import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobSnapshot
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStore
import com.nitomash.bpmplayer.domain.linkimport.ImportJobUpdate
import com.nitomash.bpmplayer.domain.linkimport.ImportRequest
import com.nitomash.bpmplayer.domain.linkimport.ImportOrigin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImportJobStoreImpl @Inject constructor(
    private val dao: ImportJobDao,
    private val database: BpmDatabase,
) : ImportJobStore {

    override suspend fun create(jobId: ImportJobId, chainId: String, link: String, targetFolderName: String?) {
        createRequest(jobId, chainId, ImportRequest(link, targetFolderName))
    }

    override suspend fun createRequest(jobId: ImportJobId, chainId: String, request: ImportRequest) {
        val now = System.currentTimeMillis()
        dao.upsert(
            ImportJobEntity(
                id = jobId.value,
                chainId = chainId,
                operationId = request.operationId ?: chainId,
                sourceIndex = request.sourceIndex ?: 0,
                origin = request.origin.name,
                sourceLink = request.link,
                online = request.online,
                targetDirectoryUri = request.targetDirectoryUri,
                offlineTrackId = request.offlineTrackId,
                providerId = null,
                targetFolderName = request.targetFolderName,
                destinationUri = null,
                folderId = 0L,
                status = ImportJobStatus.QUEUED.name,
                sourceName = null,
                currentPath = null,
                createdAtMs = now,
                updatedAtMs = now,
                downloadedFiles = 0,
                skippedFiles = 0,
                upToDateFiles = 0,
                downloadedBytes = 0L,
                totalFiles = 0,
                totalBytes = null,
                errorMessage = null,
            ),
        )
    }

    override suspend fun createRequests(chainId: String, requests: List<Pair<ImportJobId, ImportRequest>>) {
        database.withTransaction {
            requests.forEach { (id, request) -> createRequest(id, chainId, request) }
        }
    }

    override suspend fun get(jobId: ImportJobId): ImportJobSnapshot? =
        dao.get(jobId.value)?.let(::toSnapshot)

    override suspend fun active(): ImportJobSnapshot? = dao.active()?.let(::toSnapshot)

    override suspend fun chain(chainId: String): List<ImportJobSnapshot> = dao.chain(chainId).map(::toSnapshot)

    override suspend fun getStatus(jobId: ImportJobId): ImportJobStatus? =
        dao.get(jobId.value)?.status?.let { value ->
            runCatching { ImportJobStatus.valueOf(value) }.getOrNull()
        }

    override suspend fun getLink(jobId: ImportJobId): String? = dao.get(jobId.value)?.sourceLink

    override suspend fun update(jobId: ImportJobId, update: ImportJobUpdate) = database.withTransaction {
        val current = dao.get(jobId.value) ?: return@withTransaction
        if (current.status in TERMINAL_STATUSES || current.status == ImportJobStatus.CANCELLING.name) {

            return@withTransaction
        }
        val status = update.status?.name ?: current.status

        dao.upsert(
            current.copy(
                status = status,
                sourceName = update.sourceName ?: current.sourceName,
                destinationUri = update.destinationUri ?: current.destinationUri,
                folderId = update.folderId ?: current.folderId,
                currentPath = update.currentPath ?: current.currentPath,
                addedTracks = update.addedTracks ?: current.addedTracks,
                hasAudio = update.hasAudio ?: current.hasAudio,
                hasBpmmeta = update.hasBpmmeta ?: current.hasBpmmeta,
                downloadedFiles = update.downloadedFiles ?: current.downloadedFiles,
                skippedFiles = update.skippedFiles ?: current.skippedFiles,
                upToDateFiles = update.upToDateFiles ?: current.upToDateFiles,
                downloadedBytes = update.downloadedBytes ?: current.downloadedBytes,
                totalFiles = update.totalFiles ?: current.totalFiles,
                totalBytes = update.totalBytes ?: current.totalBytes,
                errorMessage = update.errorMessage ?: current.errorMessage,
                sourceLink = if (update.clearLink) null else current.sourceLink,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    override suspend fun requestCancellation(chainId: String) {

        dao.requestCancellation(chainId, System.currentTimeMillis())
    }

    override suspend fun cancelActiveChain(chainId: String) {

        dao.cancelActiveChain(chainId, System.currentTimeMillis())
    }

    override suspend fun finishActiveChain(chainId: String, status: ImportJobStatus, message: String?) {
        require(status == ImportJobStatus.CANCELLED || status == ImportJobStatus.FAILED)

        dao.finishActiveChain(chainId, status.name, message, System.currentTimeMillis())
    }

    override fun observe(jobId: ImportJobId): Flow<ImportJobSnapshot?> =
        dao.observe(jobId.value).map { entity -> entity?.let(::toSnapshot) }

    private companion object {
        val TERMINAL_STATUSES = setOf(
            ImportJobStatus.COMPLETED.name,
            ImportJobStatus.COMPLETED_WITH_ERRORS.name,
            ImportJobStatus.CANCELLED.name,
            ImportJobStatus.FAILED.name,
        )
    }

    private fun toSnapshot(entity: ImportJobEntity) = ImportJobSnapshot(
        id = ImportJobId(entity.id),
        chainId = entity.chainId,
        link = entity.sourceLink,
        targetFolderName = entity.targetFolderName,
        status = runCatching { ImportJobStatus.valueOf(entity.status) }
            .getOrDefault(ImportJobStatus.FAILED),
        sourceName = entity.sourceName,
        destinationUri = entity.destinationUri,
        folderId = entity.folderId,
        currentPath = entity.currentPath,
        completedFiles = entity.downloadedFiles + entity.upToDateFiles + entity.skippedFiles,
        totalFiles = entity.totalFiles,
        downloadedBytes = entity.downloadedBytes,
        totalBytes = entity.totalBytes,
        addedTracks = entity.addedTracks,
        hasAudio = entity.hasAudio,
        hasBpmmeta = entity.hasBpmmeta,
        downloadedFiles = entity.downloadedFiles,
        skippedFiles = entity.skippedFiles,
        upToDateFiles = entity.upToDateFiles,
        online = entity.online,
        targetDirectoryUri = entity.targetDirectoryUri,
        offlineTrackId = entity.offlineTrackId,
        operationId = entity.operationId,
        sourceIndex = entity.sourceIndex,
        origin = runCatching { ImportOrigin.valueOf(entity.origin) }.getOrDefault(ImportOrigin.NEW),
        errorMessage = entity.errorMessage,
    )
}
