package com.nitomash.bpmplayer.ui.importlink

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.ui.common.tempoStringResource
import com.nitomash.bpmplayer.data.db.entity.FolderEntity
import com.nitomash.bpmplayer.data.music.collectionDisplayPath
import com.nitomash.bpmplayer.domain.linkimport.ImportJobState
import com.nitomash.bpmplayer.domain.sharing.CollectionShareLinks
import com.nitomash.bpmplayer.ui.common.CompactOutlinedTextField
import com.nitomash.bpmplayer.ui.common.LoadingPlaceholder

const val IMPORT_ROUTE = "import"
const val IMPORT_ARG_JOB_ID = "jobId"
const val IMPORT_ARG_FOLDER_ID = "folderId"
const val IMPORT_ARG_LINKS = "links"
const val IMPORT_ROUTE_PATTERN =
    "$IMPORT_ROUTE?$IMPORT_ARG_JOB_ID={$IMPORT_ARG_JOB_ID}&" +
        "$IMPORT_ARG_FOLDER_ID={$IMPORT_ARG_FOLDER_ID}&$IMPORT_ARG_LINKS={$IMPORT_ARG_LINKS}"

fun importRoute(
    jobId: String? = null,
    folderId: Long? = null,
    links: List<String> = emptyList(),
): String {
    val params = buildList {
        jobId?.takeIf { it.isNotBlank() }?.let { add("$IMPORT_ARG_JOB_ID=$it") }
        folderId?.takeIf { it > 0 }?.let { add("$IMPORT_ARG_FOLDER_ID=$it") }
        if (links.isNotEmpty()) add("$IMPORT_ARG_LINKS=${CollectionShareLinks.encode(links)}")
    }
    return if (params.isEmpty()) IMPORT_ROUTE else "$IMPORT_ROUTE?${params.joinToString("&")}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    showLinkHandlingHint: Boolean,
    linkHandlingHintDismissed: Boolean,
    collectionRequest: ImportOpenRequest?,
    onCollectionRequestHandled: (Long) -> Unit,
    onOpenLinkHandlingSettings: () -> Unit,
    onDismissLinkHandlingHint: () -> Unit,
    onBack: () -> Unit,
    viewModel: ImportViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) viewModel.onRootPicked(uri)
    }

    LaunchedEffect(collectionRequest?.id) {
        val request = collectionRequest ?: return@LaunchedEffect
        viewModel.openSharedCollection(request.links)
        onCollectionRequestHandled(request.id)
    }

    LaunchedEffect(viewModel) {
        viewModel.busyEvents.collect {
            Toast.makeText(context, R.string.import_busy, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (showLinkHandlingHint && !linkHandlingHintDismissed) {
        AlertDialog(
            onDismissRequest = onDismissLinkHandlingHint,
            title = { Text(stringResource(R.string.link_handling_hint_title)) },
            text = { Text(stringResource(R.string.link_handling_hint_message)) },
            confirmButton = {
                TextButton(onClick = onOpenLinkHandlingSettings) {
                    Text(stringResource(R.string.link_handling_hint_open_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissLinkHandlingHint) {
                    Text(stringResource(R.string.link_handling_hint_later))
                }
            },
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
        ),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            if (state.isUpdateMode) R.string.import_update_title else R.string.import_title,
                        ),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (!state.loaded) {
            LoadingPlaceholder(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.isUpdateMode) {
                item(key = "update_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        state.folderDisplayName?.let { name ->
                            Text(
                                text = stringResource(R.string.import_update_folder, name),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RootInfoRow(
                                    rootName = state.root?.displayName
                                        ?: stringResource(R.string.import_root_not_selected),
                                    canChange = false,
                                    onChange = {},
                                )
                            }
                        }
                        ErrorText(state)
                        if (state.isInspecting) {
                            Text(stringResource(R.string.import_checking))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        ImportOperationButton(state, viewModel::cancelAll, viewModel::resumeAll)
                    }
                }
                itemsIndexed(
                    items = state.updateLinks,
                    key = { index, _ -> "update-link-$index" },
                ) { index, item ->
                    UpdateLinkCard(item = item, index = index)
                }
            } else if (state.isCollectionMode) {
                item(key = "collection_content") {
                    CollectionImportContent(
                        state = state,
                        onFolderNameChange = viewModel::onFolderNameChange,
                        onTargetFolderPicked = viewModel::onTargetFolderPicked,
                        onRootPicked = { treeLauncher.launch(null) },
                        onStart = viewModel::startCollection,
                        onAddOnline = viewModel::addOnlineCollectionFromSharedLink,
                        onCancel = viewModel::cancelAll,
                        onResume = viewModel::resumeAll,
                    )
                }
                itemsIndexed(
                    items = state.updateLinks,
                    key = { index, _ -> "collection-link-$index" },
                ) { index, item ->
                    UpdateLinkCard(item = item, index = index)
                }
            } else {
                item(key = "new_import") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CompactOutlinedTextField(
                            value = state.link,
                            onValueChange = viewModel::onLinkChange,
                            readOnly = !state.canEdit,
                            label = stringResource(R.string.import_link_label),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { if (!it.isFocused) viewModel.onLinkFocusLost() },
                        )

                        if (state.isSidecar) {
                            TargetFolderDropdown(
                                folders = state.folders,
                                rootName = state.root?.displayName,
                                selectedFolderId = state.selectedFolderId,
                                onSelect = viewModel::onTargetFolderPicked,
                                enabled = state.canEdit,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            CompactOutlinedTextField(
                                value = state.folderName,
                                onValueChange = viewModel::onFolderNameChange,
                                readOnly = !state.canEdit,
                                label = stringResource(R.string.import_folder_label),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Column {
                            Button(
                                onClick = viewModel::start,
                                enabled = state.canStart,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.import_start))
                            }

                            TextButton(
                                onClick = viewModel::addOnlineCollection,
                                enabled = state.canAddOnlineCollection,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.import_add_online))
                            }
                        }

                        ImportOperationButton(state, viewModel::cancel, viewModel::resume)

                        if (state.isInspecting) {
                            Text(stringResource(R.string.import_checking))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        ErrorText(state)

                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CollectionStatus(
                                    name = if (state.isOfflineOperation) stringResource(R.string.editor_download_offline) else state.sourceName
                                        ?: stringResource(R.string.import_info_title),
                                    preview = state.preview,
                                    jobState = state.jobState,
                                ) {
                                    RootInfoRow(
                                        rootName = state.root?.displayName
                                            ?: stringResource(R.string.import_root_not_selected),
                                        canChange = state.canEdit && !state.isInspecting,
                                        onChange = { treeLauncher.launch(null) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorText(state: ImportUiState) {
    val errorRes = state.errorRes ?: return
    val message = stringResource(errorRes)
    val detail = state.errorMessage
    Text(
        text = if (detail.isNullOrBlank()) message else "$message: $detail",
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TargetFolderDropdown(
    folders: List<FolderEntity>,
    rootName: String?,
    selectedFolderId: Long?,
    onSelect: (Long) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = folders.firstOrNull { it.id == selectedFolderId }
        ?.let { collectionDisplayPath(rootName, it.storagePath) }
        ?: stringResource(R.string.import_folder_select)
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = modifier,
    ) {
        CompactOutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = stringResource(R.string.import_folder_label),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = enabled),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(16.dp),
        ) {
            if (folders.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.import_folder_empty)) },
                    onClick = { expanded = false },
                    enabled = false,
                )
            } else {
                folders.forEach { folder ->
                    DropdownMenuItem(
                        text = { Text(collectionDisplayPath(rootName, folder.storagePath)) },
                        onClick = {
                            onSelect(folder.id)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RootInfoRow(
    rootName: String,
    canChange: Boolean,
    onChange: () -> Unit,
) {
    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.import_root_value, rootName),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.import_root_change),
                color = if (canChange) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
                modifier = Modifier
                    .clickable(enabled = canChange, onClick = onChange)
                    .padding(vertical = 4.dp, horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun UpdateLinkCard(
    item: UpdateLinkState,
    index: Int,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CollectionStatus(
                name = item.sourceName ?: stringResource(R.string.import_source_number, index + 1),
                preview = item.preview,
                jobState = item.jobState,
            )
        }
    }
}

@Composable
private fun CollectionImportContent(
    state: ImportUiState,
    onFolderNameChange: (String) -> Unit,
    onTargetFolderPicked: (Long) -> Unit,
    onRootPicked: () -> Unit,
    onStart: () -> Unit,
    onAddOnline: () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!state.isSidecar) {
            CompactOutlinedTextField(
                value = state.folderName,
                onValueChange = onFolderNameChange,
                readOnly = !state.canEdit,
                label = stringResource(R.string.import_folder_label),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.isSidecar) {
            TargetFolderDropdown(
                folders = state.folders,
                rootName = state.root?.displayName,
                selectedFolderId = state.selectedFolderId,
                onSelect = onTargetFolderPicked,
                enabled = state.canEdit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Column {
            Button(
                onClick = onStart,
                enabled = state.canStartCollection,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.import_start))
            }
            TextButton(
                onClick = onAddOnline,
                enabled = state.canAddOnlineCollection,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.import_add_online))
            }
        }
        ImportOperationButton(state, onCancel, onResume)
        if (state.isInspecting) {
            Text(stringResource(R.string.import_checking))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        ErrorText(state)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RootInfoRow(
                    rootName = state.root?.displayName
                        ?: stringResource(R.string.import_root_not_selected),
                    canChange = state.canEdit && !state.isInspecting,
                    onChange = onRootPicked,
                )
            }
        }
    }
}

@Composable
private fun ImportOperationButton(state: ImportUiState, onCancel: () -> Unit, onResume: () -> Unit) {
    if (state.showCancel) {
        Button(
            onClick = onCancel,
            enabled = !state.isCancelling,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(if (state.isCancelling) R.string.import_cancelling else R.string.import_cancel))
        }
    } else if (if (state.isUpdateMode || state.isCollectionMode) {
            state.canEdit && !state.isInspecting && state.updateLinks.any { it.jobState.canResume() }
        } else state.canResume
    ) {
        Button(onClick = onResume, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.import_resume))
        }
    }
}

@Composable
private fun CollectionStatus(
    name: String,
    preview: com.nitomash.bpmplayer.domain.linkimport.ImportPreview?,
    jobState: ImportJobState?,
    details: @Composable () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            if (jobState is ImportJobState.Completed) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = stringResource(R.string.import_complete),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        when (jobState) {
            ImportJobState.Queued -> Text(stringResource(R.string.import_state_queued))
            is ImportJobState.Planning -> Text(stringResource(R.string.import_state_planning))
            is ImportJobState.Downloading -> {
                Text(stringResource(R.string.import_progress, jobState.completedFiles, jobState.totalFiles))
                LinearProgressIndicator(
                    progress = {
                        if (jobState.totalFiles == 0) 0f else jobState.completedFiles.toFloat() / jobState.totalFiles
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (jobState.currentPath.isNotBlank()) {
                    Text(jobState.currentPath.substringAfterLast('/'))
                }
            }
            is ImportJobState.Indexing -> Text(stringResource(R.string.import_state_indexing))
            ImportJobState.Cancelling -> Text(stringResource(R.string.import_cancelling))
            is ImportJobState.Completed -> ImportResultText(
                jobState.addedTracks, jobState.hasAudio, jobState.hasBpmmeta,
            )
            is ImportJobState.Cancelled -> Text(stringResource(R.string.import_state_cancelled))
            is ImportJobState.CompletedWithErrors -> {
                Text(stringResource(R.string.import_state_completed_with_errors), color = MaterialTheme.colorScheme.error)
                ImportResultText(jobState.addedTracks, jobState.hasAudio, jobState.hasBpmmeta)
            }
            is ImportJobState.Failed -> Text(
                stringResource(R.string.import_state_failed, jobState.message),
                color = MaterialTheme.colorScheme.error,
            )
            null -> if (preview != null) {
                Text(stringResource(R.string.import_preview_files, preview.supportedFileCount))
            }
        }
        if (jobState == null) {
            ProvideTextStyle(MaterialTheme.typography.bodyMedium) { details() }
        } else ImportDetails {
            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                details()
                if (preview != null) {
                    Text(stringResource(R.string.import_preview_summary, preview.supportedFileCount, preview.directoriesCount))
                }
                when (jobState) {
                    is ImportJobState.Downloading -> if (jobState.downloadedBytes > 0) {
                        val size = android.text.format.Formatter.formatShortFileSize(LocalContext.current, jobState.downloadedBytes)
                        Text(stringResource(R.string.import_downloaded_bytes, size))
                    }
                    is ImportJobState.Completed -> ImportStatistics(jobState.downloadedFiles, jobState.skippedFiles, jobState.upToDateFiles)
                    is ImportJobState.CompletedWithErrors -> ImportStatistics(jobState.downloadedFiles, jobState.skippedFiles, jobState.upToDateFiles)
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun ImportDetails(content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (expanded) R.string.import_details_expanded else R.string.import_details_collapsed)
    Row(
        modifier = Modifier
            .semantics { stateDescription = state }
            .clickable(role = Role.Button) { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.import_details),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium,
        )
        Icon(
            imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 2.dp).size(20.dp),
        )
    }
    if (expanded) content()
}

@Composable
private fun ImportResultText(count: Int, hasAudio: Boolean?, hasBpmmeta: Boolean) {
    if (hasAudio != false) Text(pluralStringResource(R.plurals.import_added_tracks, count, count))
    if (hasBpmmeta) Text(tempoStringResource(R.string.import_bpmmeta_added))
}

@Composable
private fun ImportStatistics(downloaded: Int, skipped: Int, upToDate: Int) {
    Text(stringResource(R.string.import_state_completed, downloaded))
    Text(stringResource(R.string.import_state_skipped, skipped))
    Text(stringResource(R.string.import_state_up_to_date, upToDate))
}
