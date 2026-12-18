package com.nitomash.bpmplayer.ui.editor

import androidx.activity.compose.BackHandler
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.ui.common.tempoStringResource
import com.nitomash.bpmplayer.ui.common.LoadingPlaceholder
import com.nitomash.bpmplayer.ui.common.TrackRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MassBpmScreen(
    viewModel: MassBpmViewModel = hiltViewModel(),
    onDiscard: () -> Unit = {},
    onSaved: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val loaded by viewModel.loaded.collectAsStateWithLifecycle()
    val detecting by viewModel.detecting.collectAsStateWithLifecycle()
    val selectedTarget by viewModel.selectedTarget.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val autoDetectState by viewModel.autoDetectState.collectAsStateWithLifecycle()
    val hasChanges by viewModel.hasChanges.collectAsStateWithLifecycle()
    val saveError by viewModel.saveError.collectAsStateWithLifecycle()
    val conflicts by viewModel.conflicts.collectAsStateWithLifecycle()
    val editing by viewModel.editing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var notificationsDenied by remember { mutableStateOf(false) }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsDenied = !granted
        viewModel.startDetection()
    }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val openTarget: (Long) -> Unit = remember(viewModel) { viewModel::openTarget }

    val requestBack: () -> Unit = viewModel::requestBack
    BackHandler(onBack = requestBack)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.setVisible(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.setVisible(false) }

    LaunchedEffect(Unit) {
        viewModel.saved.collect { onSaved() }
    }
    LaunchedEffect(Unit) {
        viewModel.discarded.collect { onDiscard() }
    }
    LaunchedEffect(Unit) {
        viewModel.confirmDiscard.collect { showDiscardConfirm = true }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = tempoStringResource(R.string.mass_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = requestBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    if (detecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        TextButton(onClick = viewModel::cancelDetection) {
                            Text(stringResource(R.string.editor_cancel))
                        }
                    } else {
                        TextButton(onClick = {
                            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else viewModel.startDetection()
                        }, enabled = loaded && items.isNotEmpty()) {
                            Text(stringResource(R.string.mass_detect))
                        }
                    }
                    IconButton(
                        onClick = viewModel::saveAll,
                        enabled = hasChanges && !detecting && !editing,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = stringResource(R.string.editor_save),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        if (items.isEmpty()) {
            if (!loaded) {
                LoadingPlaceholder(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(R.string.mass_empty),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                groups.forEach { (folderId, folderItems) ->
                    item(key = "folder-$folderId", contentType = "folder") {
                        BatchFolderHeader(folderItems)
                    }
                    items(folderItems, key = { it.trackId }, contentType = { "track" }) { item ->
                        TrackRow(
                            title = item.title,
                            bpm = item.bpm,
                            bpmSource = item.bpmSource,
                            onClick = { openTarget(item.trackId) },
                            trailing = {
                                when (item.status) {
                                    BatchTrackStatus.DETECTING -> CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    BatchTrackStatus.FAILED -> Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    else -> {}
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    selectedTarget?.let { track ->
        BpmEditorDialog(
            track = track,
            isPlaying = isPlaying,
            autoDetectState = autoDetectState,
            onTogglePlay = viewModel::togglePlayback,
            onSkipForward = viewModel::skipForward,
            onSave = { bpm, source -> viewModel.saveFromEditor(bpm, source) },
            onAutoDetect = viewModel::autoDetectSingle,
            onCancelAutoDetect = viewModel::cancelSingleDetect,
            onDismiss = { if (!editing) viewModel.dismissEditor() },
        )
    }

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text(stringResource(R.string.mass_discard_confirm_title)) },
            text = { Text(stringResource(R.string.mass_discard_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardConfirm = false
                    viewModel.discard()
                }) {
                    Text(stringResource(R.string.mass_discard_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardConfirm = false }) {
                    Text(stringResource(R.string.mass_discard_stay))
                }
            },
        )
    }

    if (saveError != null) {
        AlertDialog(
            onDismissRequest = viewModel::clearSaveError,
            title = { Text(stringResource(R.string.mass_save_error_title)) },
            text = {
                Text(if (saveError == "conflict") tempoStringResource(R.string.mass_conflict_detail, conflicts.joinToString(", ")) else stringResource(R.string.mass_save_error))
            },
            confirmButton = {
                if (saveError == "conflict") {
                    TextButton(onClick = viewModel::resolveConflicts) { Text(stringResource(R.string.mass_resolve_conflict)) }
                } else {
                    TextButton(onClick = viewModel::clearSaveError) { Text(stringResource(R.string.mass_discard_stay)) }
                }
            },
            dismissButton = {
                if (saveError == "conflict") TextButton(onClick = viewModel::clearSaveError) { Text(stringResource(R.string.mass_discard_stay)) }
            },
        )
    }
    if (notificationsDenied) {
        AlertDialog(
            onDismissRequest = { notificationsDenied = false },
            title = { Text(tempoStringResource(R.string.mass_notification_title)) },
            text = { Text(tempoStringResource(R.string.mass_notification_denied)) },
            confirmButton = { TextButton(onClick = { notificationsDenied = false }) { Text(stringResource(R.string.mass_discard_stay)) } },
        )
    }
}

@Composable
private fun BatchFolderHeader(
    folderItems: List<BatchTrack>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = folderItems.first().folderName,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = pluralStringResource(
                    R.plurals.track_count,
                    folderItems.size,
                    folderItems.size,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
