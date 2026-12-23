package com.nitomash.bpmplayer.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Alignment
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.nitomash.bpmplayer.R
import com.nitomash.bpmplayer.data.testing.TesterBeacon
import com.nitomash.bpmplayer.domain.tempo.TempoUnit
import com.nitomash.bpmplayer.ui.common.LocalTempoUnit
import com.nitomash.bpmplayer.ui.common.LoadingPlaceholder
import com.nitomash.bpmplayer.ui.about.ABOUT_ROUTE
import com.nitomash.bpmplayer.ui.about.AboutScreen
import com.nitomash.bpmplayer.ui.editor.MassBpmScreen
import com.nitomash.bpmplayer.ui.editor.MassBpmViewModel
import com.nitomash.bpmplayer.ui.editor.MassBpmNavigation
import com.nitomash.bpmplayer.ui.importlink.IMPORT_ARG_FOLDER_ID
import com.nitomash.bpmplayer.ui.importlink.IMPORT_ARG_JOB_ID
import com.nitomash.bpmplayer.ui.importlink.IMPORT_ARG_LINKS
import com.nitomash.bpmplayer.ui.importlink.IMPORT_ROUTE
import com.nitomash.bpmplayer.ui.importlink.IMPORT_ROUTE_PATTERN
import com.nitomash.bpmplayer.ui.importlink.ImportNavigation
import com.nitomash.bpmplayer.ui.importlink.ImportOpenRequest
import com.nitomash.bpmplayer.ui.importlink.ImportScreen
import com.nitomash.bpmplayer.ui.importlink.importRoute
import com.nitomash.bpmplayer.ui.library.LibraryScreen
import com.nitomash.bpmplayer.ui.player.PlayerMiniBar
import com.nitomash.bpmplayer.ui.player.PlayerScreen
import com.nitomash.bpmplayer.ui.player.PlayerViewModel
import com.nitomash.bpmplayer.ui.playlists.GeneratorScreen
import com.nitomash.bpmplayer.ui.playlists.PlaylistsTab
import com.nitomash.bpmplayer.ui.settings.SETTINGS_ROUTE
import com.nitomash.bpmplayer.ui.settings.SettingsScreen
import com.nitomash.bpmplayer.ui.settings.SettingsViewModel
import com.nitomash.bpmplayer.ui.testing.BetaIntroViewModel

