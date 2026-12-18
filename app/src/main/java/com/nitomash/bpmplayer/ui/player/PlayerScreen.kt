package com.nitomash.bpmplayer.ui.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.db.entity.TrackEntity
import com.nitomash.bpmplayer.data.player.TempoAdjustment
import com.nitomash.bpmplayer.data.player.PlaybackSourceState
import com.nitomash.bpmplayer.data.playlist.PlaylistSummary
import com.nitomash.bpmplayer.ui.common.AddToPlaylistDropdown
import com.nitomash.bpmplayer.ui.common.LoadingPlaceholder
import com.nitomash.bpmplayer.ui.editor.BpmEditorDialog
import com.nitomash.bpmplayer.ui.common.LocalTempoUnit
import com.nitomash.bpmplayer.ui.common.tempoStringResource
import com.nitomash.bpmplayer.ui.library.BpmEditorViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel = hiltViewModel(),
    editorViewModel: BpmEditorViewModel = hiltViewModel(),
    onOpenPlaylist: (Long) -> Unit = {},
    onOpenGenerated: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val queueSize by viewModel.queueSize.collectAsStateWithLifecycle()
    val isPlaying by viewModel.isPlaying.collectAsStateWithLifecycle()
    val isRestoring by viewModel.isRestoring.collectAsStateWithLifecycle()
    val currentPlaylistId by viewModel.currentPlaylistId.collectAsStateWithLifecycle()
    val isGeneratedQueue by viewModel.isGeneratedQueue.collectAsStateWithLifecycle()
    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()
    val gapRemainingMs by viewModel.gapRemainingMs.collectAsStateWithLifecycle()
    val selectedTrack by editorViewModel.selectedTrack.collectAsStateWithLifecycle()
    val editorAutoDetect by editorViewModel.autoDetectState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {},
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (isRestoring) {
                LoadingPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp),
                )
            } else {
                if (queueSize == 0) {
                    Text(
                        text = stringResource(R.string.player_empty_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val isPreview by viewModel.isPreview.collectAsStateWithLifecycle()
                    val currentTitle by viewModel.currentTitle.collectAsStateWithLifecycle()
                    val currentBpm by viewModel.currentBpm.collectAsStateWithLifecycle()
                    val playbackSourceState by viewModel.playbackSourceState.collectAsStateWithLifecycle()
                    val isSeekPending by viewModel.isSeekPending.collectAsStateWithLifecycle()
                    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
                    val containing by viewModel.playlistsContainingCurrentTrack.collectAsStateWithLifecycle()
                    val isTempoAdjusted = appSettings.tempoAdjustmentEnabled &&
                        appSettings.tempoAdjustmentPosition != 0f
                    var playlistMenuOpen by remember { mutableStateOf(false) }
                    var moreMenuOpen by remember { mutableStateOf(false) }

                    if (isPreview) {
                        Text(
                            text = stringResource(R.string.player_preview_badge),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            key(currentTitle) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = currentTitle ?: stringResource(R.string.player_no_track),
                                        style = MaterialTheme.typography.titleLarge,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .basicMarquee(repeatDelayMillis = 2000),
                                    )
                                    when {
                                        playbackSourceState == PlaybackSourceState.RESOLVING || isSeekPending -> CircularProgressIndicator(
                                            modifier = Modifier
                                                .padding(start = 8.dp)
                                                .size(18.dp),
                                            strokeWidth = 2.dp,
                                        )

                                        playbackSourceState == PlaybackSourceState.NETWORK -> Icon(
                                            imageVector = Icons.Filled.Public,
                                            contentDescription = stringResource(R.string.player_source_network),
                                            modifier = Modifier
                                                .padding(start = 8.dp)
                                                .size(18.dp),
                                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                        )

                                        else -> Unit
                                    }
                                }
                            }
                            val displayedBpm = currentBpm?.let { value ->
                                if (appSettings.tempoAdjustmentEnabled) {
                                    value * TempoAdjustment.speed(value, appSettings.tempoAdjustmentPosition)
                                } else {
                                    value
                                }
                            }
                            Text(
                                text = displayedBpm?.let { value ->
                                    tempoStringResource(R.string.bpm_value, LocalTempoUnit.current.format(value))
                                } ?: tempoStringResource(R.string.bpm_unknown),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Row(modifier = Modifier.offset(x = 20.dp)) {
                            Box {
                                IconButton(onClick = { playlistMenuOpen = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.Add,
                                        contentDescription = stringResource(R.string.player_add_to_playlist),
                                    )
                                }
                                AddToPlaylistDropdown(
                                    expanded = playlistMenuOpen,
                                    playlists = playlists,
                                    containing = containing,
                                    onDismiss = { playlistMenuOpen = false },
                                    onToggle = { playlistId ->
                                        playlistMenuOpen = false
                                        viewModel.toggleCurrentTrackInPlaylist(playlistId)
                                    },
                                )
                            }
                            Box {
                                IconButton(onClick = { moreMenuOpen = true }) {
                                    Icon(
                                        imageVector = Icons.Filled.MoreVert,
                                        contentDescription = stringResource(R.string.library_more),
                                    )
                                }
                                DropdownMenu(
                                    expanded = moreMenuOpen,
                                    onDismissRequest = { moreMenuOpen = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(tempoStringResource(R.string.player_edit_bpm)) },
                                        enabled = !isTempoAdjusted,
                                        onClick = {
                                            moreMenuOpen = false
                                            viewModel.markEditBpm()
                                            val id = viewModel.currentTrackId.value
                                            if (id != null) {
                                                scope.launch {
                                                    viewModel.getTrack(id)?.let { track ->
                                                        editorViewModel.show(track)
                                                    }
                                                }
                                            }
                                        },
                                    )
                                    if (currentPlaylistId != null || isGeneratedQueue) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.player_open_playlist)) },
                                            onClick = {
                                                moreMenuOpen = false
                                                viewModel.markOpenPlaylist()
                                                val playlistId = currentPlaylistId
                                                if (playlistId != null) {
                                                    onOpenPlaylist(playlistId)
                                                } else {
                                                    onOpenGenerated()
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    SeekBarRow(
                        positionMs = viewModel.positionMs,
                        durationMs = viewModel.durationMs,
                        onSeek = viewModel::seekToFraction,
                    )
                }

                TransportBar(
                    modifier = Modifier.padding(top = 32.dp),
                    isPlaying = viewModel.isPlaying,
                    queueSize = viewModel.queueSize,
                    hasPrevious = viewModel.hasPrevious,
                    hasNext = viewModel.hasNext,
                    shuffleEnabled = viewModel.shuffleEnabled,
                    repeatMode = viewModel.repeatMode,
                    onToggleShuffle = viewModel::toggleShuffle,
                    onPrevious = viewModel::previous,
                    onTogglePlayback = viewModel::togglePlayback,
                    onNext = viewModel::next,
                    onCycleRepeat = viewModel::cycleRepeat,
                )

                IntervalPlaybackControl(
                    settings = appSettings,
                    onEnabledChange = viewModel::setPlaybackProcessingEnabled,
                    onLimitCommit = viewModel::setPlaybackLimitSeconds,
                    onGapCommit = viewModel::setPlaybackGapSeconds,
                    modifier = Modifier.padding(top = 24.dp),
                )
                PlaybackStartDelayControl(
                    settings = appSettings,
                    onEnabledChange = viewModel::setPlaybackStartDelayEnabled,
                    onSecondsCommit = viewModel::setPlaybackStartDelaySeconds,
                    modifier = Modifier.padding(top = 16.dp),
                )
                TempoAdjustmentControl(
                    settings = appSettings,
                    currentBpm = viewModel.currentBpm.collectAsStateWithLifecycle().value,
                    onEnabledChange = viewModel::setTempoAdjustmentEnabled,
                    onPositionPreview = viewModel::previewTempoAdjustmentPosition,
                    onPositionCommit = viewModel::setTempoAdjustmentPosition,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }

    VisualCountdown(remainingMs = gapRemainingMs)
    }

    selectedTrack?.let { track ->
        BpmEditorDialog(
            track = track,
            isPlaying = isPlaying,
            autoDetectState = editorAutoDetect,
            onTogglePlay = editorViewModel::togglePlayback,
            onSkipForward = editorViewModel::skipForward,
            onSave = { bpm, source ->
                editorViewModel.saveBpm(bpm, source)
                viewModel.updateCurrentBpm(bpm)
                editorViewModel.dismiss()
            },
            onAutoDetect = editorViewModel::autoDetectBpm,
            onCancelAutoDetect = editorViewModel::cancelAutoDetect,
            onDismiss = editorViewModel::dismiss,
            onTapUsed = editorViewModel::markTapUsed,
        )
    }
}

@Composable
private fun SeekBarRow(
    positionMs: StateFlow<Long>,
    durationMs: StateFlow<Long>,
    onSeek: (Float) -> Unit,
) {
    val position by positionMs.collectAsStateWithLifecycle()
    val duration by durationMs.collectAsStateWithLifecycle()
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    val sliderFraction = dragFraction
        ?: if (duration > 0L) position.toFloat() / duration.toFloat() else 0f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatMillis(position),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            value = sliderFraction.coerceIn(0f, 1f),
            onValueChange = { dragFraction = it },
            onValueChangeFinished = {
                dragFraction?.let { fraction ->
                    onSeek(fraction)
                }
                dragFraction = null
            },
            enabled = duration > 0L,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        )
        Text(
            text = formatMillis(duration),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TransportBar(
    isPlaying: StateFlow<Boolean>,
    queueSize: StateFlow<Int>,
    hasPrevious: StateFlow<Boolean>,
    hasNext: StateFlow<Boolean>,
    shuffleEnabled: StateFlow<Boolean>,
    repeatMode: StateFlow<Int>,
    onToggleShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePlayback: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val playing by isPlaying.collectAsStateWithLifecycle()
    val size by queueSize.collectAsStateWithLifecycle()
    val previousAvailable by hasPrevious.collectAsStateWithLifecycle()
    val nextAvailable by hasNext.collectAsStateWithLifecycle()
    val shuffle by shuffleEnabled.collectAsStateWithLifecycle()
    val repeat by repeatMode.collectAsStateWithLifecycle()

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onToggleShuffle,
            enabled = size > 0,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Shuffle,
                contentDescription = stringResource(R.string.player_shuffle),
                tint = if (shuffle) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = onPrevious,
            enabled = previousAvailable,
            modifier = Modifier.size(56.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.SkipPrevious,
                contentDescription = stringResource(R.string.player_previous),
            )
        }
        IconButton(
            onClick = onTogglePlayback,
            enabled = size > 0,
            modifier = Modifier.size(72.dp),
        ) {
            if (playing) {
                Icon(
                    imageVector = Icons.Filled.Pause,
                    contentDescription = stringResource(R.string.editor_pause),
                    modifier = Modifier.size(40.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.editor_play),
                    modifier = Modifier.size(40.dp),
                )
            }
        }
        IconButton(
            onClick = onNext,
            enabled = nextAvailable,
            modifier = Modifier.size(56.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.SkipNext,
                contentDescription = stringResource(R.string.player_next),
            )
        }
        IconButton(
            onClick = onCycleRepeat,
            enabled = size > 0,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = if (repeat == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne
                else Icons.Filled.Repeat,
                contentDescription = stringResource(repeatLabel(repeat)),
                tint = if (repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun repeatLabel(repeatMode: Int): Int = when (repeatMode) {
    Player.REPEAT_MODE_ALL -> R.string.player_loop_all
    Player.REPEAT_MODE_ONE -> R.string.player_loop_one
    else -> R.string.player_loop_off
}

private fun formatMillis(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
}
