package com.nitomash.bpmplayer.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.music.collectionDisplayPath

@Composable
fun FolderMultiSelector(
    folders: List<FolderEntity>,
    rootName: String?,
    allSelected: Boolean,
    selectedIds: Set<Long>,
    onAllSelected: () -> Unit,
    onToggleFolder: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    MultiSelectDropdown(
        label = stringResource(R.string.playlist_folders_label),
        allLabel = stringResource(R.string.playlist_folders_all),
        emptyLabel = stringResource(R.string.playlist_folders_empty),
        options = remember(folders, rootName) {
            folders.map { MultiSelectOption(it.id, collectionDisplayPath(rootName, it.storagePath)) }
        },
        allSelected = allSelected,
        selectedIds = selectedIds,
        onAllSelected = onAllSelected,
        onToggleOption = onToggleFolder,
        modifier = modifier,
    )
}
