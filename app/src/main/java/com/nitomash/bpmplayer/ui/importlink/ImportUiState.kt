package com.nitomash.bpmplayer.ui.importlink

import androidx.annotation.StringRes
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.domain.linkimport.AppLibraryRoot
import com.nitomash.bpmplayer.domain.linkimport.ImportJobState
import com.nitomash.bpmplayer.domain.linkimport.ImportPreview

data class UpdateLinkState(
    val link: String,
    val preview: ImportPreview? = null,
    val jobState: ImportJobState? = null,
    val sourceName: String? = null,
)

enum class ImportFormMode { NEW, COLLECTION, UPDATE }

data class ImportUiState(
    val loaded: Boolean = false,
    val mode: ImportFormMode = ImportFormMode.NEW,
    val folderDisplayName: String? = null,
    val link: String = "",
    val folderName: String = "",
    val root: AppLibraryRoot? = null,
    val sourceName: String? = null,
    val preview: ImportPreview? = null,
    val isSidecar: Boolean = false,
    val folders: List<FolderEntity> = emptyList(),
    val selectedFolderId: Long? = null,
    val updateLinks: List<UpdateLinkState> = emptyList(),
    val jobState: ImportJobState? = null,
    val isInspecting: Boolean = false,
    val isStarting: Boolean = false,
    val isCancelling: Boolean = false,
    val isOfflineOperation: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
    val errorMessage: String? = null,
) {
    val isUpdateMode: Boolean get() = mode == ImportFormMode.UPDATE
    val isCollectionMode: Boolean get() = mode == ImportFormMode.COLLECTION
    val canEdit: Boolean get() = !isRunning && !isStarting && !isCancelling
    val showCancel: Boolean get() = isRunning || isStarting || isCancelling

    fun queued(indices: Set<Int>): ImportUiState = copy(
        isInspecting = false,
        isStarting = false,
        updateLinks = updateLinks.mapIndexed { index, item ->
            if (index in indices) item.copy(jobState = ImportJobState.Queued) else item
        },
    )

    val isRunning: Boolean
        get() = if (isUpdateMode || isCollectionMode) {
            updateLinks.any { it.jobState.isActive() }
        } else {
            jobState.isActive()
        }

    val canStart: Boolean
        get() = canEdit && !isInspecting && root != null && sourceName != null &&
            link.isNotBlank() && !jobState.canResume() &&
            (!isSidecar || selectedFolderId != null)

    val canResume: Boolean
        get() = canEdit && !isInspecting && root != null &&
            (link.isNotBlank() || isOfflineOperation) && jobState.canResume()

    val canStartCollection: Boolean
        get() = canEdit && !isInspecting && root != null && sourceName != null &&
            (isSidecar || folderName.isNotBlank()) && updateLinks.isNotEmpty() &&
            updateLinks.all { it.link.isNotBlank() && !it.sourceName.isNullOrBlank() } &&
            (!isSidecar || selectedFolderId != null)

    val canAddOnlineCollection: Boolean
        get() = canEdit && !isInspecting && root != null && (!isSidecar || selectedFolderId != null) && when {
            isCollectionMode -> updateLinks.isNotEmpty() && updateLinks.all { item ->
                item.link.isNotBlank() && !item.sourceName.isNullOrBlank()
            }

            else -> link.isNotBlank() && !sourceName.isNullOrBlank()
        }
}

internal fun ImportJobState?.isActive(): Boolean = when (this) {
    null,
    is ImportJobState.Completed,
    is ImportJobState.CompletedWithErrors,
    is ImportJobState.Cancelled,
    is ImportJobState.Failed,
    -> false

    is ImportJobState.Queued,
    is ImportJobState.Planning,
    is ImportJobState.Downloading,
    is ImportJobState.Indexing,
    is ImportJobState.Cancelling,
    -> true
}

internal fun ImportJobState?.canResume(): Boolean = this is ImportJobState.Cancelled || this is ImportJobState.Failed || this is ImportJobState.CompletedWithErrors
