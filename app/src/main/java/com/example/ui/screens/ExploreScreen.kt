package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTrackEntity
import com.example.model.DownloadStatus
import com.example.model.FavoriteTrackDoc
import com.example.model.MediaTrack
import com.example.model.MoodCategory
import com.example.model.PlayerMode
import com.example.ui.components.MusicVideoCard
import com.example.ui.components.TrackArtwork
import com.example.ui.components.holdTwoSecondsForOptions

@Composable
fun ExploreScreen(
    charts: List<MediaTrack>,
    cachedTracks: List<CachedTrackEntity>,
    favorites: List<FavoriteTrackDoc>,
    onPlayTrack: (MediaTrack, List<MediaTrack>, PlayerMode) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    onSelectMoodInHome: (MoodCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    val cachedIds = cachedTracks
        .filter { it.downloadStatus == DownloadStatus.COMPLETED.name }
        .map { it.trackId }
        .toSet()

    LazyColumn(
        contentPadding = PaddingValues(bottom = 160.dp),
        modifier = modifier.fillMaxSize()
    ) {
        // Quick Explore tiles (New Releases, Charts, Moods)
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                ExploreActionTile(
                    icon = Icons.Rounded.NewReleases,
                    label = "New releases",
                    onClick = { onSelectMoodInHome(MoodCategory.ALL) },
                    modifier = Modifier.weight(1f)
                )
                ExploreActionTile(
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    label = "Charts",
                    onClick = {
                        charts.firstOrNull()?.let { onPlayTrack(it, charts, PlayerMode.SONG) }
                    },
                    modifier = Modifier.weight(1f)
                )
                ExploreActionTile(
                    icon = Icons.Rounded.SentimentSatisfiedAlt,
                    label = "Moods",
                    onClick = { onSelectMoodInHome(MoodCategory.ENERGIZE) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Top Charts list (YT Music numbered chart style)
        item {
            Text(
                text = "Top charts",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }

        itemsIndexed(charts.take(10), key = { idx, t -> "chart_${idx}_${t.id}" }) { index, track ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .holdTwoSecondsForOptions(key = track.id) { onOpenTrackOptions(track) }
                    .clickable { onPlayTrack(track, charts, PlayerMode.SONG) }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (index < 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(28.dp)
                )
                TrackArtwork(
                    thumbnailUrl = track.thumbnailUrl,
                    contentDescription = track.title,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${track.artist}${if (track.viewCountText.isNotBlank()) " • ${track.viewCountText}" else ""}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Moods & Genres grid (YT Music left-accented pills)
        item {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Moods & genres",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            val moodColors = listOf(
                MoodCategory.ENERGIZE to Color(0xFFFF5252),
                MoodCategory.RELAX to Color(0xFF40C4FF),
                MoodCategory.WORKOUT to Color(0xFFFFAB40),
                MoodCategory.FOCUS to Color(0xFF69F0AE),
                MoodCategory.COMMUTE to Color(0xFFB388FF),
                MoodCategory.PARTY to Color(0xFFFF4081)
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(horizontal = 16.dp)
            ) {
                moodColors.chunked(2).forEach { pair ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        pair.forEach { (mood, accent) ->
                            Surface(
                                onClick = { onSelectMoodInHome(mood) },
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(54.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .width(6.dp)
                                            .fillMaxHeight()
                                            .background(accent)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = mood.label,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Trending Music Videos
        item {
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = "Trending releases",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(charts.filter { it.hasVideo }, key = { "exp_v_${it.id}" }) { track ->
                    MusicVideoCard(
                        track = track,
                        isCached = cachedIds.contains(track.id),
                        onClick = { onPlayTrack(track, charts, PlayerMode.SONG) },
                        onOpenTrackOptions = { onOpenTrackOptions(track) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExploreActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
