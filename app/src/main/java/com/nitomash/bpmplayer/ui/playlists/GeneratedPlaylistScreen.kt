package com.nitomash.bpmplayer.ui.playlists

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.ui.common.LoadingPlaceholder
import com.nitomash.bpmplayer.ui.common.TrackList

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneratedPlaylistScreen(
    viewModel: GeneratedPlaylistViewModel = hiltViewModel(),
    onBack: () -> Unit = {},
    onSaved: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val content by viewModel.content.collectAsStateWithLifecycle()
    val playlist = content?.playlist
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val currentTrackId by viewModel.currentTrackId.collectAsStateWithLifecycle()
    val currentPlaylistId by viewModel.currentPlaylistId.collectAsStateWithLifecycle()
    val isPreview by viewModel.isPreview.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.savedEvents.collect(onSaved)
    }

    val tracks = playlist?.tracks.orEmpty()
    val playlistId = playlist?.savedPlaylistId

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            TopAppBar(
                title = { Text(playlist?.name.orEmpty()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    if (playlist != null && playlistId == null) {
                        IconButton(onClick = viewModel::save, enabled = !saving) {
                            if (saving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Save,
                                    contentDescription = stringResource(R.string.editor_save),
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (content == null) {
            LoadingPlaceholder(modifier = Modifier.padding(innerPadding).fillMaxSize())
        } else TrackList(
            tracks = tracks,
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            header = {
                PlaylistHeader(
                    name = "",
                    trackCount = tracks.size,
                )
            },
            emptyText = stringResource(R.string.playlist_empty),
            currentTrackId = if (!isPreview && currentPlaylistId == playlistId) currentTrackId else null,
            onToggleSelected = {},
            onTrackClick = { track -> content?.trackIndices?.get(track.id)?.let(viewModel::playFrom) },
        )
    }
}
