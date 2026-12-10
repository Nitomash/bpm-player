package com.nitomash.bpmplayer.domain.linkimport

@JvmInline
value class ImportJobId(val value: String)

enum class ImportOrigin { NEW, COLLECTION, UPDATE, OFFLINE }

data class ImportRequest(
    val link: String,
    val targetFolderName: String?,
    val targetDirectoryUri: String? = null,
    val online: Boolean = false,
    val offlineTrackId: Long? = null,
    val operationId: String? = null,
    val sourceIndex: Int? = null,
    val origin: ImportOrigin = ImportOrigin.NEW,
)

data class ResolvedImportName(
    val name: String,
    val isSidecar: Boolean,
)

data class ImportPreview(
    val sourceKind: ImportSourceKind,
    val sourceName: String,
    val providerId: String,
    val supportedFileCount: Int,
    val unsupportedFileCount: Int,
    val knownTotalBytes: Long?,
    val directoriesCount: Int,
    val isSidecarOnly: Boolean,
)

enum class ImportJobStatus {
    QUEUED,
    PLANNING,
    DOWNLOADING,
    INDEXING,
    CANCELLING,
    COMPLETED,
    COMPLETED_WITH_ERRORS,
    CANCELLED,
    FAILED,
}

data class ImportJobDetails(
    val sourceName: String?,
    val state: ImportJobState,
)

sealed interface ImportJobState {
    data object Queued : ImportJobState
    data class Planning(val sourceName: String?) : ImportJobState
    data class Downloading(
        val currentPath: String,
        val completedFiles: Int,
        val totalFiles: Int,
        val downloadedBytes: Long,
        val totalBytes: Long?,
    ) : ImportJobState

    data class Indexing(val destinationName: String) : ImportJobState
    data object Cancelling : ImportJobState
    data class Completed(
        val folderId: Long,
        val destinationUri: String,
        val downloadedFiles: Int,
        val skippedFiles: Int,
        val upToDateFiles: Int,
        val totalFiles: Int,
        val addedTracks: Int = 0,
        val hasAudio: Boolean? = null,
        val hasBpmmeta: Boolean = false,
    ) : ImportJobState

    data class Cancelled(
        val downloadedFiles: Int,
        val skippedFiles: Int,
    ) : ImportJobState

    data class CompletedWithErrors(
        val downloadedFiles: Int,
        val skippedFiles: Int,
        val upToDateFiles: Int,
        val addedTracks: Int = 0,
        val hasAudio: Boolean? = null,
        val hasBpmmeta: Boolean = false,
    ) : ImportJobState

    data class Failed(
        val message: String,
        val downloadedFiles: Int,
        val skippedFiles: Int,
    ) : ImportJobState
}

data class ImportProgress(
    val currentPath: String,
    val completedFiles: Int,
    val totalFiles: Int,
    val downloadedBytes: Long,
    val totalBytes: Long?,
)

sealed interface ImportOutcome {
    data class Success(
        val folderId: Long,
        val destinationUri: String,
        val downloadedFiles: Int,
        val skippedFiles: Int,
        val importedPlaylists: Int,
        val upToDateFiles: Int = 0,
    ) : ImportOutcome

    data object Cancelled : ImportOutcome

    data object CompletedWithErrors : ImportOutcome

    data class Failed(val error: Throwable) : ImportOutcome
}