@Composable
fun BpmPlayerApp(
    importNavigation: ImportNavigation,
    massBpmNavigation: MassBpmNavigation,
    showLinkHandlingHint: Boolean,
    startupHintDismissed: Boolean,
    importHintDismissed: Boolean,
    openPlayerRequested: Boolean,
    onPlayerOpened: () -> Unit,
    onOpenLinkHandlingSettings: () -> Unit,
    onDismissStartupHint: () -> Unit,
    onDismissImportHint: () -> Unit,
) {
    val navController = rememberNavController()
    val playerViewModel: PlayerViewModel = hiltViewModel()
    val betaIntroViewModel: BetaIntroViewModel = hiltViewModel()
    val appSettingsViewModel: SettingsViewModel = hiltViewModel()
    val appSettings by appSettingsViewModel.settings.collectAsStateWithLifecycle()
    var leavePlaylists by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingPlaylistId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingGeneratedPlaylist by rememberSaveable { mutableStateOf(false) }
    var handledImportRequestId by rememberSaveable { mutableStateOf(0L) }
    var handledMassBpmRequestId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCollectionRequestId by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingCollectionLinks by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val pendingCollectionRequest = pendingCollectionRequestId?.let { requestId ->
        ImportOpenRequest(jobId = null, links = pendingCollectionLinks, id = requestId)
    }

    val nestedOffsetPx = rememberNestedOffsetPx()
    val importRequest by importNavigation.openRequests.collectAsStateWithLifecycle(initialValue = null)
    val massBpmRequest by massBpmNavigation.openRequests.collectAsStateWithLifecycle(initialValue = null)

    LaunchedEffect(massBpmRequest?.sequence) {
        val request = massBpmRequest ?: return@LaunchedEffect
        if (request.sequence == handledMassBpmRequestId) return@LaunchedEffect
        handledMassBpmRequestId = request.sequence
        if (navController.currentDestination?.route?.startsWith(MassBpmViewModel.ROUTE) != true) {
            navController.navigate("${MassBpmViewModel.ROUTE}?sessionId=${request.sessionId}") { launchSingleTop = true }
        }
    }

    LaunchedEffect(Unit) {
        betaIntroViewModel.mark(TesterBeacon.NAV_LIBRARY_OPENED)
    }

    LaunchedEffect(importRequest?.id) {
        val request = importRequest ?: return@LaunchedEffect
        if (request.id == handledImportRequestId) return@LaunchedEffect
        handledImportRequestId = request.id
        if (request.links.isNotEmpty()) {
            pendingCollectionRequestId = request.id
            pendingCollectionLinks = request.links
            navController.navigate(IMPORT_ROUTE) { launchSingleTop = true }
        } else {
            navController.navigate(importRoute(request.jobId)) { launchSingleTop = true }
        }
    }

    fun markDestination(destination: TopLevelDestination) {
        val beacon = when (destination) {
            TopLevelDestination.LIBRARY -> TesterBeacon.NAV_LIBRARY_OPENED
            TopLevelDestination.PLAYLISTS -> TesterBeacon.NAV_PLAYLISTS_OPENED
            TopLevelDestination.GENERATOR -> TesterBeacon.NAV_GENERATOR_OPENED
            TopLevelDestination.PLAYER -> TesterBeacon.NAV_PLAYER_OPENED
        }
        betaIntroViewModel.mark(beacon)
    }

    val selectTopLevel: (TopLevelDestination) -> Unit = { destination ->
        markDestination(destination)
        val currentRoute = navController.currentDestination?.route
        if (currentRoute == TopLevelDestination.PLAYLISTS.route && destination != TopLevelDestination.PLAYLISTS) {
            leavePlaylists?.invoke()
        }
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = TopLevelDestination.entries.any { it.route == currentRoute }
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    if (showLinkHandlingHint && !startupHintDismissed) {
        LinkHandlingHintDialog(
            onDismiss = onDismissStartupHint,
            onOpenSettings = onOpenLinkHandlingSettings,
        )
    }

    val loadedSettings = appSettings
    if (loadedSettings == null) {
        LoadingPlaceholder(modifier = Modifier.fillMaxSize())
        return
    }
    LaunchedEffect(openPlayerRequested) {
        if (openPlayerRequested) {
            selectTopLevel(TopLevelDestination.PLAYER)
            onPlayerOpened()
        }
    }
    CompositionLocalProvider(LocalTempoUnit provides if (loadedSettings.tempoInBars) TempoUnit.BARS else TempoUnit.BPM) {
    NavHost(
        navController = navController,
        startDestination = TopLevelDestination.LIBRARY.route,
        modifier = Modifier.fillMaxSize(),
        enterTransition = {
                if (isBetweenTopLevelDestinations()) {
                    fadeIn(NavigationMotion.fadeInSpec)
                } else {
                    slideInHorizontally(NavigationMotion.slideSpec) { nestedOffsetPx } +
                        fadeIn(NavigationMotion.fadeInSpec)
                }
            },
            exitTransition = {
                fadeOut(NavigationMotion.fadeOutSpec)
            },
            popEnterTransition = {
                fadeIn(NavigationMotion.fadeInSpec)
            },
            popExitTransition = {
                if (isBetweenTopLevelDestinations()) {
                    fadeOut(NavigationMotion.fadeOutSpec)
                } else {
                    slideOutHorizontally(NavigationMotion.slideSpec) { nestedOffsetPx } +
                        fadeOut(NavigationMotion.fadeOutSpec)
                }
            },
        ) {
            composable(TopLevelDestination.LIBRARY.route) { entry ->
                TopLevelScreen(
                    destination = TopLevelDestination.LIBRARY,
                    onSelect = selectTopLevel,
                    miniPlayer = { MiniPlayer(playerViewModel) },
                ) {
                    LibraryScreen(
                        onOpenSelectedMassBpm = { ids ->
                            if (entry.isForeground()) navController.navigate(MassBpmViewModel.selectedRoute(ids)) { launchSingleTop = true }
                        },
                        onOpenMassBpm = { scope, folderIds ->
                            if (entry.isForeground()) navController.navigate(MassBpmViewModel.route(scope, folderIds)) { launchSingleTop = true }
                        },
                        onOpenSettings = { if (entry.isForeground()) navController.navigate(SETTINGS_ROUTE) { launchSingleTop = true } },
                        onOpenAbout = { if (entry.isForeground()) navController.navigate(ABOUT_ROUTE) { launchSingleTop = true } },
                        onOpenImport = { if (entry.isForeground()) navController.navigate(IMPORT_ROUTE) { launchSingleTop = true } },
                        onOpenImportUpdate = { folderId ->
                            if (entry.isForeground()) {
                                navController.navigate(importRoute(folderId = folderId)) { launchSingleTop = true }
                            }
                        },
                    )
                }
            }
            composable(TopLevelDestination.PLAYLISTS.route) { entry ->
                TopLevelScreen(
                    destination = TopLevelDestination.PLAYLISTS,
                    onSelect = selectTopLevel,
                    miniPlayer = { MiniPlayer(playerViewModel) },
                ) {
                    PlaylistsTab(
                        onLeaveHandlerChanged = { leavePlaylists = it },
                        pendingPlaylistId = pendingPlaylistId,
                        pendingGeneratedPlaylist = pendingGeneratedPlaylist,
                        onPendingPlaylistConsumed = {
                            pendingPlaylistId = null
                            pendingGeneratedPlaylist = false
                        },
                        onPlaylistStarted = {
                            if (entry.isForeground()) selectTopLevel(TopLevelDestination.PLAYER)
                        },
                        onBackToPlayer = {
                            if (entry.isForeground()) selectTopLevel(TopLevelDestination.PLAYER)
                        },
                    )
                }
            }
            composable(TopLevelDestination.PLAYER.route) { entry ->
                TopLevelScreen(
                    destination = TopLevelDestination.PLAYER,
                    onSelect = selectTopLevel,
                ) {
                    PlayerScreen(
                        onOpenPlaylist = { playlistId ->
                            if (entry.isForeground()) {
                                pendingPlaylistId = playlistId
                                selectTopLevel(TopLevelDestination.PLAYLISTS)
                            }
                        },
                        onOpenGenerated = {
                            if (entry.isForeground()) {
                                pendingGeneratedPlaylist = true
                                selectTopLevel(TopLevelDestination.PLAYLISTS)
                            }
                        },
                    )
                }
            }
            composable(TopLevelDestination.GENERATOR.route) { entry ->
                TopLevelScreen(
                    destination = TopLevelDestination.GENERATOR,
                    onSelect = selectTopLevel,
                    miniPlayer = { MiniPlayer(playerViewModel) },
                ) {
                    GeneratorScreen(
                        onPlaylistStarted = {
                            if (entry.isForeground()) selectTopLevel(TopLevelDestination.PLAYER)
                        },
                    )
                }
            }
            composable(
                route = "${MassBpmViewModel.ROUTE}?allTracks={allTracks}&folderIds={folderIds}&sessionId={sessionId}&trackIds={trackIds}",
                arguments = listOf(
                    navArgument(MassBpmViewModel.ARG_ALL_TRACKS) {
                        type = NavType.BoolType
                        defaultValue = true
                    },
                    navArgument(MassBpmViewModel.ARG_FOLDER_IDS) {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument(MassBpmViewModel.ARG_TRACK_IDS) {
                        type = NavType.StringType
                        defaultValue = ""
                    },
                    navArgument(MassBpmViewModel.ARG_SESSION_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                MassBpmScreen(
                    onDiscard = { if (entry.isForeground() && entry === navController.currentBackStackEntry && entry.savedStateHandle.get<Boolean>("popped") != true) { entry.savedStateHandle["popped"] = true; navController.popBackStack() } },
                    onSaved = { if (entry.isForeground() && entry === navController.currentBackStackEntry && entry.savedStateHandle.get<Boolean>("popped") != true) { entry.savedStateHandle["popped"] = true; navController.popBackStack() } },
                )
            }
            composable(ABOUT_ROUTE) { entry ->
                LaunchedEffect(Unit) { betaIntroViewModel.mark(TesterBeacon.SCREEN_ABOUT_OPENED) }
                AboutScreen(
                    onBack = { if (entry.isForeground() && entry === navController.currentBackStackEntry && entry.savedStateHandle.get<Boolean>("popped") != true) { entry.savedStateHandle["popped"] = true; navController.popBackStack() } },
                )
            }
            composable(SETTINGS_ROUTE) { entry ->
                LaunchedEffect(Unit) { betaIntroViewModel.mark(TesterBeacon.SCREEN_SETTINGS_OPENED) }
                val settingsViewModel: SettingsViewModel = hiltViewModel()
                val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
                val linkHandlingAllowed by settingsViewModel.linkHandlingAllowed.collectAsStateWithLifecycle()
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    settingsViewModel.refreshLinkHandling()
                }
                SettingsScreen(
                    settings = settings,
                    linkHandlingAllowed = linkHandlingAllowed,
                    onDetectorRangeChange = settingsViewModel::setDetectorRange,
                    onTempoInBarsChange = { enabled -> settingsViewModel.update { it.copy(tempoInBars = enabled) } },
                    onOpenLinkHandlingSettings = onOpenLinkHandlingSettings,
                    onDetectorRangeReset = settingsViewModel::markDetectorRangeReset,
                    onBack = { if (entry.isForeground() && entry === navController.currentBackStackEntry && entry.savedStateHandle.get<Boolean>("popped") != true) { entry.savedStateHandle["popped"] = true; navController.popBackStack() } },
                )
            }
            composable(
                route = IMPORT_ROUTE_PATTERN,
                arguments = listOf(
                    navArgument(IMPORT_ARG_JOB_ID) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                    navArgument(IMPORT_ARG_FOLDER_ID) {
                        type = NavType.LongType
                        defaultValue = -1L
                    },
                    navArgument(IMPORT_ARG_LINKS) {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    },
                ),
            ) { entry ->
                TopLevelScreen(
                    destination = TopLevelDestination.LIBRARY,
                    onSelect = selectTopLevel,
                ) {
                    ImportScreen(
                        showLinkHandlingHint = showLinkHandlingHint,
                        linkHandlingHintDismissed = importHintDismissed,
                        collectionRequest = pendingCollectionRequest,
                        onCollectionRequestHandled = { requestId ->
                            if (pendingCollectionRequestId == requestId) {
                                pendingCollectionRequestId = null
                                pendingCollectionLinks = emptyList()
                            }
                        },
                        onOpenLinkHandlingSettings = onOpenLinkHandlingSettings,
                        onDismissLinkHandlingHint = onDismissImportHint,
                        onBack = { if (entry.isForeground() && entry === navController.currentBackStackEntry && entry.savedStateHandle.get<Boolean>("popped") != true) { entry.savedStateHandle["popped"] = true; navController.popBackStack() } },
                    )
                }
            }
        }
    }
}

@Composable
private fun LinkHandlingHintDialog(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.link_handling_hint_title)) },
        text = { Text(stringResource(R.string.link_handling_hint_message)) },
        confirmButton = {
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.link_handling_hint_open_settings))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.link_handling_hint_later))
            }
        },
    )
}

