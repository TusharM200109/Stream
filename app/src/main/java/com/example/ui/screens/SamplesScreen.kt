package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTrackEntity
import com.example.model.DownloadStatus
import com.example.model.FavoriteTrackDoc
import com.example.model.MediaTrack
import com.example.ui.components.TrackArtwork
import com.example.ui.components.holdTwoSecondsForOptions
import com.example.ui.theme.YtmSuccessGreen

@Composable
fun SamplesScreen(
    tracks: List<MediaTrack>,
    favorites: List<FavoriteTrackDoc>,
    cachedTracks: List<CachedTrackEntity>,
    onPlaySong: (MediaTrack, List<MediaTrack>) -> Unit,
    onToggleFavorite: (MediaTrack) -> Unit,
    onAddToPlaylist: (MediaTrack) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    val sampleTracks = tracks
    if (sampleTracks.isEmpty()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier.fillMaxSize()
        ) {
            Text("No song samples available right now.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    val favoriteIds = favorites.map { it.trackId }.toSet()
    val cachedMap = cachedTracks.associateBy { it.trackId }

    val pagerState = rememberPagerState(pageCount = { sampleTracks.size })

    VerticalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize()
    ) { page ->
        val track = sampleTracks[page]
        val isFav = favoriteIds.contains(track.sanitizedDocId)
        val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .holdTwoSecondsForOptions(key = track.id) { onOpenTrackOptions(track) }
        ) {
            TrackArtwork(
                thumbnailUrl = track.thumbnailUrl,
                contentDescription = track.title,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.45f),
                                Color.Black.copy(alpha = 0.25f),
                                Color.Black.copy(alpha = 0.85f)
                            )
                        )
                    )
            )

            // Top badge
            Surface(
                color = Color.Black.copy(alpha = 0.6f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Samples • Song Discovery",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                }
            }

            // Right vertical action rail (YT Music Samples signature)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 152.dp)
            ) {
                SampleRailAction(
                    icon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    label = if (isFav) "Liked" else "Like",
                    tint = if (isFav) MaterialTheme.colorScheme.primary else Color.White,
                    onClick = { onToggleFavorite(track) }
                )
                SampleRailAction(
                    icon = if (dlStatus == DownloadStatus.COMPLETED) Icons.Rounded.CheckCircle else Icons.Rounded.DownloadForOffline,
                    label = when (dlStatus) {
                        DownloadStatus.COMPLETED -> "Offline"
                        DownloadStatus.DOWNLOADING -> "Saving..."
                        DownloadStatus.FAILED -> "Retry"
                        DownloadStatus.NONE -> "Download"
                    },
                    tint = when (dlStatus) {
                        DownloadStatus.COMPLETED -> YtmSuccessGreen
                        DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
                        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                        DownloadStatus.NONE -> Color.White
                    },
                    onClick = { onToggleDownload(track) }
                )
                SampleRailAction(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = "Save",
                    tint = Color.White,
                    onClick = { onAddToPlaylist(track) }
                )
            }

            // Bottom track info & Play Full Video button
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(0.78f)
                    .padding(start = 16.dp, bottom = 152.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = track.category.uppercase(),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White
                )
                Text(
                    text = "${track.artist}${if (track.viewCountText.isNotBlank()) " • ${track.viewCountText}" else ""}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.82f)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = { onPlaySong(track, sampleTracks) },
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    )
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Play Song", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SampleRailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            color = Color.Black.copy(alpha = 0.55f),
            shape = CircleShape
        ) {
            IconButton(onClick = onClick) {
                Icon(icon, contentDescription = label, tint = tint)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White)
    }
}
