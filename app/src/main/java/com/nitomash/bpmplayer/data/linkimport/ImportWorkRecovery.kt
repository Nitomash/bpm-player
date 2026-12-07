package com.nitomash.bpmplayer.data.linkimport

import com.nitomash.bpmplayer.domain.linkimport.ImportJobStatus

internal fun canExecuteImport(status: ImportJobStatus?): Boolean = when (status) {
    ImportJobStatus.QUEUED,
    ImportJobStatus.PLANNING,
    ImportJobStatus.DOWNLOADING,
    ImportJobStatus.INDEXING,
    -> true

    ImportJobStatus.CANCELLING,
    ImportJobStatus.CANCELLED,
    ImportJobStatus.COMPLETED,
    ImportJobStatus.COMPLETED_WITH_ERRORS,
    ImportJobStatus.FAILED,
    null,
    -> false
}

internal enum class ImportWorkState {
    ENQUEUED,
    RUNNING,
    BLOCKED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
}

internal fun ImportWorkState.isActive(): Boolean = when (this) {
    ImportWorkState.ENQUEUED,
    ImportWorkState.RUNNING,
    ImportWorkState.BLOCKED,
    -> true

    ImportWorkState.SUCCEEDED,
    ImportWorkState.FAILED,
    ImportWorkState.CANCELLED,
    -> false
}

internal fun recoveryStatus(workStates: Collection<ImportWorkState>): ImportJobStatus? {
    if (workStates.any(ImportWorkState::isActive)) return null
    return when {
        ImportWorkState.FAILED in workStates -> ImportJobStatus.FAILED
        ImportWorkState.CANCELLED in workStates -> ImportJobStatus.CANCELLED
        else -> ImportJobStatus.FAILED
    }
}
