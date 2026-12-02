package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTrackEntity
import com.example.model.CategorizedSearchResults
import com.example.model.DownloadStatus
import com.example.model.FavoriteTrackDoc
import com.example.model.MediaTrack
import com.example.model.PlayerMode
import com.example.model.SearchArtistItem
import com.example.model.SearchPlaylistItem
import com.example.model.SearchSuggestionItem
import com.example.ui.components.QuickPickTrackRow
import com.example.ui.components.TrackArtwork
import com.example.ui.viewmodel.FeedUiState

@Composable
fun SearchScreen(
    feedState: FeedUiState,
    currentPlayingTrackId: String?,
    favorites: List<FavoriteTrackDoc>,
    cachedTracks: List<CachedTrackEntity>,
    searchSuggestions: List<SearchSuggestionItem> = emptyList(),
    categorizedSearch: CategorizedSearchResults = CategorizedSearchResults(),
    recentSearches: List<String> = emptyList(),
    onQueryChanged: (String) -> Unit,
    onExecuteSearch: (String, String?) -> Unit,
    onPlaySuggestion: (SearchSuggestionItem) -> Unit = {},
    onRemoveRecentSearch: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    onOpenPlaylist: (SearchPlaylistItem) -> Unit = {},
    onPlayTrack: (MediaTrack, List<MediaTrack>, PlayerMode) -> Unit,
    onToggleFavorite: (MediaTrack) -> Unit,
    onAddToPlaylist: (MediaTrack) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    val cachedMap = cachedTracks.associateBy { it.trackId }
    val favoriteIds = favorites.map { it.trackId }.toSet()
    var filterMode by remember { mutableStateOf("All") }
    var showSuggestionsDropdown by remember { mutableStateOf(true) }

    val trendingSuggestions = listOf(
        "Synthwave live",
        "Lo-fi focus",
        "Electronic workout",
        "Acoustic sessions",
        "Dance hits"
    )
    val offlineTracks = remember(cachedTracks) {
        cachedTracks.filter { it.downloadStatus == DownloadStatus.COMPLETED.name }.map { it.toMediaTrack() }
    }
    val hasActiveQuery = feedState.searchQuery.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("search_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            TextField(
                value = feedState.searchQuery,
                onValueChange = {
                    showSuggestionsDropdown = true
                    onQueryChanged(it)
                },
                placeholder = { Text("Search songs, artists, playlists") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        showSuggestionsDropdown = false
                        val apiFilter = if (filterMode == "Songs") "songs" else null
                        onExecuteSearch(feedState.searchQuery, apiFilter)
                    }
                ),
                trailingIcon = {
                    if (feedState.searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                showSuggestionsDropdown = false
                                onQueryChanged("")
                            }
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    } else {
                        IconButton(
                            onClick = {
                                showSuggestionsDropdown = false
                                val apiFilter = if (filterMode == "Songs") "songs" else null
                                onExecuteSearch(feedState.searchQuery, apiFilter)
                            }
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = "Run search")
                        }
                    }
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
                    .testTag("search_input")
            )
        }

        // Filter Chips: All | Songs | Artists | Playlists | Offline
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(listOf("All", "Songs", "Artists", "Playlists", "Offline")) { tab ->
                val selected = filterMode == tab
                Surface(
                    onClick = {
                        filterMode = tab
                        if (hasActiveQuery && tab == "Songs") {
                            onExecuteSearch(feedState.searchQuery, "songs")
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Text(
                        text = tab,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = 160.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Live Instant Autocomplete Suggestions Dropdown while typing
            if (hasActiveQuery && showSuggestionsDropdown && searchSuggestions.isNotEmpty() && filterMode != "Offline") {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 4.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("search_suggestions_dropdown")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            searchSuggestions.forEachIndexed { idx, suggestion ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showSuggestionsDropdown = false
                                            onPlaySuggestion(suggestion)
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    if (suggestion.matchedTrack != null) {
                                        TrackArtwork(
                                            thumbnailUrl = suggestion.matchedTrack.thumbnailUrl,
                                            contentDescription = suggestion.text,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (suggestion.isRecent) Icons.Rounded.History else Icons.Rounded.Search,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = suggestion.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (suggestion.matchedTrack != null) {
                                            Text(
                                                text = "Tap to play immediately",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    if (suggestion.matchedTrack != null) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = "Play song",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                if (idx < searchSuggestions.lastIndex) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (filterMode == "Offline") {
                val filteredOffline = if (hasActiveQuery) {
                    offlineTracks.filter {
                        it.title.contains(feedState.searchQuery, ignoreCase = true) ||
                            it.artist.contains(feedState.searchQuery, ignoreCase = true)
                    }
                } else {
                    offlineTracks
                }
                items(filteredOffline, key = { "off_srch_${it.id}" }) { track ->
                    val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)
                    QuickPickTrackRow(
                        track = track,
                        isPlayingCurrent = track.id == currentPlayingTrackId,
                        isFavorite = favoriteIds.contains(track.sanitizedDocId),
                        downloadStatus = dlStatus,
                        onClick = { onPlayTrack(track, filteredOffline, PlayerMode.SONG) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onToggleDownload = { onToggleDownload(track) },
                        onOpenTrackOptions = { onOpenTrackOptions(track) }
                    )
                }
            } else if (!hasActiveQuery) {
                // Recent Searches + Trending Queries + Fallback Songs
                if (recentSearches.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 8.dp)
                        ) {
                            Text(
                                text = "Recent searches",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = onClearRecentSearches) {
                                Text("Clear all")
                            }
                        }
                    }
                    items(recentSearches, key = { "rec_q_$it" }) { recent ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showSuggestionsDropdown = false
                                    onPlaySuggestion(SearchSuggestionItem(text = recent, isRecent = true))
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = recent,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { onRemoveRecentSearch(recent) }) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Remove recent search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = "Trending searches",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
                items(trendingSuggestions) { suggestion ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showSuggestionsDropdown = false
                                onPlaySuggestion(SearchSuggestionItem(text = suggestion))
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(suggestion, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                items(feedState.tracks.take(12), key = { "idle_tr_${it.id}" }) { track ->
                    val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)
                    QuickPickTrackRow(
                        track = track,
                        isPlayingCurrent = track.id == currentPlayingTrackId,
                        isFavorite = favoriteIds.contains(track.sanitizedDocId),
                        downloadStatus = dlStatus,
                        onClick = { onPlayTrack(track, feedState.tracks, PlayerMode.SONG) },
                        onToggleFavorite = { onToggleFavorite(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onToggleDownload = { onToggleDownload(track) },
                        onOpenTrackOptions = { onOpenTrackOptions(track) }
                    )
                }
            } else {
                if (feedState.isSearching) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp)
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Updating live results...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                val songs = categorizedSearch.songs.ifEmpty { feedState.searchResults }
                val topTrack = categorizedSearch.topResult ?: songs.firstOrNull()

                // 1. Top Result Hero Card
                if (filterMode == "All" && topTrack != null) {
                    item {
                        Text(
                            text = "Top result",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        Surface(
                            onClick = {
                                showSuggestionsDropdown = false
                                val queue = (listOf(topTrack) + songs).distinctBy { it.id }
                                onPlayTrack(topTrack, queue, PlayerMode.SONG)
                            },
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .testTag("search_top_result_card")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(14.dp)
                            ) {
                                TrackArtwork(
                                    thumbnailUrl = topTrack.thumbnailUrl,
                                    contentDescription = topTrack.title,
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )
                                Spacer(modifier = Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = topTrack.title,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = "Song • ${topTrack.artist}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = "Play top result",
                                        tint = Color.White,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }

                // 2. Artists Section
                if ((filterMode == "All" || filterMode == "Artists") && categorizedSearch.artists.isNotEmpty()) {
                    item {
                        Text(
                            text = "Artists",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(categorizedSearch.artists, key = { "art_${it.name}" }) { artist ->
                                SearchArtistCard(
                                    artist = artist,
                                    onClick = {
                                        if (artist.topTrack != null) {
                                            onPlayTrack(artist.topTrack, songs, PlayerMode.SONG)
                                        } else {
                                            onOpenArtist(artist.name)
                                        }
                                    },
                                    onOpenArtistDetails = { onOpenArtist(artist.name) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                // 3. Playlists Section
                if ((filterMode == "All" || filterMode == "Playlists") && categorizedSearch.playlists.isNotEmpty()) {
                    item {
                        Text(
                            text = "Playlists & Albums",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    items(categorizedSearch.playlists, key = { "pl_${it.id}" }) { pl ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenPlaylist(pl) }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            if (pl.thumbnailUrl.isNotBlank()) {
                                TrackArtwork(
                                    thumbnailUrl = pl.thumbnailUrl,
                                    contentDescription = pl.title,
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            } else {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(50.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, contentDescription = null)
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pl.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = pl.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // 4. Songs Section
                if ((filterMode == "All" || filterMode == "Songs") && songs.isNotEmpty()) {
                    item {
                        Text(
                            text = "Songs",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    items(songs, key = { "srch_${it.id}" }) { track ->
                        val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)
                        QuickPickTrackRow(
                            track = track,
                            isPlayingCurrent = track.id == currentPlayingTrackId,
                            isFavorite = favoriteIds.contains(track.sanitizedDocId),
                            downloadStatus = dlStatus,
                            onClick = {
                                showSuggestionsDropdown = false
                                onPlayTrack(track, songs, PlayerMode.SONG)
                            },
                            onToggleFavorite = { onToggleFavorite(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) },
                            onToggleDownload = { onToggleDownload(track) },
                            onOpenTrackOptions = { onOpenTrackOptions(track) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchArtistCard(
    artist: SearchArtistItem,
    onClick: () -> Unit,
    onOpenArtistDetails: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.width(124.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(10.dp)
        ) {
            TrackArtwork(
                thumbnailUrl = artist.thumbnailUrl,
                contentDescription = artist.name,
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = artist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Tap for songs",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onOpenArtistDetails)
            )
        }
    }
}
