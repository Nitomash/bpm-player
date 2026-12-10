package com.nitomash.bpmplayer.data.linkimport

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.nitomash.bpmplayer.domain.linkimport.ImportFileKind
import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobSnapshot
import com.nitomash.bpmplayer.domain.linkimport.ImportJobState
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStore
import com.nitomash.bpmplayer.domain.linkimport.ImportJobUpdate
import com.nitomash.bpmplayer.domain.linkimport.ImportLimits
import com.nitomash.bpmplayer.domain.linkimport.ImportPlanBuilder
import com.nitomash.bpmplayer.domain.linkimport.ImportPreview
import com.nitomash.bpmplayer.domain.linkimport.ImportRequest
import com.nitomash.bpmplayer.domain.linkimport.currentOperationAttempt
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkException
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkImportUseCase
import com.nitomash.bpmplayer.domain.linkimport.PublicLinkProviderRegistry
import com.nitomash.bpmplayer.domain.linkimport.RemoteFile
import com.nitomash.bpmplayer.domain.linkimport.ResolvedImportName
import com.nitomash.bpmplayer.domain.linkimport.SupportedImportFormats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PublicLinkImportUseCaseImpl @Inject constructor(
    private val providers: PublicLinkProviderRegistry,
    private val planBuilder: ImportPlanBuilder,
    private val jobStore: ImportJobStore,
    private val workManager: WorkManager,
    private val limits: ImportLimits,
    private val executions: ImportExecutionTracker,
) : PublicLinkImportUseCase {

    override suspend fun resolveName(link: String): ResolvedImportName {
        val provider = providers.find(link) ?: throw PublicLinkException.UnsupportedLink
        val source = provider.inspect(link)
        val isSidecar = source is RemoteFile &&
            SupportedImportFormats.classify(source.displayName, source.mimeType) == ImportFileKind.SIDECAR
        return ResolvedImportName(source.displayName, isSidecar)
    }

    override suspend fun inspect(link: String): ImportPreview {
        val provider = providers.find(link) ?: throw PublicLinkException.UnsupportedLink
        val source = provider.inspect(link)
        val plan = planBuilder.build(source, limits)
        return ImportPreview(
            sourceKind = plan.sourceKind,
            sourceName = plan.sourceName,
            providerId = provider.id,
            supportedFileCount = plan.supportedFileCount,
            unsupportedFileCount = plan.unsupportedFileCount,
            knownTotalBytes = plan.knownTotalBytes,
            directoriesCount = plan.directories.size,
            isSidecarOnly = plan.isSidecarOnly,
        )
    }

    override suspend fun enqueue(request: ImportRequest): ImportJobId {
        return enqueueChain(listOf(request)).single()
    }

    override suspend fun enqueueChain(requests: List<ImportRequest>): List<ImportJobId> {
        if (requests.isEmpty()) return emptyList()
        val chainId = UUID.randomUUID().toString()

        try {
            val registered = requests.mapIndexed { index, original ->
                val request = original.copy(operationId = original.operationId ?: chainId, sourceIndex = original.sourceIndex ?: index)
                newJobId() to request
            }
            jobStore.createRequests(chainId, registered)
            val work = registered.map { (id, request) -> createWork(id, request) }
            var continuation = workManager.beginUniqueWork(
                chainId,
                ExistingWorkPolicy.KEEP,
                work.first(),
            )
            work.drop(1).forEach { next -> continuation = continuation.then(next) }
            continuation.enqueue().await()

            return registered.map { it.first }
        } catch (error: Throwable) {

            withContext(NonCancellable) {
                workManager.cancelUniqueWork(chainId).await()
                jobStore.finishActiveChain(chainId, ImportJobStatus.FAILED, error.message)
            }
            throw error
        }
    }

    private fun newJobId(): ImportJobId = ImportJobId(UUID.randomUUID().toString())

    private fun createWork(jobId: ImportJobId, request: ImportRequest) =
        OneTimeWorkRequestBuilder<ImportWorker>()
            .setInputData(
                workDataOf(
                    ImportWorker.KEY_JOB_ID to jobId.value,
                    ImportWorker.KEY_FOLDER_NAME to request.targetFolderName,
                    ImportWorker.KEY_TARGET_DIR to request.targetDirectoryUri,
                    ImportWorker.KEY_ONLINE to request.online,
                    ImportWorker.KEY_OFFLINE_TRACK_ID to (request.offlineTrackId ?: 0L),
                ),
            )
            .build()

    override suspend fun cancel(jobId: ImportJobId) {
        val requested = jobStore.get(jobId) ?: return
        val job = currentOperationAttempt(requested, jobStore.chain(requested.operationId))

        jobStore.requestCancellation(job.chainId)
        val jobIds = jobStore.chain(job.operationId).filter { it.chainId == job.chainId }.map { it.id } + job.id
        workManager.cancelUniqueWork(job.chainId).await()
        executions.awaitStopped(jobIds.distinct())

        jobStore.cancelActiveChain(job.chainId)
    }

    override suspend fun resume(jobId: ImportJobId?): ImportJobSnapshot? {
        val requested = (if (jobId != null) jobStore.get(jobId) else jobStore.active()) ?: return null
        val job = if (jobId == null) requested else currentOperationAttempt(requested, jobStore.chain(requested.operationId))
        if (job.status == ImportJobStatus.CANCELLING) {
            cancel(job.id)
            return jobStore.get(job.id) ?: job
        }
        if (job.status !in ACTIVE_STATUSES) return job
        val status = runCatching {
            recoveryStatus(
                workManager.getWorkInfosForUniqueWorkFlow(job.chainId)
                    .first()
                    .map { it.state.toImportWorkState() },
            )
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            return job
        } ?: return job

        jobStore.finishActiveChain(
            job.chainId,
            status,
            if (status == ImportJobStatus.FAILED) MISSING_WORK_MESSAGE else null,
        )
        return jobStore.get(job.id) ?: job
    }

    override fun observe(jobId: ImportJobId): Flow<ImportJobState> =
        jobStore.observe(jobId).filterNotNull().map(::toState)

    override fun observeDetails(jobId: ImportJobId): Flow<com.nitomash.bpmplayer.domain.linkimport.ImportJobDetails> =
        jobStore.observe(jobId).filterNotNull().map { snapshot ->
            com.nitomash.bpmplayer.domain.linkimport.ImportJobDetails(snapshot.sourceName, toState(snapshot))
        }

    override suspend fun chain(jobId: ImportJobId): List<ImportJobSnapshot> {
        val job = jobStore.get(jobId) ?: return emptyList()
        return jobStore.chain(job.operationId)
    }

    private fun toState(snapshot: ImportJobSnapshot): ImportJobState = when (snapshot.status) {
        ImportJobStatus.QUEUED -> ImportJobState.Queued
        ImportJobStatus.PLANNING -> ImportJobState.Planning(snapshot.sourceName)
        ImportJobStatus.DOWNLOADING -> ImportJobState.Downloading(
            currentPath = snapshot.currentPath.orEmpty(),
            completedFiles = snapshot.completedFiles,
            totalFiles = snapshot.totalFiles,
            downloadedBytes = snapshot.downloadedBytes,
            totalBytes = snapshot.totalBytes,
        )

        ImportJobStatus.INDEXING -> ImportJobState.Indexing(snapshot.destinationUri.orEmpty())
        ImportJobStatus.CANCELLING -> ImportJobState.Cancelling
        ImportJobStatus.COMPLETED -> ImportJobState.Completed(
            folderId = snapshot.folderId,
            destinationUri = snapshot.destinationUri.orEmpty(),
            downloadedFiles = snapshot.downloadedFiles,
            skippedFiles = snapshot.skippedFiles,
            upToDateFiles = snapshot.upToDateFiles,
            totalFiles = snapshot.totalFiles,
            addedTracks = snapshot.addedTracks,
            hasAudio = snapshot.hasAudio,
            hasBpmmeta = snapshot.hasBpmmeta,
        )

        ImportJobStatus.COMPLETED_WITH_ERRORS -> ImportJobState.CompletedWithErrors(
            snapshot.downloadedFiles, snapshot.skippedFiles, snapshot.upToDateFiles, snapshot.addedTracks,
            snapshot.hasAudio, snapshot.hasBpmmeta,
        )

        ImportJobStatus.CANCELLED -> ImportJobState.Cancelled(
            snapshot.downloadedFiles,
            snapshot.skippedFiles,
        )

        ImportJobStatus.FAILED -> ImportJobState.Failed(
            snapshot.errorMessage ?: "Unknown error",
            snapshot.downloadedFiles,
            snapshot.skippedFiles,
        )
    }

    private fun WorkInfo.State.toImportWorkState(): ImportWorkState = when (this) {
        WorkInfo.State.ENQUEUED -> ImportWorkState.ENQUEUED
        WorkInfo.State.RUNNING -> ImportWorkState.RUNNING
        WorkInfo.State.BLOCKED -> ImportWorkState.BLOCKED
        WorkInfo.State.SUCCEEDED -> ImportWorkState.SUCCEEDED
        WorkInfo.State.FAILED -> ImportWorkState.FAILED
        WorkInfo.State.CANCELLED -> ImportWorkState.CANCELLED
    }

    private companion object {
        val ACTIVE_STATUSES = setOf(
            ImportJobStatus.QUEUED,
            ImportJobStatus.PLANNING,
            ImportJobStatus.DOWNLOADING,
            ImportJobStatus.INDEXING,
            ImportJobStatus.CANCELLING,
        )
        const val MISSING_WORK_MESSAGE = "Задача импорта больше не существует"
    }
}
