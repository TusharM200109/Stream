package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTrackEntity
import com.example.model.DownloadStatus
import com.example.model.FavoriteTrackDoc
import com.example.model.MediaTrack
import com.example.model.PlayerMode
import com.example.ui.theme.YtmSuccessGreen
import com.example.ui.viewmodel.TrackDetailSheetState
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Triggers [onHoldTriggered] when the user presses and holds on a song/card for 2 seconds (2000ms)
 * without dragging/scrolling away, and suppresses the subsequent tap release so it doesn't accidentally
 * trigger playback at the same time.
 */
fun Modifier.holdTwoSecondsForOptions(
    key: Any?,
    onHoldTriggered: () -> Unit
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val latestOnHold by rememberUpdatedState(onHoldTriggered)

    pointerInput(key) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val startPos = down.position
            var holdFired = false

            withTimeoutOrNull(2000L) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: event.changes.firstOrNull()
                    if (change == null || !change.pressed) {
                        break
                    }
                    if ((change.position - startPos).getDistance() > touchSlop) {
                        break
                    }
                }
            } ?: run {
                holdFired = true
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                latestOnHold()
            }

            if (holdFired) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                    if (event.changes.none { it.pressed }) break
                }
            }
        }
    }
}

fun parseTrackArtists(artistText: String): List<String> {
    if (artistText.isBlank()) return emptyList()
    return artistText
        .split(Regex("""\s*[,&/]\s*|\s+(?:feat\.?|ft\.?|with)\s+""", RegexOption.IGNORE_CASE))
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackOptionsBottomSheet(
    track: MediaTrack,
    isFavorite: Boolean,
    downloadStatus: DownloadStatus,
    onDismiss: () -> Unit,
    onToggleFavorite: (MediaTrack) -> Unit,
    onStartRadio: (MediaTrack) -> Unit,
    onPlayNext: (MediaTrack) -> Unit,
    onAddToPlaylist: (MediaTrack) -> Unit,
    onEnqueueSong: (MediaTrack) -> Unit,
    onGoToAlbum: (MediaTrack) -> Unit,
    onViewArtist: (String) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val artists = remember(track.artist) { parseTrackArtists(track.artist) }
    val isDownloadedOrDownloading =
        downloadStatus == DownloadStatus.COMPLETED || downloadStatus == DownloadStatus.DOWNLOADING

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(top = 16.dp, bottom = 18.dp)
                .testTag("track_options_sheet")
        ) {
            // Header: Artwork + Title/Artist + Like Heart + Offline Download Icon right next to Heart
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
            ) {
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
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { onToggleFavorite(track) },
                    modifier = Modifier.testTag("sheet_favorite_button")
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Remove from liked" else "Add to liked",
                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { onToggleDownload(track) },
                    modifier = Modifier.testTag("sheet_download_button")
                ) {
                    when (downloadStatus) {
                        DownloadStatus.COMPLETED -> {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Downloaded offline — tap to remove",
                                tint = YtmSuccessGreen
                            )
                        }
                        DownloadStatus.DOWNLOADING -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        DownloadStatus.FAILED -> {
                            Icon(
                                imageVector = Icons.Rounded.DownloadForOffline,
                                contentDescription = "Download failed — tap to retry offline download",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        DownloadStatus.NONE -> {
                            Icon(
                                imageVector = Icons.Rounded.DownloadForOffline,
                                contentDescription = "Download for offline streaming",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 3 Top Quick Action Tiles: Play next | Add to playlist | Share
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
            ) {
                QuickActionTile(
                    icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    label = "Play next",
                    onClick = {
                        onDismiss()
                        onPlayNext(track)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sheet_tile_play_next")
                )
                QuickActionTile(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = "Add to playlist",
                    onClick = {
                        onDismiss()
                        onAddToPlaylist(track)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sheet_tile_add_playlist")
                )
                QuickActionTile(
                    icon = Icons.Rounded.Share,
                    label = "Share",
                    onClick = {
                        onDismiss()
                        shareTrack(context, track)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sheet_tile_share")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Detailed Option List matching screenshot
            OptionSheetRow(
                icon = Icons.Rounded.Radio,
                label = "Start radio",
                onClick = {
                    onDismiss()
                    onStartRadio(track)
                },
                testTag = "sheet_row_start_radio"
            )
            OptionSheetRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                label = "Play next",
                onClick = {
                    onDismiss()
                    onPlayNext(track)
                },
                testTag = "sheet_row_play_next"
            )
            OptionSheetRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                label = "Add to playlist",
                onClick = {
                    onDismiss()
                    onAddToPlaylist(track)
                },
                testTag = "sheet_row_add_playlist"
            )
            OptionSheetRow(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = "Enqueue this song",
                onClick = {
                    onDismiss()
                    onEnqueueSong(track)
                },
                testTag = "sheet_row_enqueue"
            )
            OptionSheetRow(
                icon = Icons.Rounded.Album,
                label = "Go to album",
                onClick = {
                    onDismiss()
                    onGoToAlbum(track)
                },
                testTag = "sheet_row_go_to_album"
            )

            artists.forEach { artistName ->
                OptionSheetRow(
                    icon = Icons.Rounded.PersonOutline,
                    label = "View Artist ($artistName)",
                    onClick = {
                        onDismiss()
                        onViewArtist(artistName)
                    },
                    testTag = "sheet_row_view_artist"
                )
            }

            OptionSheetRow(
                icon = when (downloadStatus) {
                    DownloadStatus.COMPLETED -> Icons.Rounded.DeleteOutline
                    DownloadStatus.DOWNLOADING -> Icons.Rounded.Close
                    else -> Icons.Rounded.DownloadForOffline
                },
                label = when (downloadStatus) {
                    DownloadStatus.COMPLETED -> "Remove from downloads"
                    DownloadStatus.DOWNLOADING -> "Cancel offline download"
                    DownloadStatus.FAILED -> "Retry offline download"
                    DownloadStatus.NONE -> "Download for offline"
                },
                onClick = {
                    onDismiss()
                    onToggleDownload(track)
                },
                testTag = "sheet_row_downloads"
            )

            // Open in -> YouTube icon | YouTube Music icon
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = "Open in",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(18.dp))
                Text(
                    text = "Open in",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    onClick = {
                        onDismiss()
                        openTrackExternally(context, track, useMusicApp = false)
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(width = 34.dp, height = 24.dp)
                        .testTag("sheet_open_in_youtube")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Open in YouTube",
                            tint = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(14.dp))
                Surface(
                    onClick = {
                        onDismiss()
                        openTrackExternally(context, track, useMusicApp = true)
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("sheet_open_in_ytm")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayCircle,
                            contentDescription = "Open in YouTube Music",
                            tint = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            OptionSheetRow(
                icon = Icons.Rounded.Share,
                label = "Share this song",
                onClick = {
                    onDismiss()
                    shareTrack(context, track)
                },
                testTag = "sheet_row_share_song"
            )
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Surface(
            onClick = onClick,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun OptionSheetRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistOrAlbumBottomSheet(
    state: TrackDetailSheetState,
    currentPlayingTrackId: String?,
    favorites: List<FavoriteTrackDoc>,
    cachedTracks: List<CachedTrackEntity>,
    onPlayTrack: (MediaTrack, List<MediaTrack>, PlayerMode) -> Unit,
    onToggleFavorite: (MediaTrack) -> Unit,
    onAddToPlaylist: (MediaTrack) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    onDismiss: () -> Unit
) {
    if (state is TrackDetailSheetState.Closed) return

    val favoriteIds = favorites.map { it.trackId }.toSet()
    val cachedMap = cachedTracks.associateBy { it.trackId }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .navigationBarsPadding()
        ) {
            when (state) {
                is TrackDetailSheetState.Loading -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Text(state.title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            state.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                    ) {
                        CircularProgressIndicator()
                    }
                }
                is TrackDetailSheetState.Loaded -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = state.subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (state.tracks.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(12.dp))
                            Button(
                                onClick = {
                                    onDismiss()
                                    onPlayTrack(state.tracks.first(), state.tracks, PlayerMode.SONG)
                                }
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Play All")
                            }
                        }
                    }
                    HorizontalDivider()
                    LazyColumn(
                        contentPadding = PaddingValues(vertical = 8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(state.tracks, key = { "detail_${it.id}" }) { track ->
                            val dlStatus = DownloadStatus.fromRaw(cachedMap[track.id]?.downloadStatus)
                            QuickPickTrackRow(
                                track = track,
                                isPlayingCurrent = track.id == currentPlayingTrackId,
                                isFavorite = favoriteIds.contains(track.sanitizedDocId),
                                downloadStatus = dlStatus,
                                onClick = {
                                    onDismiss()
                                    onPlayTrack(track, state.tracks, PlayerMode.SONG)
                                },
                                onToggleFavorite = { onToggleFavorite(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) },
                                onToggleDownload = { onToggleDownload(track) },
                                onOpenTrackOptions = { onOpenTrackOptions(track) }
                            )
                        }
                    }
                }
                TrackDetailSheetState.Closed -> Unit
            }
        }
    }
}

private fun shareTrack(context: Context, track: MediaTrack) {
    val shareUrl = when {
        !track.youtubeVideoId.isNullOrBlank() -> "https://music.youtube.com/watch?v=${track.youtubeVideoId}"
        else -> track.streamUrl
    }
    val text = "Listen to ${track.title} by ${track.artist}\n$shareUrl"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, track.title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Share ${track.title}"))
    }
}

private fun openTrackExternally(context: Context, track: MediaTrack, useMusicApp: Boolean) {
    val vid = track.youtubeVideoId
    val uriString = if (!vid.isNullOrBlank()) {
        if (useMusicApp) "https://music.youtube.com/watch?v=$vid"
        else "https://www.youtube.com/watch?v=$vid"
    } else {
        val query = Uri.encode("${track.title} ${track.artist}")
        if (useMusicApp) "https://music.youtube.com/search?q=$query"
        else "https://www.youtube.com/results?search_query=$query"
    }
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString))
    runCatching {
        context.startActivity(intent)
    }
}
