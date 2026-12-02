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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTrackEntity
import com.example.data.local.WidgetLayoutMode
import com.example.data.local.WidgetSettings
import com.example.data.local.WidgetThemeStyle
import com.example.model.DownloadStatus
import com.example.model.FavoriteTrackDoc
import com.example.model.MediaTrack
import com.example.model.PlayerMode
import com.example.model.PlaylistDoc
import com.example.model.PlaylistTrackDoc
import com.example.model.UiState
import com.example.ui.components.QuickPickTrackRow
import com.example.ui.components.TrackArtwork
import com.example.ui.components.formatBytes
import com.example.ui.theme.YtmSuccessGreen

enum class LibraryTab(val label: String) {
    PLAYLISTS("Playlists"),
    FAVORITES("Favorites"),
    RECENT("Recently Played"),
    OFFLINE("Offline Cache"),
    WIDGET("Widget")
}

@Composable
fun LibraryScreen(
    activeTab: LibraryTab,
    onTabSelected: (LibraryTab) -> Unit,
    playlistsState: UiState<List<PlaylistDoc>>,
    favoritesState: UiState<List<FavoriteTrackDoc>>,
    recentlyPlayed: List<MediaTrack> = emptyList(),
    selectedPlaylistId: String?,
    selectedPlaylistTracksState: UiState<List<PlaylistTrackDoc>>,
    cachedTracks: List<CachedTrackEntity>,
    totalCacheBytes: Long,
    offlineOnly: Boolean,
    widgetSettings: WidgetSettings,
    currentPlayingTrackId: String?,
    onSelectPlaylist: (String?) -> Unit,
    onCreatePlaylistClick: () -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onRemoveTrackFromPlaylist: (String, String) -> Unit,
    onClearRecentlyPlayed: () -> Unit = {},
    onPlayTrack: (MediaTrack, List<MediaTrack>, PlayerMode) -> Unit,
    onToggleFavorite: (MediaTrack) -> Unit,
    onAddToPlaylist: (MediaTrack) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    onClearCache: () -> Unit,
    onOfflineOnlyChanged: (Boolean) -> Unit,
    onUpdateWidgetCustomization: (WidgetThemeStyle?, WidgetLayoutMode?, Boolean?) -> Unit,
    modifier: Modifier = Modifier
) {
    if (selectedPlaylistId != null) {
        BackHandler { onSelectPlaylist(null) }
        val playlists = (playlistsState as? UiState.Success)?.data.orEmpty()
        val playlist = playlists.firstOrNull { it.id == selectedPlaylistId }
        PlaylistDetailView(
            playlist = playlist,
            tracksState = selectedPlaylistTracksState,
            favorites = (favoritesState as? UiState.Success)?.data.orEmpty(),
            cachedTracks = cachedTracks,
            currentPlayingTrackId = currentPlayingTrackId,
            onBack = { onSelectPlaylist(null) },
            onPlayTrack = onPlayTrack,
            onToggleFavorite = onToggleFavorite,
            onRemoveFromPlaylist = { trackDocId ->
                onRemoveTrackFromPlaylist(selectedPlaylistId, trackDocId)
            },
            onToggleDownload = onToggleDownload,
            onOpenTrackOptions = onOpenTrackOptions,
            modifier = modifier
        )
        return
    }

    val favorites = (favoritesState as? UiState.Success)?.data.orEmpty()
    val favoriteIds = favorites.map { it.trackId }.toSet()
    val cachedMap = cachedTracks.associateBy { it.trackId }

    Column(modifier = modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(LibraryTab.entries) { tab ->
                val selected = activeTab == tab
                Surface(
                    onClick = { onTabSelected(tab) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.testTag("library_tab_${tab.name.lowercase()}")
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = 160.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            when (activeTab) {
                LibraryTab.PLAYLISTS -> {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDone,
                                    contentDescription = null,
                                    tint = YtmSuccessGreen,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Cloud-Synced Playlists",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Button(
                                onClick = onCreatePlaylistClick,
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.testTag("create_playlist_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("New")
                            }
                        }
                    }

                    when (playlistsState) {
                        is UiState.Loading -> {
                            item {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(140.dp)
                                ) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                        is UiState.Error -> {
                            item {
                                Text(
                                    text = playlistsState.message,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                        is UiState.Success -> {
                            val playlists = playlistsState.data
                            if (playlists.isEmpty()) {
                                item {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp)
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(24.dp)
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.PlaylistPlay,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(40.dp)
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text("Create your first synced playlist", style = MaterialTheme.typography.titleMedium)
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                "Your playlists sync in real time across all signed-in devices.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            } else {
                                items(playlists, key = { it.id }) { pl ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelectPlaylist(pl.id) }
                                            .padding(horizontal = 16.dp, vertical = 10.dp)
                                    ) {
                                        TrackArtwork(
                                            thumbnailUrl = pl.coverUrl,
                                            contentDescription = pl.name,
                                            modifier = Modifier
                                                .size(58.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(pl.name, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                text = "${pl.trackCount} tracks • Synced",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = { onDeletePlaylist(pl.id) }) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "Delete playlist",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                LibraryTab.FAVORITES -> {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Liked Songs (${favorites.size})", style = MaterialTheme.typography.titleMedium)
                            }
                            if (favorites.isNotEmpty()) {
                                val tracks = favorites.map { it.toMediaTrack() }
                                OutlinedButton(
                                    onClick = { onPlayTrack(tracks.first(), tracks, PlayerMode.SONG) }
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                    Text("Play")
                                }
                            }
                        }
                    }
                    when (favoritesState) {
                        is UiState.Loading -> {
                            item {
                                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                        is UiState.Error -> {
                            item {
                                Text(favoritesState.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                            }
                        }
                        is UiState.Success -> {
                            val tracks = favorites.map { it.toMediaTrack() }
                            if (tracks.isEmpty()) {
                                item {
                                    Text(
                                        text = "Tap the heart icon on any song or video to sync it here and on your home screen widget.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            } else {
                                items(tracks, key = { "fav_${it.id}" }) { track ->
                                    val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)
                                    QuickPickTrackRow(
                                        track = track,
                                        isPlayingCurrent = track.id == currentPlayingTrackId,
                                        isFavorite = true,
                                        downloadStatus = dlStatus,
                                        onClick = { onPlayTrack(track, tracks, PlayerMode.SONG) },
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

                LibraryTab.RECENT -> {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Recently Played (${recentlyPlayed.size})", style = MaterialTheme.typography.titleMedium)
                            }
                            if (recentlyPlayed.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = onClearRecentlyPlayed) {
                                        Text("Clear")
                                    }
                                    OutlinedButton(
                                        onClick = { onPlayTrack(recentlyPlayed.first(), recentlyPlayed, PlayerMode.SONG) }
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                        Text("Play")
                                    }
                                }
                            }
                        }
                    }
                    if (recentlyPlayed.isEmpty()) {
                        item {
                            Text(
                                text = "Songs you listen to will appear here for quick replay.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    } else {
                        items(recentlyPlayed, key = { "lib_rec_${it.id}" }) { track ->
                            val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)
                            QuickPickTrackRow(
                                track = track,
                                isPlayingCurrent = track.id == currentPlayingTrackId,
                                isFavorite = favoriteIds.contains(track.sanitizedDocId),
                                downloadStatus = dlStatus,
                                onClick = { onPlayTrack(track, recentlyPlayed, PlayerMode.SONG) },
                                onToggleFavorite = { onToggleFavorite(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) },
                                onToggleDownload = { onToggleDownload(track) },
                                onOpenTrackOptions = { onOpenTrackOptions(track) }
                            )
                        }
                    }
                }

                LibraryTab.OFFLINE -> {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column {
                                        Text("Offline Media Cache", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = "${formatBytes(totalCacheBytes)} used • ${cachedTracks.count { it.downloadStatus == DownloadStatus.COMPLETED.name }} items ready offline",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    OutlinedButton(onClick = onClearCache) {
                                        Text("Clear")
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Offline-Only Mode", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "Filter Home feed to cached songs & videos only",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = offlineOnly,
                                        onCheckedChange = onOfflineOnlyChanged
                                    )
                                }
                            }
                        }
                    }

                    if (cachedTracks.isEmpty()) {
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(28.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.DownloadForOffline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("No offline downloads yet", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Tap the Download button next to the Heart icon on any song or in the player to stream music offline.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        val offlineTracks = cachedTracks.map { it.toMediaTrack() }
                        items(cachedTracks, key = { "dl_${it.trackId}" }) { entity ->
                            val track = entity.toMediaTrack()
                            val dlStatus = DownloadStatus.fromRaw(entity.downloadStatus)
                            QuickPickTrackRow(
                                track = track,
                                isPlayingCurrent = track.id == currentPlayingTrackId,
                                isFavorite = favoriteIds.contains(track.sanitizedDocId),
                                downloadStatus = dlStatus,
                                onClick = { onPlayTrack(track, offlineTracks, PlayerMode.SONG) },
                                onToggleFavorite = { onToggleFavorite(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) },
                                onToggleDownload = { onToggleDownload(track) },
                                onOpenTrackOptions = { onOpenTrackOptions(track) }
                            )
                        }
                    }
                }

                LibraryTab.WIDGET -> {
                    item {
                        WidgetCustomizerPanel(
                            settings = widgetSettings,
                            favoritesCount = favorites.size,
                            onUpdate = onUpdateWidgetCustomization
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistDetailView(
    playlist: PlaylistDoc?,
    tracksState: UiState<List<PlaylistTrackDoc>>,
    favorites: List<FavoriteTrackDoc>,
    cachedTracks: List<CachedTrackEntity>,
    currentPlayingTrackId: String?,
    onBack: () -> Unit,
    onPlayTrack: (MediaTrack, List<MediaTrack>, PlayerMode) -> Unit,
    onToggleFavorite: (MediaTrack) -> Unit,
    onRemoveFromPlaylist: (String) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    val favoriteIds = favorites.map { it.trackId }.toSet()
    val cachedMap = cachedTracks.associateBy { it.trackId }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to playlists")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist?.name ?: "Playlist",
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = "${playlist?.trackCount ?: 0} tracks • Cloud Synced",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        when (tracksState) {
            is UiState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is UiState.Error -> {
                Text(tracksState.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            is UiState.Success -> {
                val trackDocs = tracksState.data
                val mediaTracks = trackDocs.map { it.toMediaTrack() }
                if (mediaTracks.isEmpty()) {
                    Text(
                        text = "This playlist is empty. Save tracks or music videos from Home or Search.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                } else {
                    LazyColumn(contentPadding = PaddingValues(bottom = 160.dp)) {
                        items(trackDocs, key = { it.id }) { doc ->
                            val track = doc.toMediaTrack()
                            val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.weight(1f)) {
                                    QuickPickTrackRow(
                                        track = track,
                                        isPlayingCurrent = track.id == currentPlayingTrackId,
                                        isFavorite = favoriteIds.contains(track.sanitizedDocId),
                                        downloadStatus = dlStatus,
                                        onClick = { onPlayTrack(track, mediaTracks, PlayerMode.SONG) },
                                        onToggleFavorite = { onToggleFavorite(track) },
                                        onAddToPlaylist = {},
                                        onToggleDownload = { onToggleDownload(track) },
                                        onOpenTrackOptions = { onOpenTrackOptions(track) }
                                    )
                                }
                                IconButton(onClick = { onRemoveFromPlaylist(doc.id) }) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Remove from playlist",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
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
private fun WidgetCustomizerPanel(
    settings: WidgetSettings,
    favoritesCount: Int,
    onUpdate: (WidgetThemeStyle?, WidgetLayoutMode?, Boolean?) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Widgets, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text("Home Screen Widget Customizer", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Pin PulseStream Favorites on your Android home screen ($favoritesCount synced favorites)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Live preview card mirroring FavoritesWidget
        val previewBg = when (settings.themeStyle) {
            WidgetThemeStyle.OBSIDIAN -> Color(0xFF0E0E12)
            WidgetThemeStyle.CRIMSON -> Color(0xFF28060E)
            WidgetThemeStyle.GLASS_LIGHT -> Color(0xFFF6F6FA)
        }
        val previewCard = when (settings.themeStyle) {
            WidgetThemeStyle.OBSIDIAN -> Color(0xFF1D1D24)
            WidgetThemeStyle.CRIMSON -> Color(0xFF420E1A)
            WidgetThemeStyle.GLASS_LIGHT -> Color(0xFFFFFFFF)
        }
        val previewText = if (settings.themeStyle == WidgetThemeStyle.GLASS_LIGHT) Color(0xFF111116) else Color.White

        Surface(
            color = previewBg,
            shape = RoundedCornerShape(20.dp),
            tonalElevation = 4.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "LIVE WIDGET PREVIEW",
                    style = MaterialTheme.typography.labelMedium,
                    color = previewText.copy(alpha = 0.65f)
                )
                Spacer(modifier = Modifier.height(8.dp))
                val previewCount = if (settings.layoutMode == WidgetLayoutMode.COMPACT) 1 else 2
                repeat(previewCount) { idx ->
                    val item = settings.favorites.getOrNull(idx)
                    Surface(
                        color = previewCard,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFFFF0033))
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item?.title ?: "Favorite Track ${idx + 1}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = previewText
                                )
                                Text(
                                    text = item?.artist ?: "Synced to Widget",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = previewText.copy(alpha = 0.7f)
                                )
                            }
                            if (settings.showVideoBadge) {
                                Text(
                                    text = "VIDEO",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color(0xFFFF0033)
                                )
                            }
                        }
                    }
                }
            }
        }

        Text("Widget Theme", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            WidgetThemeStyle.entries.forEach { style ->
                val selected = settings.themeStyle == style
                Surface(
                    onClick = { onUpdate(style, null, null) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = style.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                }
            }
        }

        Text("Widget Layout", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            WidgetLayoutMode.entries.forEach { mode ->
                val selected = settings.layoutMode == mode
                Surface(
                    onClick = { onUpdate(null, mode, null) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Show Video Badge on Widget", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Display VIDEO tag on music video favorites",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.showVideoBadge,
                onCheckedChange = { onUpdate(null, null, it) }
            )
        }
    }
}
