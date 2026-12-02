package com.example.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTrackEntity
import com.example.model.DownloadStatus
import com.example.model.FavoriteTrackDoc
import com.example.model.HomeDynamicSections
import com.example.model.MediaTrack
import com.example.model.MoodCategory
import com.example.model.PlayerMode
import com.example.ui.components.MoodChipRow
import com.example.ui.components.MusicVideoCard
import com.example.ui.components.QuickPickTrackRow
import com.example.ui.components.SquareAlbumCard
import com.example.ui.viewmodel.FeedUiState

@Composable
fun HomeScreen(
    feedState: FeedUiState,
    currentPlayingTrackId: String?,
    favorites: List<FavoriteTrackDoc>,
    cachedTracks: List<CachedTrackEntity>,
    offlineOnly: Boolean,
    homeContentCount: Int = 24,
    dynamicSections: HomeDynamicSections = HomeDynamicSections(),
    recentlyPlayed: List<MediaTrack> = emptyList(),
    upNextQueue: List<MediaTrack> = emptyList(),
    currentQueueIndex: Int = -1,
    onMoodSelected: (MoodCategory) -> Unit,
    onPlayTrack: (MediaTrack, List<MediaTrack>, PlayerMode) -> Unit,
    onStartRadio: (MediaTrack) -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit = {},
    onToggleFavorite: (MediaTrack) -> Unit,
    onAddToPlaylist: (MediaTrack) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    onOpenLibraryOffline: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cachedMap = cachedTracks.associateBy { it.trackId }
    val favoriteIds = favorites.map { it.trackId }.toSet()

    val effectiveTracks = if (offlineOnly) {
        cachedTracks
            .filter { it.downloadStatus == DownloadStatus.COMPLETED.name }
            .map { it.toMediaTrack() }
    } else {
        feedState.tracks.take(homeContentCount.coerceIn(10, 50))
    }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 160.dp),
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
    ) {
        item {
            Spacer(modifier = Modifier.height(6.dp))
            MoodChipRow(
                selectedMood = feedState.selectedMood,
                onMoodSelected = onMoodSelected
            )
            Spacer(modifier = Modifier.height(14.dp))
        }

        if (feedState.apiStatusBanner != null && !offlineOnly) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = feedState.apiStatusBanner,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }

        if (feedState.isLoadingFeed && effectiveTracks.isEmpty()) {
            item {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        } else if (effectiveTracks.isEmpty()) {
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
                        Text(
                            text = if (offlineOnly) "No offline tracks cached yet" else "No tracks available",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (offlineOnly) {
                                "Cache songs while online to play them anytime without internet."
                            } else {
                                "Try selecting a different mood chip above."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (offlineOnly) {
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedButton(onClick = onOpenLibraryOffline) {
                                Text("Manage Offline Cache")
                            }
                        }
                    }
                }
            }
        } else {
            val anchor = dynamicSections.anchorTrack
            if (anchor != null && !offlineOnly) {
                if (dynamicSections.moreLikeTrack.isNotEmpty()) {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "PERSONALIZED RADIO FOR YOU",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "More like ${anchor.title}",
                                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                onClick = { onStartRadio(anchor) },
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Radio,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(end = 4.dp)
                                    )
                                    Text(
                                        text = "Radio",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(dynamicSections.moreLikeTrack, key = { "more_${it.id}" }) { track ->
                                SquareAlbumCard(
                                    track = track,
                                    onClick = { onPlayTrack(track, dynamicSections.moreLikeTrack, PlayerMode.SONG) },
                                    onOpenTrackOptions = { onOpenTrackOptions(track) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(22.dp))
                    }
                }

                if (dynamicSections.becauseArtist.isNotEmpty() && dynamicSections.artistName.isNotBlank()) {
                    item {
                        SectionHeader(
                            eyebrow = "BECAUSE YOU'RE LISTENING TO",
                            title = dynamicSections.artistName
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(dynamicSections.becauseArtist, key = { "art_${it.id}" }) { track ->
                                SquareAlbumCard(
                                    track = track,
                                    onClick = { onPlayTrack(track, dynamicSections.becauseArtist, PlayerMode.SONG) },
                                    onOpenTrackOptions = { onOpenTrackOptions(track) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(22.dp))
                    }
                }

                if (dynamicSections.radioMix.isNotEmpty()) {
                    item {
                        SectionHeader(
                            eyebrow = "CONTINUOUS AUTO-QUEUE",
                            title = "Similar Vibe • Radio Mix"
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(dynamicSections.radioMix, key = { "mix_${it.id}" }) { track ->
                                SquareAlbumCard(
                                    track = track,
                                    onClick = { onPlayTrack(track, dynamicSections.radioMix, PlayerMode.SONG) },
                                    onOpenTrackOptions = { onOpenTrackOptions(track) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(22.dp))
                    }
                }
            }

            if (upNextQueue.size > 1 && currentQueueIndex >= 0 && currentQueueIndex < upNextQueue.lastIndex && !offlineOnly) {
                val upcoming = upNextQueue.subList(currentQueueIndex + 1, upNextQueue.size).take(6)
                if (upcoming.isNotEmpty()) {
                    item {
                        SectionHeader(
                            eyebrow = "LIVE QUEUE",
                            title = "Up Next in Radio"
                        )
                        upcoming.forEachIndexed { relIdx, qTrack ->
                            val actualIdx = currentQueueIndex + 1 + relIdx
                            val dlStatus = DownloadStatus.fromRaw(cachedMap[qTrack.id]?.downloadStatus)
                            QuickPickTrackRow(
                                track = qTrack,
                                isPlayingCurrent = qTrack.id == currentPlayingTrackId,
                                isFavorite = favoriteIds.contains(qTrack.sanitizedDocId),
                                downloadStatus = dlStatus,
                                onClick = { onSelectQueueIndex(actualIdx) },
                                onToggleFavorite = { onToggleFavorite(qTrack) },
                                onAddToPlaylist = { onAddToPlaylist(qTrack) },
                                onToggleDownload = { onToggleDownload(qTrack) },
                                onOpenTrackOptions = { onOpenTrackOptions(qTrack) }
                            )
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                    }
                }
            }

            if (recentlyPlayed.isNotEmpty() && !offlineOnly) {
                item {
                    SectionHeader(
                        eyebrow = "JUMP BACK IN",
                        title = "Recently played"
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(recentlyPlayed.take(12), key = { "rec_${it.id}" }) { track ->
                            SquareAlbumCard(
                                track = track,
                                onClick = { onPlayTrack(track, recentlyPlayed, PlayerMode.SONG) },
                                onOpenTrackOptions = { onOpenTrackOptions(track) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(22.dp))
                }
            }

            // Section 1: Quick Picks (YouTube Music signature 4-row paged carousel)
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Column {
                        Text(
                            text = "START RADIO FROM A SONG",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Quick picks",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Surface(
                        onClick = {
                            effectiveTracks.firstOrNull()?.let { first ->
                                onPlayTrack(first, effectiveTracks, PlayerMode.SONG)
                            }
                        },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.testTag("quick_picks_play_all")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 2.dp)
                            )
                            Text(
                                text = "Play all",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }

            item {
                val pages = effectiveTracks.chunked(4)
                val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
                HorizontalPager(
                    state = pagerState,
                    contentPadding = PaddingValues(end = 28.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { pageIdx ->
                    val pageTracks = pages.getOrElse(pageIdx) { emptyList() }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        pageTracks.forEach { track ->
                            val cached = cachedMap[track.id]
                            val dlStatus = DownloadStatus.fromRaw(cached?.downloadStatus)
                            QuickPickTrackRow(
                                track = track,
                                isPlayingCurrent = track.id == currentPlayingTrackId,
                                isFavorite = favoriteIds.contains(track.sanitizedDocId),
                                downloadStatus = dlStatus,
                                onClick = { onPlayTrack(track, effectiveTracks, PlayerMode.SONG) },
                                onToggleFavorite = { onToggleFavorite(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) },
                                onToggleDownload = { onToggleDownload(track) },
                                onOpenTrackOptions = { onOpenTrackOptions(track) }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(22.dp))
            }

            // Section 2: Featured Picks
            val featuredTracks = effectiveTracks.filter { it.hasVideo }
            if (featuredTracks.isNotEmpty()) {
                item {
                    SectionHeader(
                        eyebrow = "CURATED STREAMING",
                        title = "Featured picks for you"
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(featuredTracks, key = { "vid_${it.id}" }) { track ->
                            val isCached = cachedMap[track.id]?.downloadStatus == DownloadStatus.COMPLETED.name
                            MusicVideoCard(
                                track = track,
                                isCached = isCached,
                                onClick = { onPlayTrack(track, featuredTracks, PlayerMode.SONG) },
                                onOpenTrackOptions = { onOpenTrackOptions(track) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }

            // Section 3: Recommended Albums / Singles
            item {
                SectionHeader(
                    eyebrow = "PERSONALIZED MIXES",
                    title = "Recommended albums & mixes"
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(effectiveTracks.reversed(), key = { "sq_${it.id}" }) { track ->
                        SquareAlbumCard(
                            track = track,
                            onClick = { onPlayTrack(track, effectiveTracks, PlayerMode.SONG) },
                            onOpenTrackOptions = { onOpenTrackOptions(track) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }

            // Section 4: Offline Cached Ready
            val offlineReady = cachedTracks
                .filter { it.downloadStatus == DownloadStatus.COMPLETED.name }
                .map { it.toMediaTrack() }
            if (offlineReady.isNotEmpty()) {
                item {
                    SectionHeader(
                        eyebrow = "SAVED ON DEVICE",
                        title = "Ready offline"
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(offlineReady, key = { "off_${it.id}" }) { track ->
                            SquareAlbumCard(
                                track = track,
                                onClick = { onPlayTrack(track, offlineReady, PlayerMode.SONG) },
                                onOpenTrackOptions = { onOpenTrackOptions(track) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(eyebrow: String, title: String) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = eyebrow,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}