@Composable
private fun TopLevelScreen(
    destination: TopLevelDestination,
    onSelect: (TopLevelDestination) -> Unit,
    miniPlayer: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                content()
            }
            NavigationBar(
                modifier = Modifier.height(48.dp),
                windowInsets = WindowInsets(0, 0, 0, 0),
            ) {
                TopLevelDestination.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == destination,
                        onClick = { onSelect(item) },
                        icon = {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = stringResource(item.labelRes),
                            )
                        },
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 52.dp),
        ) {
            miniPlayer?.invoke()
        }
    }
}

@Composable
private fun MiniPlayer(playerViewModel: PlayerViewModel) {
    val isPlaylistActive by playerViewModel.isPlaylistActive.collectAsStateWithLifecycle()

    PlayerMiniBar(
        isVisible = isPlaylistActive,
        isPlaying = playerViewModel.isPlaying,
        hasNext = playerViewModel.hasNext,
        hasPrevious = playerViewModel.hasPrevious,
        onTogglePlayback = playerViewModel::togglePlayback,
        onNext = playerViewModel::next,
        onPrevious = playerViewModel::previous,
    )
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isBetweenTopLevelDestinations(): Boolean =
    initialState.isTopLevelDestination() && targetState.isTopLevelDestination()

private fun NavBackStackEntry.isTopLevelDestination(): Boolean =
    TopLevelDestination.entries.any { it.route == destination.route }

private fun NavBackStackEntry.isForeground(): Boolean =
    lifecycle.currentState == Lifecycle.State.RESUMED
