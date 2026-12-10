package com.nitomash.bpmplayer.data.linkimport

import android.content.Context
import android.widget.Toast
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.domain.linkimport.ImportJobId
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus
import com.nitomash.bpmplayer.domain.linkimport.ImportJobStore
import com.nitomash.bpmplayer.domain.linkimport.ImportJobUpdate
import com.nitomash.bpmplayer.domain.linkimport.ImportOutcome
import com.nitomash.bpmplayer.data.music.OfflineTrackRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import androidx.hilt.work.HiltWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

@HiltWorker
class ImportWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted params: WorkerParameters,
    private val orchestrator: ImportOrchestrator,
    private val onlineCollections: OnlineCollectionRepository,
    private val offlineTracks: OfflineTrackRepository,
    private val jobStore: ImportJobStore,
    private val notifier: ImportNotifier,
    private val executions: ImportExecutionTracker,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID)?.let(::ImportJobId)
            ?: return Result.failure()
        val execution = executions.start(jobId)

        val folderName = inputData.getString(KEY_FOLDER_NAME)
        val targetDir = inputData.getString(KEY_TARGET_DIR)

        var lastNotificationMs = 0L
        var lastProgressMs = 0L
        return try {
            val status = jobStore.getStatus(jobId)
            if (!canExecuteImport(status)) {

                return Result.failure()
            }
            setForeground(
                notifier.foregroundInfo(
                    jobId = jobId,
                    title = context.getString(R.string.import_notification_title),
                    text = context.getString(R.string.import_notification_preparing),
                    progress = 0,
                    max = 0,
                    indeterminate = true,
                ),
            )
            val offlineTrackId = inputData.getLong(KEY_OFFLINE_TRACK_ID, 0L)
            val operationId = jobStore.get(jobId)?.operationId?.takeIf { it.isNotBlank() } ?: jobId.value
            if (offlineTrackId > 0) {
                jobStore.update(jobId, ImportJobUpdate(status = ImportJobStatus.DOWNLOADING, totalFiles = 1))
                check(offlineTracks.download(offlineTrackId, operationId) { name, bytes, total ->
                    val now = System.currentTimeMillis()
                    if (bytes == 0L || now - lastProgressMs >= PROGRESS_INTERVAL_MS) {
                        lastProgressMs = now
                        jobStore.update(jobId, ImportJobUpdate(currentPath = name, downloadedBytes = bytes, totalBytes = total))
                    }
                    if (now - lastNotificationMs >= NOTIFICATION_INTERVAL_MS) {
                        lastNotificationMs = now
                        setForeground(
                            notifier.foregroundInfo(
                                jobId = jobId,
                                title = context.getString(R.string.import_notification_title),
                                text = name,
                                progress = 0,
                                max = 1,
                                indeterminate = true,
                            ),
                        )
                    }
                }) { "offline download failed" }
                jobStore.update(jobId, ImportJobUpdate(status = ImportJobStatus.COMPLETED, downloadedFiles = 1, totalFiles = 1))

                return Result.success()
            }
            val link = jobStore.getLink(jobId) ?: error("missing link")
            if (inputData.getBoolean(KEY_ONLINE, false)) {
                jobStore.update(jobId, ImportJobUpdate(status = ImportJobStatus.PLANNING))
                val result = onlineCollections.add(link, folderName.orEmpty(), operationId) { sourceName ->
                    jobStore.update(jobId, ImportJobUpdate(sourceName = sourceName))
                }
                jobStore.update(jobId, ImportJobUpdate(
                    status = ImportJobStatus.COMPLETED,
                    folderId = result.folderId,
                    addedTracks = result.addedTracks,
                    hasAudio = result.hasAudio,
                    hasBpmmeta = result.hasBpmmeta,
                ))

                return Result.success(workDataOf(KEY_FOLDER_ID to result.folderId))
            }
            val outcome = orchestrator.run(jobId, link, folderName, targetDir) { progress ->
                val now = System.currentTimeMillis()
                if (now - lastProgressMs >= PROGRESS_INTERVAL_MS) {
                    lastProgressMs = now
                    setProgress(
                        workDataOf(
                            KEY_CURRENT_PATH to progress.currentPath,
                            KEY_COMPLETED to progress.completedFiles,
                            KEY_TOTAL to progress.totalFiles,
                        ),
                    )
                }
                if (now - lastNotificationMs >= NOTIFICATION_INTERVAL_MS) {
                    lastNotificationMs = now
                    setForeground(
                        notifier.foregroundInfo(
                            jobId = jobId,
                            title = context.getString(R.string.import_notification_title),
                            text = progress.currentPath,
                            progress = progress.completedFiles,
                            max = progress.totalFiles,
                            indeterminate = false,
                        ),
                    )
                }
            }
            when (outcome) {
                is ImportOutcome.Success -> {

                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, R.string.import_complete, Toast.LENGTH_SHORT).show()
                    }
                    Result.success(
                        workDataOf(
                            KEY_FOLDER_ID to outcome.folderId,
                            KEY_DOWNLOADED to outcome.downloadedFiles,
                            KEY_PLAYLISTS to outcome.importedPlaylists,
                        ),
                    )
                }

                ImportOutcome.CompletedWithErrors -> {

                    Result.success()
                }
                ImportOutcome.Cancelled -> Result.failure()
                is ImportOutcome.Failed -> {
                    markFailed(jobId, outcome.error)
                    Result.success()
                }
            }
        } catch (e: CancellationException) {

            throw e
        } catch (e: Exception) {

            withContext(NonCancellable) {
                markFailed(jobId, e)
            }
            Result.success()
        } finally {
            executions.finish(jobId, execution)
        }
    }

    private suspend fun markFailed(jobId: ImportJobId, error: Throwable) {
        jobStore.update(jobId, ImportJobUpdate(status = ImportJobStatus.FAILED, errorMessage = error.message))
    }

    companion object {
        const val KEY_JOB_ID = "job_id"
        const val KEY_FOLDER_NAME = "folder_name"
        const val KEY_TARGET_DIR = "target_dir"
        const val KEY_ONLINE = "online"
        const val KEY_OFFLINE_TRACK_ID = "offline_track_id"
        const val KEY_ERROR = "error"
        const val KEY_CURRENT_PATH = "current_path"
        const val KEY_COMPLETED = "completed"
        const val KEY_TOTAL = "total"
        const val KEY_FOLDER_ID = "folder_id"
        const val KEY_DOWNLOADED = "downloaded"
        const val KEY_PLAYLISTS = "playlists"

        private const val NOTIFICATION_INTERVAL_MS = 1_000L
        private const val PROGRESS_INTERVAL_MS = 1_000L
    }
}
