package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.firebase.SyncRepository
import com.example.data.firebase.attemptAutoSignIn
import com.example.data.firebase.authStateFlow
import com.example.data.firebase.signOut
import com.example.model.DownloadStatus
import com.example.model.MediaTrack
import com.example.model.PlayerMode
import com.example.model.PlaylistDoc
import com.example.model.ThemeMode
import com.example.model.UiState
import com.example.player.PlaybackEngine
import com.example.ui.components.AccountSettingsSheet
import com.example.ui.components.AddToPlaylistSheet
import com.example.ui.components.ArtistOrAlbumBottomSheet
import com.example.ui.components.CreatePlaylistDialog
import com.example.ui.components.FullPlayerSheet
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.PulseTopBar
import com.example.ui.components.SleepTimerSheet
import com.example.ui.components.TrackOptionsBottomSheet
import com.example.ui.components.YouTubeIFramePlayer
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ExploreScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LibraryTab
import com.example.ui.screens.SamplesScreen
import com.example.ui.screens.SearchScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.PulseStreamTheme
import com.example.ui.viewmodel.PulseViewModel
import com.example.ui.viewmodel.TrackDetailSheetState
import com.example.util.LanguageCatalog
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private enum class RootDestination(val labelRes: Int) {
    HOME(R.string.nav_home),
    SAMPLES(R.string.nav_samples),
    EXPLORE(R.string.nav_explore),
    LIBRARY(R.string.nav_library),
    SETTINGS(R.string.nav_settings)
}

class MainActivity : ComponentActivity() {

    private var pendingWidgetTrackId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingWidgetTrackId = extractWidgetTrackId(intent)

        setContent {
            val app = applicationContext as PulseStreamApp
            val localTheme by app.widgetPreferencesStore.themeModeFlow
                .collectAsStateWithLifecycle(initialValue = ThemeMode.DYNAMIC)

            AppContent(
                fallbackThemeMode = localTheme,
                pendingWidgetTrackId = pendingWidgetTrackId,
                onConsumeWidgetTrackId = { pendingWidgetTrackId = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractWidgetTrackId(intent)?.let { pendingWidgetTrackId = it }
    }

    private fun extractWidgetTrackId(intent: Intent?): String? {
        return intent?.getStringExtra("extra_play_track_id")
            ?: intent?.extras?.getString("extra_play_track_id")
    }
}

@Composable
fun AppContent(
    fallbackThemeMode: ThemeMode,
    pendingWidgetTrackId: String?,
    onConsumeWidgetTrackId: () -> Unit,
    auth: FirebaseAuth = Firebase.auth
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    LaunchedEffect(Unit) {
        if (auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {},
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    val user = currentUser
    if (user == null) {
        PulseStreamTheme(themeMode = fallbackThemeMode) {
            AuthScreen(onAuthSuccess = {})
        }
    } else {
        val uid = user.uid
        key(uid) {
            val pulseViewModel: PulseViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) as PulseStreamApp
                        val databaseId = app.getString(R.string.firestore_database_id)
                        val firestore = FirebaseFirestore.getInstance(databaseId)
                        PulseViewModel(
                            syncRepository = SyncRepository(firestore, auth),
                            youtubeRepository = app.youtubeRepository,
                            cachedTrackDao = app.database.cachedTrackDao(),
                            mediaCacheProvider = app.mediaCacheProvider,
                            widgetPreferencesStore = app.widgetPreferencesStore,
                            playerController = app.playerController,
                            appContext = app,
                            currentUserId = uid,
                            displayName = user.displayName
                        )
                    }
                }
            )

            AuthenticatedPulseApp(
                viewModel = pulseViewModel,
                userName = user.displayName,
                userEmail = user.email,
                pendingWidgetTrackId = pendingWidgetTrackId,
                onConsumeWidgetTrackId = onConsumeWidgetTrackId,
                onSignOut = {
                    signOut(credentialManager = credentialManager, scope = scope)
                }
            )
        }
    }
}

