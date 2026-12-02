package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.SyncRepository
import com.example.data.local.BridgeSettings
import com.example.data.local.CachedTrackDao
import com.example.data.local.CachedTrackEntity
import com.example.data.local.MediaCacheProvider
import com.example.data.local.WidgetLayoutMode
import com.example.data.local.WidgetPreferencesStore
import com.example.data.local.WidgetSettings
import com.example.data.local.WidgetThemeStyle
import com.example.data.remote.LyricsRepository
import com.example.data.remote.YouTubeRepository
import com.example.model.AppSettings
import com.example.model.CategorizedSearchResults
import com.example.model.DiscoverContentMode
import com.example.model.DownloadFileFormat
import com.example.model.DownloadStatus
import com.example.model.EqualizerPreset
import com.example.model.FavoriteTrackDoc
import com.example.model.HomeDynamicSections
import com.example.model.MediaTrack
import com.example.model.MoodCategory
import com.example.model.PlayerMode
import com.example.model.PlayerUiStyle
import com.example.model.PlaylistDoc
import com.example.model.PlaylistTrackDoc
import com.example.model.SearchPlaylistItem
import com.example.model.SearchSuggestionItem
import com.example.model.StreamingQuality
import com.example.model.ThemeMode
import com.example.model.TrackLyrics
import com.example.model.UiState
import com.example.player.PlaybackUiState
import com.example.player.PlayerController
import com.example.player.SleepTimerOption
import com.example.util.LanguageCatalog
import com.example.util.OfflineExportManager
import com.example.util.SongDynamicPalette
import com.example.util.ThumbnailColorExtractor
import com.example.widget.pushWidgetRevisionUpdate
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FeedUiState(
    val selectedMood: MoodCategory = MoodCategory.ALL,
    val tracks: List<MediaTrack> = emptyList(),
    val charts: List<MediaTrack> = emptyList(),
    val searchResults: List<MediaTrack> = emptyList(),
    val searchQuery: String = "",
    val isLoadingFeed: Boolean = true,
    val isSearching: Boolean = false,
    val isUsingLiveYouTubeApi: Boolean = false,
    val apiStatusBanner: String? = null
)

sealed interface BridgeConnectionState {
    data object Idle : BridgeConnectionState
    data object Testing : BridgeConnectionState
    data class Connected(val message: String) : BridgeConnectionState
    data class Error(val message: String) : BridgeConnectionState
}

sealed interface TrackDetailSheetState {
    data object Closed : TrackDetailSheetState
    data class Loading(val title: String, val subtitle: String) : TrackDetailSheetState
    data class Loaded(
        val title: String,
        val subtitle: String,
        val tracks: List<MediaTrack>
    ) : TrackDetailSheetState
}

