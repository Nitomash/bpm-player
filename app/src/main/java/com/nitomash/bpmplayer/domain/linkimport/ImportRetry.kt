package com.nitomash.bpmplayer.domain.linkimport

fun currentOperationAttempt(requested: ImportJobSnapshot, jobs: List<ImportJobSnapshot>): ImportJobSnapshot {
    val operation = jobs.filter { it.operationId == requested.operationId }
    return operation.firstOrNull { it.status in ACTIVE_IMPORT_STATUSES }
        ?: operation.firstOrNull { it.sourceIndex == requested.sourceIndex }
        ?: requested
}

private val ACTIVE_IMPORT_STATUSES = setOf(
    ImportJobStatus.QUEUED,
    ImportJobStatus.PLANNING,
    ImportJobStatus.DOWNLOADING,
    ImportJobStatus.INDEXING,
    ImportJobStatus.CANCELLING,
)

fun retryRequests(jobs: List<ImportJobSnapshot>): List<Pair<Int, ImportRequest>>? {
    val remaining = jobs.withIndex().filter { it.value.status != ImportJobStatus.COMPLETED }
    if (remaining.isEmpty() || remaining.any { it.value.link.isNullOrBlank() && it.value.offlineTrackId == null }) return null
    return remaining.map { (index, job) ->
        index to ImportRequest(job.link.orEmpty(), job.targetFolderName, job.targetDirectoryUri, job.online, job.offlineTrackId, job.operationId, job.sourceIndex, job.origin)
    }
}

fun retryFormIndices(pendingIndices: List<Int>, operationIndices: List<Int>): List<Int> =
    pendingIndices.map { operationIndices.getOrElse(it) { it } }