@Composable
private fun AuthenticatedPulseApp(
    viewModel: PulseViewModel,
    userName: String?,
    userEmail: String?,
    pendingWidgetTrackId: String?,
    onConsumeWidgetTrackId: () -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val activityResultRegistryOwner = LocalActivityResultRegistryOwner.current
    val onBackPressedDispatcherOwner = LocalOnBackPressedDispatcherOwner.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val appSettings by viewModel.appSettings.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val offlineOnly by viewModel.offlineOnly.collectAsStateWithLifecycle()
    val feedState by viewModel.feedState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val songPalette by viewModel.songDynamicPalette.collectAsStateWithLifecycle()
    val playlistsState by viewModel.playlistsState.collectAsStateWithLifecycle()
    val favoritesState by viewModel.favoritesState.collectAsStateWithLifecycle()
    val selectedPlaylistId by viewModel.selectedPlaylistId.collectAsStateWithLifecycle()
    val selectedPlaylistTracksState by viewModel.selectedPlaylistTracksState.collectAsStateWithLifecycle()
    val cachedTracks by viewModel.cachedTracks.collectAsStateWithLifecycle()
    val widgetSettings by viewModel.widgetSettings.collectAsStateWithLifecycle()
    val bridgeSettings by viewModel.bridgeSettings.collectAsStateWithLifecycle()
    val bridgeConnectionState by viewModel.bridgeConnectionState.collectAsStateWithLifecycle()
    val detailSheetState by viewModel.detailSheetState.collectAsStateWithLifecycle()
    val imageCacheBytes by viewModel.imageCacheBytes.collectAsStateWithLifecycle()
    val batteryOptimizationIgnored by viewModel.batteryOptimizationIgnored.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val searchSuggestions by viewModel.searchSuggestions.collectAsStateWithLifecycle()
    val categorizedSearch by viewModel.categorizedSearch.collectAsStateWithLifecycle()
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val recentlyPlayed by viewModel.recentlyPlayed.collectAsStateWithLifecycle()
    val homeDynamicSections by viewModel.homeDynamicSections.collectAsStateWithLifecycle()
    val lyricsState by viewModel.lyricsState.collectAsStateWithLifecycle()

    val localizedContext = remember(context, appSettings.languageTag) {
        LanguageCatalog.applyLocale(context, appSettings.languageTag)
    }

    var currentDest by remember { mutableStateOf(RootDestination.HOME) }
    var libraryTab by remember { mutableStateOf(LibraryTab.PLAYLISTS) }
    var showSearch by remember { mutableStateOf(false) }
    var isPlayerExpanded by remember { mutableStateOf(false) }
    var openLyricsRequestId by remember { mutableIntStateOf(0) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var trackToAddToPlaylist by remember { mutableStateOf<MediaTrack?>(null) }
    var trackForOptions by remember { mutableStateOf<MediaTrack?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    // Request POST_NOTIFICATIONS on Android 13+ for foreground playback notification
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.refreshBatteryOptimizationStatus()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    val changingConfig = (context as? Activity)?.isChangingConfigurations == true
                    if (!changingConfig) {
                        viewModel.playerController.ensureBackgroundAudioContinuityOnPause()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.refreshBatteryOptimizationStatus()
    }

    LaunchedEffect(pendingWidgetTrackId) {
        if (!pendingWidgetTrackId.isNullOrBlank()) {
            viewModel.playTrackByIdFromWidget(pendingWidgetTrackId)
            isPlayerExpanded = true
            onConsumeWidgetTrackId()
        }
    }

    LaunchedEffect(actionMessage) {
        actionMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearActionMessage()
        }
    }

    val favorites = (favoritesState as? UiState.Success)?.data.orEmpty()
    val playlists: List<PlaylistDoc> = (playlistsState as? UiState.Success)?.data.orEmpty()
    val cachedMap = cachedTracks.associateBy { it.trackId }

    val providedLocals = remember(
        localizedContext,
        lifecycleOwner,
        activityResultRegistryOwner,
        onBackPressedDispatcherOwner
    ) {
        buildList<ProvidedValue<*>> {
            add(LocalContext provides localizedContext)
            add(LocalConfiguration provides localizedContext.resources.configuration)
            add(LocalLifecycleOwner provides lifecycleOwner)
            activityResultRegistryOwner?.let { add(LocalActivityResultRegistryOwner provides it) }
            onBackPressedDispatcherOwner?.let { add(LocalOnBackPressedDispatcherOwner provides it) }
        }.toTypedArray()
    }

    CompositionLocalProvider(*providedLocals) {
        PulseStreamTheme(themeMode = themeMode, songPalette = songPalette) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                val isWideScreen = maxWidth >= 600.dp
                val containerHeightPx = constraints.maxHeight.coerceAtLeast(1)

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        if (!showSearch && !isPlayerExpanded) {
                            PulseTopBar(
                                userDisplayName = userName,
                                themeMode = themeMode,
                                sleepTimer = playbackState.sleepTimer,
                                offlineOnly = offlineOnly,
                                onSearchClick = { showSearch = true },
                                onToggleThemeClick = {
                                    val next = when (themeMode) {
                                        ThemeMode.DYNAMIC -> ThemeMode.DARK
                                        ThemeMode.DARK -> ThemeMode.LIGHT
                                        ThemeMode.LIGHT -> ThemeMode.SYSTEM
                                        ThemeMode.SYSTEM -> ThemeMode.DYNAMIC
                                    }
                                    viewModel.setThemeMode(next)
                                },
                                onSleepTimerClick = { showSleepTimerSheet = true },
                                onAccountClick = { showAccountSheet = true }
                            )
                        }
                    },
                bottomBar = {
                    if (!isWideScreen && !isPlayerExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.navigationBars)
                        ) {
                            val miniIsFav = playbackState.currentTrack?.let { cur ->
                                favorites.any { it.trackId == cur.sanitizedDocId || it.id == cur.sanitizedDocId }
                            } ?: false
                            MiniPlayerBar(
                                playbackState = playbackState,
                                isFavorite = miniIsFav,
                                onExpandClick = { isPlayerExpanded = true },
                                onOpenLyrics = {
                                    openLyricsRequestId++
                                    isPlayerExpanded = true
                                },
                                onToggleFavorite = {
                                    playbackState.currentTrack?.let { viewModel.toggleFavorite(it) }
                                },
                                onTogglePlayPause = {
                                    viewModel.playerController.togglePlayPause()
                                },
                                onSkipNext = {
                                    viewModel.playerController.skipToNext()
                                },
                                onSeekTo = { posMs ->
                                    viewModel.playerController.seekTo(posMs)
                                },
                                onOpenTrackOptions = { trackForOptions = it }
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                windowInsets = WindowInsets(0, 0, 0, 0)
                            ) {
                                RootDestination.entries.forEach { dest ->
                                    val selected = !showSearch && currentDest == dest
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            showSearch = false
                                            currentDest = dest
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = destinationIcon(dest, selected),
                                                contentDescription = stringResource(dest.labelRes)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(dest.labelRes),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier.testTag("nav_${dest.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                },
                contentWindowInsets = WindowInsets(0, 0, 0, 0)
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isWideScreen && !isPlayerExpanded) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            RootDestination.entries.forEach { dest ->
                                val selected = !showSearch && currentDest == dest
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        showSearch = false
                                        currentDest = dest
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = destinationIcon(dest, selected),
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(dest.labelRes)) }
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        if (showSearch) {
                            SearchScreen(
                                feedState = feedState,
                                currentPlayingTrackId = playbackState.currentTrack?.id,
                                favorites = favorites,
                                cachedTracks = cachedTracks,
                                searchSuggestions = searchSuggestions,
                                categorizedSearch = categorizedSearch,
                                recentSearches = recentSearches,
                                onQueryChanged = viewModel::onSearchQueryChanged,
                                onExecuteSearch = viewModel::executeSearch,
                                onPlaySuggestion = { suggestion ->
                                    viewModel.playSuggestionOrQuery(suggestion)
                                    if (appSettings.autoOpenPlayerScreen) {
                                        isPlayerExpanded = true
                                    }
                                },
                                onRemoveRecentSearch = viewModel::removeRecentSearch,
                                onClearRecentSearches = viewModel::clearRecentSearches,
                                onOpenArtist = viewModel::openArtistSheet,
                                onOpenPlaylist = { playlistItem ->
                                    viewModel.openPlaylistFromSearch(playlistItem) {
                                        showSearch = false
                                        libraryTab = LibraryTab.PLAYLISTS
                                        currentDest = RootDestination.LIBRARY
                                    }
                                },
                                onPlayTrack = { track, queue, _ ->
                                    viewModel.playTrack(track, queue, PlayerMode.SONG)
                                    if (appSettings.autoOpenPlayerScreen) {
                                        isPlayerExpanded = true
                                    }
                                },
                                onToggleFavorite = viewModel::toggleFavorite,
                                onAddToPlaylist = { trackToAddToPlaylist = it },
                                onToggleDownload = viewModel::toggleOfflineDownload,
                                onOpenTrackOptions = { trackForOptions = it },
                                onBack = { showSearch = false }
                            )
                        } else {
                            when (currentDest) {
                                RootDestination.HOME -> HomeScreen(
                                    feedState = feedState,
                                    currentPlayingTrackId = playbackState.currentTrack?.id,
                                    favorites = favorites,
                                    cachedTracks = cachedTracks,
                                    offlineOnly = offlineOnly,
                                    homeContentCount = appSettings.homeContentCount,
                                    dynamicSections = homeDynamicSections,
                                    recentlyPlayed = recentlyPlayed,
                                    upNextQueue = playbackState.queue,
                                    currentQueueIndex = playbackState.currentIndex,
                                    onMoodSelected = viewModel::loadHomeFeed,
                                    onPlayTrack = { track, queue, _ ->
                                        viewModel.playTrack(track, queue, PlayerMode.SONG)
                                        if (appSettings.autoOpenPlayerScreen) {
                                            isPlayerExpanded = true
                                        }
                                    },
                                    onStartRadio = viewModel::startRadio,
                                    onSelectQueueIndex = { idx ->
                                        viewModel.playerController.skipToQueueIndex(idx)
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onAddToPlaylist = { trackToAddToPlaylist = it },
                                    onToggleDownload = viewModel::toggleOfflineDownload,
                                    onOpenTrackOptions = { trackForOptions = it },
                                    onOpenLibraryOffline = {
                                        libraryTab = LibraryTab.OFFLINE
                                        currentDest = RootDestination.LIBRARY
                                    }
                                )
                                RootDestination.SAMPLES -> SamplesScreen(
                                    tracks = feedState.tracks,
                                    favorites = favorites,
                                    cachedTracks = cachedTracks,
                                    onPlaySong = { track, queue ->
                                        viewModel.playTrack(track, queue, PlayerMode.SONG)
                                        if (appSettings.autoOpenPlayerScreen) {
                                            isPlayerExpanded = true
                                        }
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onAddToPlaylist = { trackToAddToPlaylist = it },
                                    onToggleDownload = viewModel::toggleOfflineDownload,
                                    onOpenTrackOptions = { trackForOptions = it }
                                )
                                RootDestination.EXPLORE -> ExploreScreen(
                                    charts = feedState.charts,
                                    cachedTracks = cachedTracks,
                                    favorites = favorites,
                                    onPlayTrack = { track, queue, _ ->
                                        viewModel.playTrack(track, queue, PlayerMode.SONG)
                                        if (appSettings.autoOpenPlayerScreen) {
                                            isPlayerExpanded = true
                                        }
                                    },
                                    onOpenTrackOptions = { trackForOptions = it },
                                    onSelectMoodInHome = { mood ->
                                        viewModel.loadHomeFeed(mood)
                                        currentDest = RootDestination.HOME
                                    }
                                )
                                RootDestination.LIBRARY -> LibraryScreen(
                                    activeTab = libraryTab,
                                    onTabSelected = { libraryTab = it },
                                    playlistsState = playlistsState,
                                    favoritesState = favoritesState,
                                    recentlyPlayed = recentlyPlayed,
                                    selectedPlaylistId = selectedPlaylistId,
                                    selectedPlaylistTracksState = selectedPlaylistTracksState,
                                    cachedTracks = cachedTracks,
                                    totalCacheBytes = viewModel.getTotalCacheBytes(),
                                    offlineOnly = offlineOnly,
                                    widgetSettings = widgetSettings,
                                    currentPlayingTrackId = playbackState.currentTrack?.id,
                                    onSelectPlaylist = viewModel::selectPlaylist,
                                    onCreatePlaylistClick = { showCreatePlaylistDialog = true },
                                    onDeletePlaylist = viewModel::deletePlaylist,
                                    onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
                                    onClearRecentlyPlayed = viewModel::clearRecentlyPlayed,
                                    onPlayTrack = { track, queue, _ ->
                                        viewModel.playTrack(track, queue, PlayerMode.SONG)
                                        if (appSettings.autoOpenPlayerScreen) {
                                            isPlayerExpanded = true
                                        }
                                    },
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onAddToPlaylist = { trackToAddToPlaylist = it },
                                    onToggleDownload = viewModel::toggleOfflineDownload,
                                    onOpenTrackOptions = { trackForOptions = it },
                                    onClearCache = viewModel::clearAllCache,
                                    onOfflineOnlyChanged = viewModel::setOfflineOnly,
                                    onUpdateWidgetCustomization = viewModel::updateWidgetCustomization
                                )
                                    RootDestination.SETTINGS -> SettingsScreen(
                                        appSettings = appSettings,
                                        cachedTracks = cachedTracks,
                                        imageCacheBytes = imageCacheBytes,
                                        batteryOptimizationIgnored = batteryOptimizationIgnored,
                                        onThemeModeChanged = viewModel::setThemeMode,
                                        onLanguageSelected = viewModel::setLanguageTag,
                                        onPlayerUiStyleChanged = viewModel::setPlayerUiStyle,
                                        onDiscoverModeChanged = viewModel::setDiscoverContentMode,
                                        onDiscoverRegionChanged = viewModel::setDiscoverRegionCode,
                                        onHomeContentCountChanged = viewModel::setHomeContentCount,
                                        onCacheHomeFeedDataChanged = viewModel::setCacheHomeFeedData,
                                        onClearImagesCache = viewModel::clearImagesCache,
                                        onRefreshImageCacheSize = viewModel::refreshImageCacheSize,
                                        onStreamingQualityChanged = viewModel::setStreamingQuality,
                                        onLoudnessNormalizationChanged = viewModel::setLoudnessNormalization,
                                        onCacheSongsChanged = viewModel::setCacheSongs,
                                        onSkipSilenceChanged = viewModel::setSkipSilence,
                                        onRestoreLastPlaybackSessionChanged = viewModel::setRestoreLastPlaybackSession,
                                        onAutoOpenPlayerScreenChanged = viewModel::setAutoOpenPlayerScreen,
                                        onUpdateEqualizer = viewModel::updateEqualizer,
                                        onStopMusicOnTaskClearChanged = viewModel::setStopMusicOnTaskClear,
                                        onRefreshBatteryOptimization = viewModel::refreshBatteryOptimizationStatus,
                                        onAutoDownloadFavoritesChanged = viewModel::setAutoDownloadFavorites,
                                        onDownloadFileFormatChanged = viewModel::setDownloadFileFormat,
                                        onExportLocationPicked = viewModel::setExportLocation,
                                        onExportDownloadedFiles = viewModel::exportDownloadedFiles
                                    )
                                }
                            }

                        if (isWideScreen && !isPlayerExpanded) {
                            Box(modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) {
                                val wideMiniFav = playbackState.currentTrack?.let { cur ->
                                    favorites.any { it.trackId == cur.sanitizedDocId || it.id == cur.sanitizedDocId }
                                } ?: false
                                MiniPlayerBar(
                                    playbackState = playbackState,
                                    isFavorite = wideMiniFav,
                                    onExpandClick = { isPlayerExpanded = true },
                                    onOpenLyrics = {
                                        openLyricsRequestId++
                                        isPlayerExpanded = true
                                    },
                                    onToggleFavorite = {
                                        playbackState.currentTrack?.let { viewModel.toggleFavorite(it) }
                                    },
                                    onTogglePlayPause = {
                                        viewModel.playerController.togglePlayPause()
                                    },
                                    onSkipNext = {
                                        viewModel.playerController.skipToNext()
                                    },
                                    onSeekTo = { posMs ->
                                        viewModel.playerController.seekTo(posMs)
                                    },
                                    onOpenTrackOptions = { trackForOptions = it }
                                )
                            }
                        }
                    }
                }
            }

            // Audio-only YouTube fallback engine host (kept 1dp invisible so FullPlayer always displays song thumbnail)
            val curTrack = playbackState.currentTrack
            if (curTrack != null &&
                playbackState.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME &&
                !curTrack.youtubeVideoId.isNullOrBlank()
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(1.dp)
                        .alpha(0.01f)
                ) {
                    YouTubeIFramePlayer(
                        videoId = curTrack.youtubeVideoId.orEmpty(),
                        commands = viewModel.playerController.youtubeCommands,
                        errorText = playbackState.playerError,
                        streamingQuality = appSettings.streamingQuality,
                        languageTag = appSettings.languageTag,
                        onReady = { viewModel.playerController.onYouTubeReady() },
                        onStateChanged = { playing, buffering, ended ->
                            viewModel.playerController.onYouTubeStateChanged(playing, buffering, ended)
                        },
                        onProgress = { posMs, durMs ->
                            viewModel.playerController.onYouTubeProgress(posMs, durMs)
                        },
                        onError = { code, err ->
                            viewModel.playerController.onYouTubeError(code, err)
                        },
                        onSkipNext = { viewModel.playerController.skipToNext() },
                        onDetached = { viewModel.playerController.onYouTubeDetached() }
                    )
                }
            }

            // Full-Screen Now Playing Sheet (always shows song thumbnail synced with dynamic palette)
            if (curTrack != null) {
                val sheetOffsetY by animateIntAsState(
                    targetValue = if (isPlayerExpanded) 0 else containerHeightPx,
                    label = "full_player_sheet_offset"
                )
                val isFav = favorites.any {
                    it.trackId == curTrack.sanitizedDocId || it.id == curTrack.sanitizedDocId
                }
                val dlStatus = DownloadStatus.fromRaw(cachedMap[curTrack.id]?.downloadStatus)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .offset { IntOffset(0, sheetOffsetY) }
                ) {
                    FullPlayerSheet(
                        isExpanded = isPlayerExpanded,
                        playbackState = playbackState,
                        songPalette = songPalette,
                        isFavorite = isFav,
                        downloadStatus = dlStatus,
                        playerUiStyle = appSettings.playerUiStyle,
                        lyricsState = lyricsState,
                        openLyricsRequestId = openLyricsRequestId,
                        onCollapse = { isPlayerExpanded = false },
                        onTogglePlayPause = { viewModel.playerController.togglePlayPause() },
                        onSeekTo = { viewModel.playerController.seekTo(it) },
                        onSeekRelative = { viewModel.playerController.seekRelative(it) },
                        onSkipNext = { viewModel.playerController.skipToNext() },
                        onSkipPrevious = { viewModel.playerController.skipToPrevious() },
                        onSelectQueueIndex = { viewModel.playerController.skipToQueueIndex(it) },
                        onMoveQueueItem = viewModel::moveQueueItem,
                        onRemoveQueueItem = viewModel::removeQueueItem,
                        onToggleShuffle = { viewModel.playerController.toggleShuffle() },
                        onCycleRepeat = { viewModel.playerController.cycleRepeatMode() },
                        onToggleFavorite = viewModel::toggleFavorite,
                        onAddToPlaylist = { trackToAddToPlaylist = it },
                        onToggleDownload = viewModel::toggleOfflineDownload,
                        onOpenTrackOptions = { trackForOptions = it },
                        onOpenSleepTimer = { showSleepTimerSheet = true },
                        onRetryPlayback = {
                            viewModel.playTrack(curTrack, playbackState.queue, PlayerMode.SONG)
                        },
                        onRetryLyrics = viewModel::retryLoadLyrics
                    )
                }
            }
        }

        if (showSleepTimerSheet) {
            SleepTimerSheet(
                sleepTimer = playbackState.sleepTimer,
                onSelectOption = viewModel::setSleepTimer,
                onDismiss = { showSleepTimerSheet = false }
            )
        }

        if (showAccountSheet) {
            AccountSettingsSheet(
                userName = userName,
                userEmail = userEmail,
                themeMode = themeMode,
                offlineOnly = offlineOnly,
                bridgeSettings = bridgeSettings,
                bridgeConnectionState = bridgeConnectionState,
                onThemeModeChanged = viewModel::setThemeMode,
                onOfflineOnlyChanged = viewModel::setOfflineOnly,
                onTestAndSaveBridge = viewModel::testAndSaveBridgeSettings,
                onOpenWidgetSettings = {
                    libraryTab = LibraryTab.WIDGET
                    currentDest = RootDestination.LIBRARY
                    showSearch = false
                    isPlayerExpanded = false
                },
                onSignOutClick = onSignOut,
                onDismiss = { showAccountSheet = false }
            )
        }

        if (showCreatePlaylistDialog) {
            CreatePlaylistDialog(
                onConfirm = { name, desc -> viewModel.createPlaylist(name, desc) },
                onDismiss = { showCreatePlaylistDialog = false }
            )
        }

        trackToAddToPlaylist?.let { pendingTrack ->
            AddToPlaylistSheet(
                track = pendingTrack,
                playlists = playlists,
                onSelectPlaylist = { plId -> viewModel.addTrackToPlaylist(plId, pendingTrack) },
                onCreateNewPlaylistClick = {
                    trackToAddToPlaylist = null
                    showCreatePlaylistDialog = true
                },
                onDismiss = { trackToAddToPlaylist = null }
            )
        }

        trackForOptions?.let { selectedTrack ->
            val isOptFavorite = favorites.any {
                it.trackId == selectedTrack.sanitizedDocId || it.id == selectedTrack.sanitizedDocId
            }
            val optDownloadStatus = DownloadStatus.fromRaw(cachedMap[selectedTrack.id]?.downloadStatus)
            TrackOptionsBottomSheet(
                track = selectedTrack,
                isFavorite = isOptFavorite,
                downloadStatus = optDownloadStatus,
                onDismiss = { trackForOptions = null },
                onToggleFavorite = viewModel::toggleFavorite,
                onStartRadio = viewModel::startRadio,
                onPlayNext = viewModel::playNext,
                onAddToPlaylist = { trackToAddToPlaylist = it },
                onEnqueueSong = viewModel::enqueueTrack,
                onGoToAlbum = viewModel::openAlbumSheet,
                onViewArtist = viewModel::openArtistSheet,
                onToggleDownload = viewModel::toggleOfflineDownload
            )
        }

        if (detailSheetState !is TrackDetailSheetState.Closed) {
            ArtistOrAlbumBottomSheet(
                state = detailSheetState,
                currentPlayingTrackId = playbackState.currentTrack?.id,
                favorites = favorites,
                cachedTracks = cachedTracks,
                onPlayTrack = { track, queue, _ ->
                    viewModel.playTrack(track, queue, PlayerMode.SONG)
                    if (appSettings.autoOpenPlayerScreen) {
                        isPlayerExpanded = true
                    }
                },
                onToggleFavorite = viewModel::toggleFavorite,
                onAddToPlaylist = { trackToAddToPlaylist = it },
                onToggleDownload = viewModel::toggleOfflineDownload,
                onOpenTrackOptions = { trackForOptions = it },
                onDismiss = viewModel::closeDetailSheet
            )
        }
        }
    }
}

private fun destinationIcon(dest: RootDestination, selected: Boolean) = when (dest) {
    RootDestination.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    RootDestination.SAMPLES -> if (selected) Icons.Filled.PlayCircle else Icons.Outlined.PlayCircle
    RootDestination.EXPLORE -> if (selected) Icons.Filled.Explore else Icons.Outlined.Explore
    RootDestination.LIBRARY -> if (selected) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic
    RootDestination.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