sealed interface LyricsUiState {
    data object Idle : LyricsUiState
    data class Loading(val trackId: String) : LyricsUiState
    data class Loaded(val lyrics: TrackLyrics) : LyricsUiState
    data class Unavailable(val trackId: String, val reason: String) : LyricsUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class PulseViewModel(
    private val syncRepository: SyncRepository,
    private val youtubeRepository: YouTubeRepository,
    private val cachedTrackDao: CachedTrackDao,
    private val mediaCacheProvider: MediaCacheProvider,
    private val widgetPreferencesStore: WidgetPreferencesStore,
    val playerController: PlayerController,
    appContext: Context,
    private val currentUserId: String,
    private val displayName: String?,
    private val lyricsRepository: LyricsRepository = LyricsRepository()
) : ViewModel() {

    private val context = appContext.applicationContext

    private val _feedState = MutableStateFlow(FeedUiState())
    val feedState: StateFlow<FeedUiState> = _feedState.asStateFlow()

    private val _selectedPlaylistId = MutableStateFlow<String?>(null)
    val selectedPlaylistId: StateFlow<String?> = _selectedPlaylistId.asStateFlow()

    private val _actionMessage = MutableStateFlow<String?>(null)
    val actionMessage: StateFlow<String?> = _actionMessage.asStateFlow()

    val playbackState: StateFlow<PlaybackUiState> = playerController.uiState

    val appSettings: StateFlow<AppSettings> = widgetPreferencesStore.appSettingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), AppSettings())

    val themeMode: StateFlow<ThemeMode> = widgetPreferencesStore.themeModeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ThemeMode.DARK)

    val offlineOnly: StateFlow<Boolean> = syncRepository.observeUserProfile(currentUserId)
        .map { profile -> profile?.offlineOnly ?: false }
        .catch { error ->
            val firestoreError = unwrapFirestoreError(error)
            if (firestoreError == null && error is CancellationException) throw error
            emit(false)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    val playlistsState: StateFlow<UiState<List<PlaylistDoc>>> = syncRepository.observePlaylists(currentUserId)
        .toUiStateFlow("playlists")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val favoritesState: StateFlow<UiState<List<FavoriteTrackDoc>>> = syncRepository.observeFavorites(currentUserId)
        .onEach { favDocs ->
            val tracks = favDocs.map { it.toMediaTrack() }
            widgetPreferencesStore.updateWidgetFavorites(tracks)
            runCatching { pushWidgetRevisionUpdate(context) }
        }
        .toUiStateFlow("favorites")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Loading)

    val selectedPlaylistTracksState: StateFlow<UiState<List<PlaylistTrackDoc>>> = _selectedPlaylistId
        .flatMapLatest { playlistId ->
            if (playlistId.isNullOrBlank()) {
                flowOf(UiState.Success(emptyList()))
            } else {
                syncRepository.observePlaylistTracks(currentUserId, playlistId)
                    .toUiStateFlow("playlist tracks")
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UiState.Success(emptyList()))

    val cachedTracks: StateFlow<List<CachedTrackEntity>> = cachedTrackDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val widgetSettings: StateFlow<WidgetSettings> = widgetPreferencesStore.widgetSettingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), WidgetSettings())

    val bridgeSettings: StateFlow<BridgeSettings> = widgetPreferencesStore.bridgeSettingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), BridgeSettings())

    private val _bridgeConnectionState = MutableStateFlow<BridgeConnectionState>(BridgeConnectionState.Idle)
    val bridgeConnectionState: StateFlow<BridgeConnectionState> = _bridgeConnectionState.asStateFlow()

    private val _detailSheetState = MutableStateFlow<TrackDetailSheetState>(TrackDetailSheetState.Closed)
    val detailSheetState: StateFlow<TrackDetailSheetState> = _detailSheetState.asStateFlow()

    private val _imageCacheBytes = MutableStateFlow(OfflineExportManager.getImageCacheBytes(context))
    val imageCacheBytes: StateFlow<Long> = _imageCacheBytes.asStateFlow()

    private val _batteryOptimizationIgnored = MutableStateFlow(checkBatteryOptimizationIgnored())
    val batteryOptimizationIgnored: StateFlow<Boolean> = _batteryOptimizationIgnored.asStateFlow()

    private val _songDynamicPalette = MutableStateFlow<SongDynamicPalette?>(null)
    val songDynamicPalette: StateFlow<SongDynamicPalette?> = _songDynamicPalette.asStateFlow()

    val recentSearches: StateFlow<List<String>> = widgetPreferencesStore.recentSearchesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    val recentlyPlayed: StateFlow<List<MediaTrack>> = widgetPreferencesStore.recentlyPlayedFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    private val _searchSuggestions = MutableStateFlow<List<SearchSuggestionItem>>(emptyList())
    val searchSuggestions: StateFlow<List<SearchSuggestionItem>> = _searchSuggestions.asStateFlow()

    private val _categorizedSearch = MutableStateFlow(CategorizedSearchResults())
    val categorizedSearch: StateFlow<CategorizedSearchResults> = _categorizedSearch.asStateFlow()

    private val _homeDynamicSections = MutableStateFlow(HomeDynamicSections())
    val homeDynamicSections: StateFlow<HomeDynamicSections> = _homeDynamicSections.asStateFlow()

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    private var searchDebounceJob: Job? = null
    private var lyricsFetchJob: Job? = null
    private var dynamicHomeJob: Job? = null
    private var lastDynamicAnchorId: String? = null

    init {
        viewModelScope.launch {
            syncRepository.ensureUserProfile(currentUserId, displayName)
        }
        viewModelScope.launch {
            val initial = widgetPreferencesStore.getAppSettingsSnapshot()
            mediaCacheProvider.cacheSongsEnabled = initial.cacheSongs
        }
        viewModelScope.launch {
            playerController.playerNotices.collect { notice ->
                _actionMessage.value = notice
            }
        }
        viewModelScope.launch {
            playbackState
                .map { it.currentTrack?.thumbnailUrl.orEmpty() }
                .distinctUntilChanged()
                .collect { thumbUrl ->
                    _songDynamicPalette.value = if (thumbUrl.isBlank()) {
                        null
                    } else {
                        ThumbnailColorExtractor.extractPalette(context, thumbUrl)
                    }
                }
        }
        viewModelScope.launch {
            playbackState
                .map { it.currentTrack }
                .distinctUntilChangedBy { it?.id }
                .collect { track ->
                    if (track != null) {
                        viewModelScope.launch(Dispatchers.IO) {
                            widgetPreferencesStore.recordRecentlyPlayed(track)
                        }
                        loadLyricsForTrack(track)
                        loadDynamicHomeForTrack(track)
                    } else {
                        _lyricsState.value = LyricsUiState.Idle
                    }
                }
        }
        loadHomeFeed(MoodCategory.ALL)
        loadCharts()
    }

    fun loadHomeFeed(mood: MoodCategory) {
        _feedState.update { it.copy(selectedMood = mood, isLoadingFeed = true) }
        viewModelScope.launch {
            val result = youtubeRepository.fetchHomeFeed(mood)
            _feedState.update {
                it.copy(
                    tracks = result.tracks,
                    isLoadingFeed = false,
                    isUsingLiveYouTubeApi = result.isUsingLiveApi,
                    apiStatusBanner = result.statusMessage
                )
            }
        }
    }

    fun loadCharts() {
        viewModelScope.launch {
            val charts = youtubeRepository.fetchCharts()
            _feedState.update { it.copy(charts = charts) }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _feedState.update { it.copy(searchQuery = query) }
        searchDebounceJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            _searchSuggestions.value = emptyList()
            _categorizedSearch.value = CategorizedSearchResults()
            _feedState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }

        val instantLocal = buildInstantSuggestions(trimmed, remoteStrings = emptyList())
        _searchSuggestions.value = instantLocal
        _feedState.update { it.copy(isSearching = true) }

        searchDebounceJob = viewModelScope.launch {
            delay(275L)
            val userPlaylists = (playlistsState.value as? UiState.Success)?.data.orEmpty()
            coroutineScope {
                val suggestionsDeferred = async {
                    runCatching { youtubeRepository.fetchSearchSuggestions(trimmed) }.getOrDefault(emptyList())
                }
                val categorizedDeferred = async {
                    runCatching { youtubeRepository.searchCategorized(trimmed, userPlaylists) }
                        .getOrDefault(CategorizedSearchResults(query = trimmed))
                }
                val remoteSuggestions = suggestionsDeferred.await()
                val categorized = categorizedDeferred.await()

                // Discard stale updates if query changed while in flight
                if (_feedState.value.searchQuery.trim() != trimmed) return@coroutineScope
                _searchSuggestions.value = buildInstantSuggestions(trimmed, remoteSuggestions)
                _categorizedSearch.value = categorized
                _feedState.update {
                    it.copy(
                        searchResults = categorized.songs,
                        isSearching = false
                    )
                }
            }
        }
    }

    fun executeSearch(
        query: String = _feedState.value.searchQuery,
        filter: String? = null
    ) {
        searchDebounceJob?.cancel()
        val trimmed = query.trim()
        _feedState.update { it.copy(searchQuery = query, isSearching = trimmed.isNotBlank()) }
        if (trimmed.isBlank()) {
            _searchSuggestions.value = emptyList()
            _categorizedSearch.value = CategorizedSearchResults()
            _feedState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }

        viewModelScope.launch {
            widgetPreferencesStore.recordRecentSearch(trimmed)
            val userPlaylists = (playlistsState.value as? UiState.Success)?.data.orEmpty()
            if (filter == "songs") {
                val songs = youtubeRepository.search(trimmed, "songs")
                _categorizedSearch.update {
                    it.copy(
                        query = trimmed,
                        topResult = songs.firstOrNull(),
                        songs = songs
                    )
                }
                _feedState.update { it.copy(searchResults = songs, isSearching = false) }
            } else {
                val categorized = youtubeRepository.searchCategorized(trimmed, userPlaylists)
                _categorizedSearch.value = categorized
                _feedState.update { it.copy(searchResults = categorized.songs, isSearching = false) }
            }
        }
    }

    fun playSuggestionOrQuery(suggestion: SearchSuggestionItem) {
        searchDebounceJob?.cancel()
        viewModelScope.launch {
            widgetPreferencesStore.recordRecentSearch(suggestion.text)
            if (suggestion.matchedTrack != null) {
                val track = suggestion.matchedTrack
                val pool = (_categorizedSearch.value.songs + _feedState.value.tracks + track)
                    .distinctBy { it.id }
                playTrack(track, pool, PlayerMode.SONG)
                _feedState.update { it.copy(searchQuery = suggestion.text) }
                return@launch
            }
            _feedState.update { it.copy(searchQuery = suggestion.text, isSearching = true) }
            val userPlaylists = (playlistsState.value as? UiState.Success)?.data.orEmpty()
            val categorized = youtubeRepository.searchCategorized(suggestion.text, userPlaylists)
            _categorizedSearch.value = categorized
            _feedState.update { it.copy(searchResults = categorized.songs, isSearching = false) }
            val trackToPlay = categorized.topResult ?: categorized.songs.firstOrNull()
            if (trackToPlay != null) {
                val queue = (listOf(trackToPlay) + categorized.songs).distinctBy { it.id }
                playTrack(trackToPlay, queue, PlayerMode.SONG)
            }
        }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            widgetPreferencesStore.removeRecentSearch(query)
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch {
            widgetPreferencesStore.clearRecentSearches()
        }
    }

    fun clearRecentlyPlayed() {
        viewModelScope.launch {
            widgetPreferencesStore.clearRecentlyPlayed()
            _actionMessage.value = "Recently played history cleared"
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        playerController.moveQueueItem(fromIndex, toIndex)
    }

    fun removeQueueItem(index: Int) {
        playerController.removeQueueItem(index)
    }

    fun retryLoadLyrics() {
        val current = playbackState.value.currentTrack ?: return
        loadLyricsForTrack(current)
    }

    fun openPlaylistFromSearch(item: SearchPlaylistItem, onNavigateToUserPlaylist: (String) -> Unit) {
        if (item.isUserPlaylist) {
            selectPlaylist(item.id)
            onNavigateToUserPlaylist(item.id)
            return
        }
        _detailSheetState.value = TrackDetailSheetState.Loading(
            title = item.title,
            subtitle = item.subtitle
        )
        viewModelScope.launch {
            val tracks = youtubeRepository.search("${item.title} ${item.subtitle}", "songs")
            _detailSheetState.value = TrackDetailSheetState.Loaded(
                title = item.title,
                subtitle = "${item.subtitle} • ${tracks.size} tracks",
                tracks = tracks
            )
        }
    }

    private fun buildInstantSuggestions(query: String, remoteStrings: List<String>): List<SearchSuggestionItem> {
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<SearchSuggestionItem>()
        val allKnownTracks = (recentlyPlayed.value +
            _categorizedSearch.value.songs +
            _feedState.value.tracks +
            _feedState.value.charts +
            cachedTracks.value.map { it.toMediaTrack() } +
            YouTubeRepository.builtInCatalog).distinctBy { it.id }

        recentSearches.value
            .filter { it.contains(query, ignoreCase = true) }
            .take(3)
            .forEach { recent ->
                if (seen.add(recent.lowercase())) {
                    val directMatch = allKnownTracks.firstOrNull {
                        it.title.equals(recent, ignoreCase = true) ||
                            it.title.contains(recent, ignoreCase = true)
                    }
                    result += SearchSuggestionItem(text = recent, isRecent = true, matchedTrack = directMatch)
                }
            }

        allKnownTracks
            .filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true)
            }
            .take(4)
            .forEach { track ->
                val label = "${track.title} • ${track.artist}"
                if (seen.add(track.title.lowercase())) {
                    result += SearchSuggestionItem(text = label, isRecent = false, matchedTrack = track)
                }
            }

        remoteStrings.forEach { text ->
            val key = text.lowercase()
            if (seen.add(key)) {
                val trackMatch = allKnownTracks.firstOrNull { it.title.equals(text, ignoreCase = true) }
                result += SearchSuggestionItem(text = text, isRecent = false, matchedTrack = trackMatch)
            }
        }
        return result.take(8)
    }

    private fun loadLyricsForTrack(track: MediaTrack) {
        lyricsFetchJob?.cancel()
        _lyricsState.value = LyricsUiState.Loading(track.id)
        lyricsFetchJob = viewModelScope.launch {
            val langCode = LanguageCatalog.resolveApiLanguageCode(appSettings.value.languageTag)
            val regionCode = appSettings.value.discoverRegionCode
            val fetched = runCatching {
                lyricsRepository.getLyricsForTrack(
                    track = track,
                    languageCode = langCode,
                    regionCode = regionCode
                )
            }.getOrNull()
            if (playbackState.value.currentTrack?.id != track.id) return@launch
            _lyricsState.value = if (fetched != null && fetched.lines.isNotEmpty()) {
                LyricsUiState.Loaded(fetched)
            } else {
                LyricsUiState.Unavailable(
                    trackId = track.id,
                    reason = "Lyrics not available for this track"
                )
            }
        }
    }

    private fun loadDynamicHomeForTrack(track: MediaTrack) {
        if (lastDynamicAnchorId == track.id && _homeDynamicSections.value.moreLikeTrack.isNotEmpty()) return
        lastDynamicAnchorId = track.id
        dynamicHomeJob?.cancel()
        _homeDynamicSections.update {
            it.copy(
                anchorTrack = track,
                artistName = track.artist.split(",", "&").firstOrNull()?.trim().orEmpty(),
                isLoading = true
            )
        }
        dynamicHomeJob = viewModelScope.launch {
            val dynamic = youtubeRepository.fetchRelatedRecommendations(track)
            if (playbackState.value.currentTrack?.id != track.id) return@launch
            _homeDynamicSections.value = dynamic
        }
    }

    fun testAndSaveBridgeSettings(enabled: Boolean, baseUrl: String, apiToken: String) {
        val trimmedUrl = baseUrl.trim().trimEnd('/')
        if (enabled || trimmedUrl.isNotBlank()) {
            val validationError = youtubeRepository.validateBridgeUrl(trimmedUrl)
            if (validationError != null) {
                _bridgeConnectionState.value = BridgeConnectionState.Error(validationError)
                return
            }
        }

        viewModelScope.launch {
            widgetPreferencesStore.updateBridgeSettings(
                enabled = enabled,
                baseUrl = trimmedUrl,
                apiToken = apiToken
            )
            if (!enabled && trimmedUrl.isBlank()) {
                _bridgeConnectionState.value = BridgeConnectionState.Idle
                loadHomeFeed(_feedState.value.selectedMood)
                loadCharts()
                return@launch
            }
            if (trimmedUrl.isNotBlank()) {
                _bridgeConnectionState.value = BridgeConnectionState.Testing
                val result = youtubeRepository.testBridgeConnection(trimmedUrl, apiToken)
                result.onSuccess { health ->
                    val modeLabel = if (health.authenticated) "Authenticated" else "Public"
                    _bridgeConnectionState.value = BridgeConnectionState.Connected(
                        "Connected to ${health.library.ifBlank { "ytmusicapi" }} ($modeLabel)"
                    )
                    if (enabled) {
                        loadHomeFeed(_feedState.value.selectedMood)
                        loadCharts()
                        _actionMessage.value = "Connected to Python ytmusicapi bridge"
                    }
                }.onFailure { err ->
                    _bridgeConnectionState.value = BridgeConnectionState.Error(
                        err.localizedMessage ?: "Unable to connect to Python server."
                    )
                }
            } else {
                _bridgeConnectionState.value = BridgeConnectionState.Idle
                loadHomeFeed(_feedState.value.selectedMood)
                loadCharts()
            }
        }
    }

    fun playTrack(track: MediaTrack, queue: List<MediaTrack>, mode: PlayerMode? = null) {
        val resolvedMode = mode ?: playerController.uiState.value.playerMode
        playerController.playTrack(track, queue, resolvedMode)

        val ytId = track.youtubeVideoId
        if (!ytId.isNullOrBlank() && queue.size <= 3) {
            viewModelScope.launch {
                val radio = youtubeRepository.fetchRadioQueue(ytId)
                playerController.appendRadioQueueIfCurrent(track.id, radio)
            }
        }
    }

    fun startRadio(track: MediaTrack) {
        val fallbackPool = (_feedState.value.tracks + _feedState.value.charts + YouTubeRepository.builtInCatalog)
            .filter { it.id != track.id }
            .distinctBy { it.id }
            .take(15)
        playerController.playTrack(track, listOf(track) + fallbackPool, PlayerMode.SONG)
        _actionMessage.value = "Starting radio for \"${track.title}\""

        viewModelScope.launch {
            val ytId = track.youtubeVideoId
            val radio = if (!ytId.isNullOrBlank()) {
                youtubeRepository.fetchRadioQueue(ytId)
            } else {
                youtubeRepository.fetchArtistTracks(track.artist.split(",").firstOrNull().orEmpty())
            }
            if (radio.isNotEmpty()) {
                playerController.replaceUpcomingWithRadio(track.id, radio)
            }
        }
    }

    fun playNext(track: MediaTrack) {
        playerController.playNext(track)
        _actionMessage.value = "Playing \"${track.title}\" next"
    }

    fun enqueueTrack(track: MediaTrack) {
        playerController.enqueueTrack(track)
        _actionMessage.value = "Added \"${track.title}\" to queue"
    }

    fun openArtistSheet(artistName: String) {
        val clean = artistName.trim()
        if (clean.isBlank()) return
        _detailSheetState.value = TrackDetailSheetState.Loading(
            title = clean,
            subtitle = "Artist • Top songs & radio"
        )
        viewModelScope.launch {
            val tracks = youtubeRepository.fetchArtistTracks(clean)
            _detailSheetState.value = TrackDetailSheetState.Loaded(
                title = clean,
                subtitle = "${tracks.size} tracks by $clean",
                tracks = tracks
            )
        }
    }

    fun openAlbumSheet(track: MediaTrack) {
        val albumTitle = track.albumOrChannel.ifBlank { track.title }
        _detailSheetState.value = TrackDetailSheetState.Loading(
            title = albumTitle,
            subtitle = "Album / Single • ${track.artist}"
        )
        viewModelScope.launch {
            val fetched = youtubeRepository.fetchAlbumTracks(albumTitle, track.artist)
            val combined = (listOf(track) + fetched).distinctBy { it.id }
            _detailSheetState.value = TrackDetailSheetState.Loaded(
                title = albumTitle,
                subtitle = "${track.artist} • ${combined.size} tracks",
                tracks = combined
            )
        }
    }

    fun closeDetailSheet() {
        _detailSheetState.value = TrackDetailSheetState.Closed
    }

    fun playTrackByIdFromWidget(trackId: String) {
        val allCandidates = _feedState.value.tracks +
            _feedState.value.charts +
            YouTubeRepository.builtInCatalog +
            cachedTracks.value.map { it.toMediaTrack() }
        val match = allCandidates.firstOrNull { it.id == trackId }
            ?: (favoritesState.value as? UiState.Success)?.data?.firstOrNull {
                it.trackId == trackId || it.id == trackId
            }?.toMediaTrack()
        if (match != null) {
            playTrack(match, allCandidates.distinctBy { it.id })
        }
    }

    fun toggleFavorite(track: MediaTrack) {
        val currentFavs = (favoritesState.value as? UiState.Success)?.data.orEmpty()
        val isFav = currentFavs.any { it.trackId == track.sanitizedDocId || it.id == track.sanitizedDocId }
        viewModelScope.launch {
            val result = syncRepository.setFavorite(currentUserId, track, !isFav)
            result.onSuccess {
                if (!isFav && appSettings.value.autoDownloadFavorites) {
                    val alreadyCachedOrRunning = cachedTracks.value.any {
                        it.trackId == track.id && (
                            it.downloadStatus == DownloadStatus.COMPLETED.name ||
                                it.downloadStatus == DownloadStatus.DOWNLOADING.name
                            )
                    }
                    if (!alreadyCachedOrRunning) {
                        playerController.downloadTrackOffline(track)
                        _actionMessage.value = "Added to Liked & auto-downloading offline"
                    } else {
                        _actionMessage.value = "Added to Liked & Synced"
                    }
                } else {
                    _actionMessage.value = if (!isFav) "Added to Liked & Synced" else "Removed from Liked"
                }
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Failed to sync favorite"
            }
        }
    }

    fun createPlaylist(name: String, description: String) {
        if (name.isBlank()) {
            _actionMessage.value = "Please enter a playlist name"
            return
        }
        viewModelScope.launch {
            val result = syncRepository.createPlaylist(currentUserId, name, description)
            result.onSuccess {
                _actionMessage.value = "Playlist \"$name\" synced to cloud"
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Failed to create playlist"
            }
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            if (_selectedPlaylistId.value == playlistId) {
                _selectedPlaylistId.value = null
            }
            val result = syncRepository.deletePlaylist(currentUserId, playlistId)
            result.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Failed to delete playlist"
            }
        }
    }

    fun selectPlaylist(playlistId: String?) {
        _selectedPlaylistId.value = playlistId
    }

    fun addTrackToPlaylist(playlistId: String, track: MediaTrack) {
        viewModelScope.launch {
            val result = syncRepository.addTrackToPlaylist(currentUserId, playlistId, track)
            result.onSuccess {
                _actionMessage.value = "Saved \"${track.title}\" to playlist"
            }.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Failed to save to playlist"
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackDocId: String) {
        viewModelScope.launch {
            val result = syncRepository.removeTrackFromPlaylist(currentUserId, playlistId, trackDocId)
            result.onFailure { err ->
                _actionMessage.value = err.localizedMessage ?: "Failed to remove track"
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            widgetPreferencesStore.setThemeMode(mode)
            syncRepository.updateUserPreferences(currentUserId, mode, offlineOnly.value)
            _actionMessage.value = "Theme set to ${mode.label}"
        }
    }

    fun setLanguageTag(tag: String) {
        viewModelScope.launch {
            widgetPreferencesStore.setLanguageTag(tag)
            val option = LanguageCatalog.findByCode(tag)
            _actionMessage.value = "Language set to ${option.englishName}"
            loadHomeFeed(_feedState.value.selectedMood)
            loadCharts()
        }
    }

    fun setPlayerUiStyle(style: PlayerUiStyle) {
        viewModelScope.launch {
            widgetPreferencesStore.setPlayerUiStyle(style)
            _actionMessage.value = "Player UI set to ${style.label}"
        }
    }

    fun setDiscoverContentMode(mode: DiscoverContentMode) {
        viewModelScope.launch {
            widgetPreferencesStore.setDiscoverContentMode(mode)
            _actionMessage.value = "Discover content: ${mode.label}"
            loadHomeFeed(_feedState.value.selectedMood)
        }
    }

    fun setDiscoverRegionCode(regionCode: String) {
        viewModelScope.launch {
            widgetPreferencesStore.setDiscoverRegionCode(regionCode)
            _actionMessage.value = "Discover region set to ${regionCode.uppercase()}"
            loadHomeFeed(_feedState.value.selectedMood)
            loadCharts()
        }
    }

    fun setHomeContentCount(count: Int) {
        viewModelScope.launch {
            val clamped = count.coerceIn(10, 50)
            widgetPreferencesStore.setHomeContentCount(clamped)
            _actionMessage.value = "Home content count set to $clamped"
            loadHomeFeed(_feedState.value.selectedMood)
        }
    }

    fun setCacheHomeFeedData(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setCacheHomeFeedData(enabled)
            _actionMessage.value = if (enabled) {
                "Home screen content caching enabled"
            } else {
                "Home screen content caching disabled & cleared"
            }
        }
    }

    fun refreshImageCacheSize() {
        _imageCacheBytes.value = OfflineExportManager.getImageCacheBytes(context)
    }

    fun clearImagesCache() {
        viewModelScope.launch(Dispatchers.IO) {
            OfflineExportManager.clearImageCache(context)
            _imageCacheBytes.value = OfflineExportManager.getImageCacheBytes(context)
            _actionMessage.value = "Images cache cleared"
        }
    }

    fun setStreamingQuality(quality: StreamingQuality) {
        viewModelScope.launch {
            widgetPreferencesStore.setStreamingQuality(quality)
            _actionMessage.value = "Streaming quality set to ${quality.label}"
        }
    }

    fun setLoudnessNormalization(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setLoudnessNormalization(enabled)
            _actionMessage.value = if (enabled) "Loudness normalization enabled" else "Loudness normalization disabled"
        }
    }

    fun setCacheSongs(enabled: Boolean) {
        viewModelScope.launch {
            mediaCacheProvider.cacheSongsEnabled = enabled
            widgetPreferencesStore.setCacheSongs(enabled)
            _actionMessage.value = if (enabled) "Song streaming cache enabled" else "Song streaming cache disabled"
        }
    }

    fun setSkipSilence(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setSkipSilence(enabled)
            _actionMessage.value = if (enabled) "Skip silence enabled" else "Skip silence disabled"
        }
    }

    fun setRestoreLastPlaybackSession(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setRestoreLastPlaybackSession(enabled)
            _actionMessage.value = if (enabled) {
                "Last playback session will be restored on launch"
            } else {
                "Session restore disabled"
            }
        }
    }

    fun setAutoOpenPlayerScreen(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setAutoOpenPlayerScreen(enabled)
            _actionMessage.value = if (enabled) {
                "Player screen will auto-open when playing a song"
            } else {
                "Auto-open player screen disabled"
            }
        }
    }

    fun updateEqualizer(enabled: Boolean, preset: EqualizerPreset, bandsMb: List<Int>) {
        viewModelScope.launch {
            widgetPreferencesStore.updateEqualizer(enabled, preset, bandsMb)
        }
    }

    fun setStopMusicOnTaskClear(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setStopMusicOnTaskClear(enabled)
            _actionMessage.value = if (enabled) {
                "Music will stop when task is cleared"
            } else {
                "Background playback continues when task is cleared"
            }
        }
    }

    fun refreshBatteryOptimizationStatus() {
        _batteryOptimizationIgnored.value = checkBatteryOptimizationIgnored()
    }

    private fun checkBatteryOptimizationIgnored(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }

    fun setAutoDownloadFavorites(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setAutoDownloadFavorites(enabled)
            if (enabled) {
                val favs = (favoritesState.value as? UiState.Success)?.data.orEmpty()
                val existingIds = cachedTracks.value.map { it.trackId }.toSet()
                favs.map { it.toMediaTrack() }
                    .filter { it.id !in existingIds }
                    .take(5)
                    .forEach { playerController.downloadTrackOffline(it) }
                _actionMessage.value = "Auto-download favorites enabled"
            } else {
                _actionMessage.value = "Auto-download favorites disabled"
            }
        }
    }

    fun setDownloadFileFormat(format: DownloadFileFormat) {
        viewModelScope.launch {
            widgetPreferencesStore.setDownloadFileFormat(format)
            _actionMessage.value = "Download format set to ${format.label}"
        }
    }

    fun setExportLocation(treeUri: Uri) {
        viewModelScope.launch {
            val label = OfflineExportManager.formatTreeUriLabel(treeUri)
            widgetPreferencesStore.setExportLocation(treeUri.toString(), label)
            _actionMessage.value = "Export folder set to $label"
        }
    }

    fun exportDownloadedFiles() {
        val uriString = appSettings.value.exportLocationUri
        if (uriString.isBlank()) {
            _actionMessage.value = "Please pick a Download file export location first"
            return
        }
        val completedCount = cachedTracks.value.count { it.downloadStatus == DownloadStatus.COMPLETED.name }
        if (completedCount == 0) {
            _actionMessage.value = "No completed offline downloads to export yet"
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                OfflineExportManager.exportOfflineTracksToTree(
                    context = context,
                    treeUri = Uri.parse(uriString),
                    cachedTracks = cachedTracks.value,
                    preferredFormat = appSettings.value.downloadFileFormat
                )
            }
            _actionMessage.value = when {
                result.exportedCount > 0 ->
                    "Exported ${result.exportedCount} file(s) to ${appSettings.value.exportLocationLabel.ifBlank { "selected folder" }}"
                result.skippedCount > 0 && result.failedCount == 0 ->
                    "All ${result.skippedCount} offline file(s) already exported"
                else ->
                    "Could not export files (${result.failedCount} failed). Check folder permissions."
            }
        }
    }

    fun setOfflineOnly(enabled: Boolean) {
        viewModelScope.launch {
            widgetPreferencesStore.setOfflineOnly(enabled)
            syncRepository.updateUserPreferences(currentUserId, themeMode.value, enabled)
            _actionMessage.value = if (enabled) "Offline-Only mode enabled" else "Online streaming enabled"
        }
    }

    fun toggleOfflineDownload(track: MediaTrack) {
        val existing = cachedTracks.value.firstOrNull { it.trackId == track.id }
        when (existing?.downloadStatus) {
            DownloadStatus.COMPLETED.name -> {
                playerController.removeOfflineDownload(track)
                _actionMessage.value = "Removed \"${track.title}\" from offline downloads"
            }
            DownloadStatus.DOWNLOADING.name -> {
                playerController.removeOfflineDownload(track)
                _actionMessage.value = "Cancelled download for \"${track.title}\""
            }
            else -> {
                playerController.downloadTrackOffline(track)
                _actionMessage.value = "Downloading \"${track.title}\" for offline streaming..."
            }
        }
    }

    fun clearAllCache() {
        playerController.clearAllCache()
        _actionMessage.value = "Media cache cleared"
    }

    fun getTotalCacheBytes(): Long = mediaCacheProvider.totalCacheBytes()

    fun setSleepTimer(option: SleepTimerOption) {
        playerController.setSleepTimer(option)
        _actionMessage.value = if (option == SleepTimerOption.OFF) {
            "Sleep timer turned off"
        } else {
            "Sleep timer set for ${option.label}"
        }
    }

    fun updateWidgetCustomization(
        themeStyle: WidgetThemeStyle? = null,
        layoutMode: WidgetLayoutMode? = null,
        showVideoBadge: Boolean? = null
    ) {
        viewModelScope.launch {
            widgetPreferencesStore.updateWidgetCustomization(themeStyle, layoutMode, showVideoBadge)
            runCatching { pushWidgetRevisionUpdate(context) }
            _actionMessage.value = "Home screen widget updated"
        }
    }

    fun clearActionMessage() {
        _actionMessage.value = null
    }

    private fun <T> Flow<List<T>>.toUiStateFlow(label: String): Flow<UiState<List<T>>> =
        this.map<List<T>, UiState<List<T>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreError(error)
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing $label", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load $label"))
            }

    private fun unwrapFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    companion object {
        private const val TAG = "PulseViewModel"
        private const val STOP_TIMEOUT_MS = 5000L
    }
}
