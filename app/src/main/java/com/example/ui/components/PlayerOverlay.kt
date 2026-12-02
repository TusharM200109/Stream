package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.example.model.DownloadStatus
import com.example.model.MediaTrack
import com.example.model.PlayerUiStyle
import com.example.player.PlaybackUiState
import com.example.ui.theme.YtmSuccessGreen
import com.example.ui.viewmodel.LyricsUiState
import com.example.util.SongDynamicPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun MiniPlayerBar(
    playbackState: PlaybackUiState,
    isFavorite: Boolean = false,
    onExpandClick: () -> Unit,
    onOpenLyrics: () -> Unit = onExpandClick,
    onToggleFavorite: () -> Unit = {},
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekTo: (Long) -> Unit = {},
    onOpenTrackOptions: ((MediaTrack) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack ?: return
    val durationMs = playbackState.durationMs.coerceAtLeast(1L)
    var scrubOverride by remember { mutableStateOf<Float?>(null) }
    var barWidthPx by remember { mutableIntStateOf(1) }
    val progress = scrubOverride ?: (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onOpenTrackOptions != null) {
                    Modifier.holdTwoSecondsForOptions(key = track.id) { onOpenTrackOptions(track) }
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onExpandClick)
            .testTag("mini_player_bar")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Interactive scrubbable progress bar across top of MiniPlayerBar
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1) }
                    .pointerInput(track.id, durationMs) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            onSeekTo((frac * durationMs).toLong())
                        }
                    }
                    .pointerInput(track.id, durationMs) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                val frac = scrubOverride ?: progress
                                scrubOverride = null
                                onSeekTo((frac * durationMs).toLong())
                            },
                            onDragCancel = { scrubOverride = null },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                scrubOverride = (change.position.x / barWidthPx.toFloat()).coerceIn(0f, 1f)
                            }
                        )
                    }
                    .testTag("mini_player_scrubber")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.TopStart)
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.30f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .height(3.dp)
                        .align(Alignment.TopStart)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 8.dp)
            ) {
                TrackArtwork(
                    thumbnailUrl = track.thumbnailUrl,
                    contentDescription = track.title,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("mini_player_favorite")
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Remove from liked" else "Like song",
                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onOpenLyrics,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("mini_player_lyrics")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = "Open synced lyrics",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier
                        .size(42.dp)
                        .testTag("mini_player_play_pause")
                ) {
                    if (playbackState.isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Pause" else "Play"
                        )
                    }
                }
                IconButton(
                    onClick = onSkipNext,
                    modifier = Modifier
                        .size(42.dp)
                        .testTag("mini_player_next")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next track"
                    )
                }
            }
        }
    }
}

@Composable
fun FullPlayerSheet(
    isExpanded: Boolean,
    playbackState: PlaybackUiState,
    songPalette: SongDynamicPalette?,
    isFavorite: Boolean,
    downloadStatus: DownloadStatus,
    playerUiStyle: PlayerUiStyle = PlayerUiStyle.GESTURE,
    lyricsState: LyricsUiState = LyricsUiState.Idle,
    openLyricsRequestId: Int = 0,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onRemoveQueueItem: (Int) -> Unit = {},
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: (MediaTrack) -> Unit,
    onAddToPlaylist: (MediaTrack) -> Unit,
    onToggleDownload: (MediaTrack) -> Unit,
    onOpenTrackOptions: (MediaTrack) -> Unit,
    onOpenSleepTimer: () -> Unit,
    onRetryPlayback: () -> Unit,
    onRetryLyrics: () -> Unit = {}
) {
    BackHandler(enabled = isExpanded) { onCollapse() }

    val track = playbackState.currentTrack ?: return
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showQueueSection by remember { mutableStateOf(false) }
    var bottomTab by remember { mutableIntStateOf(0) } // 0=UpNext, 1=Lyrics, 2=Details, 3=Related
    var showLyricsStage by remember { mutableStateOf(false) }
    var surfaceSize by remember { mutableStateOf(IntSize(1, 1)) }

    LaunchedEffect(openLyricsRequestId) {
        if (openLyricsRequestId > 0) {
            showLyricsStage = true
        }
    }

    // Brightness & Volume Gesture HUD state (active only on drag/double-tap, zero static clutter)
    var brightnessFraction by remember {
        val current = activity?.window?.attributes?.screenBrightness
        mutableFloatStateOf(if (current != null && current in 0f..1f) current else 0.55f)
    }
    var volumeFraction by remember {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        mutableFloatStateOf(cur.toFloat() / max.toFloat())
    }
    var gestureHudLabel by remember { mutableStateOf<String?>(null) }
    var gestureHudIsBrightness by remember { mutableStateOf(false) }
    var seekHudText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(gestureHudLabel) {
        if (gestureHudLabel != null) {
            delay(1000L)
            gestureHudLabel = null
        }
    }
    LaunchedEffect(seekHudText) {
        if (seekHudText != null) {
            delay(750L)
            seekHudText = null
        }
    }

    var sliderOverride by remember { mutableStateOf<Float?>(null) }
    val durationMs = playbackState.durationMs.coerceAtLeast(1L)
    val currentFraction = sliderOverride
        ?: (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    // Atmospheric backdrop derived from the song's thumbnail colors
    val topBackdrop = songPalette?.backdropTopDark ?: Color(0xFF283436)
    val midBackdrop = songPalette?.backdropMidDark ?: Color(0xFF1E282A)
    val bottomBackdrop = songPalette?.backdropBottomDark ?: Color(0xFF141B1C)
    val pillTint = (songPalette?.surfaceContainerHighDark ?: Color(0xFF3E4C4F)).copy(alpha = 0.78f)
    val accentTint = songPalette?.accentColor ?: MaterialTheme.colorScheme.primary
    val playCircleColor = (songPalette?.surfaceContainerDark ?: Color(0xFF2A3638)).copy(alpha = 0.92f)

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(topBackdrop, midBackdrop, bottomBackdrop)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 28.dp),
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 580.dp)
        ) {
            // 1. Clean Header: Collapse (v) | PLAYING FROM context | 3-dot Menu (No Video toggle!)
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    IconButton(
                        onClick = onCollapse,
                        modifier = Modifier.testTag("player_collapse_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Collapse player",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                    ) {
                        Text(
                            text = "PLAYING FROM ${track.category.ifBlank { "SELECTION" }.uppercase()}",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                            color = Color.White.copy(alpha = 0.68f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "\"${track.albumOrChannel.ifBlank { track.category.ifBlank { "Now Playing" } }}\"",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }

                    IconButton(
                        onClick = { onOpenTrackOptions(track) },
                        modifier = Modifier.testTag("player_more_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Song options",
                            tint = Color.White
                        )
                    }
                }
            }

            // 2. Centered Square Song Thumbnail or Live Synced Lyrics Stage (No Video Player)
            item {
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp)
                        .aspectRatio(1f)
                        .shadow(elevation = 16.dp, shape = RoundedCornerShape(14.dp), clip = false)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (showLyricsStage) bottomBackdrop.copy(alpha = 0.92f) else midBackdrop)
                        .onSizeChanged { surfaceSize = it }
                        .testTag("player_thumbnail_artwork")
                ) {
                    AnimatedContent(
                        targetState = showLyricsStage,
                        label = "player_stage_lyrics_toggle"
                    ) { inLyricsMode ->
                        if (inLyricsMode) {
                            LyricsView(
                                lyricsState = lyricsState,
                                positionMs = playbackState.positionMs,
                                accentColor = accentTint,
                                isCompactStage = true,
                                onSeekTo = onSeekTo,
                                onRetry = onRetryLyrics,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(modifier = Modifier.fillMaxSize()) {
                                TrackArtwork(
                                    thumbnailUrl = track.thumbnailUrl,
                                    contentDescription = track.title,
                                    modifier = Modifier.fillMaxSize()
                                )

                                if (playerUiStyle == PlayerUiStyle.GESTURE) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .pointerInput(track.id) {
                                                detectTapGestures(
                                                    onDoubleTap = { offset ->
                                                        val isLeft = offset.x < surfaceSize.width / 2f
                                                        if (isLeft) {
                                                            onSeekRelative(-10_000L)
                                                            seekHudText = "-10s"
                                                        } else {
                                                            onSeekRelative(10_000L)
                                                            seekHudText = "+10s"
                                                        }
                                                    }
                                                )
                                            }
                                            .pointerInput(track.id) {
                                                var startX = 0f
                                                detectVerticalDragGestures(
                                                    onDragStart = { startOffset -> startX = startOffset.x },
                                                    onVerticalDrag = { change, dragAmount ->
                                                        change.consume()
                                                        val h = surfaceSize.height.coerceAtLeast(200).toFloat()
                                                        val delta = -dragAmount / h
                                                        val isLeftHalf = startX < surfaceSize.width / 2f
                                                        if (isLeftHalf) {
                                                            brightnessFraction = (brightnessFraction + delta).coerceIn(0.05f, 1.0f)
                                                            activity?.window?.let { win ->
                                                                val lp = win.attributes
                                                                lp.screenBrightness = brightnessFraction
                                                                win.attributes = lp
                                                            }
                                                            gestureHudIsBrightness = true
                                                            gestureHudLabel = "${(brightnessFraction * 100f).roundToInt()}%"
                                                        } else {
                                                            volumeFraction = (volumeFraction + delta).coerceIn(0f, 1f)
                                                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                                            val targetVol = (volumeFraction * maxVol).roundToInt().coerceIn(0, maxVol)
                                                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                                            gestureHudIsBrightness = false
                                                            gestureHudLabel = "${(volumeFraction * 100f).roundToInt()}%"
                                                        }
                                                    }
                                                )
                                            }
                                    )
                                }
                            }
                        }
                    }

                    // Transient Brightness / Volume Gesture HUD
                    AnimatedVisibility(
                        visible = gestureHudLabel != null,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.78f),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = if (gestureHudIsBrightness) Icons.Rounded.BrightnessHigh else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = null,
                                    tint = Color.White
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (gestureHudIsBrightness) "Brightness ${gestureHudLabel.orEmpty()}" else "Volume ${gestureHudLabel.orEmpty()}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    // Transient Double-Tap Seek HUD
                    AnimatedVisibility(
                        visible = seekHudText != null,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.78f),
                            shape = CircleShape
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = if (seekHudText == "-10s") Icons.Rounded.Replay10 else Icons.Rounded.Forward10,
                                    contentDescription = null,
                                    tint = Color.White
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(seekHudText.orEmpty(), color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 3. Action Pills Row directly below Thumbnail (SHARE | SAVE | LYRICS | SLEEP)
            item {
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    PlayerActionPill(
                        icon = Icons.Rounded.Share,
                        label = "SHARE",
                        containerColor = pillTint,
                        tint = Color.White,
                        onClick = { shareTrackFromPlayer(context, track) },
                        modifier = Modifier.testTag("player_share_button")
                    )
                    PlayerActionPill(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "SAVE",
                        containerColor = pillTint,
                        tint = Color.White,
                        onClick = { onAddToPlaylist(track) },
                        modifier = Modifier.testTag("player_save_playlist_button")
                    )
                    PlayerActionPill(
                        icon = Icons.Rounded.Lyrics,
                        label = "LYRICS",
                        containerColor = if (showLyricsStage) accentTint.copy(alpha = 0.34f) else pillTint,
                        tint = if (showLyricsStage) Color.White else Color.White,
                        onClick = { showLyricsStage = !showLyricsStage },
                        modifier = Modifier.testTag("player_lyrics_toggle_button")
                    )
                    val sleepLabel = if (playbackState.sleepTimer.isActive) {
                        if (playbackState.sleepTimer.remainingSeconds > 0) {
                            formatCountdown(playbackState.sleepTimer.remainingSeconds)
                        } else {
                            "END"
                        }
                    } else {
                        "SLEEP"
                    }
                    PlayerActionPill(
                        icon = Icons.Rounded.Bedtime,
                        label = sleepLabel,
                        containerColor = if (playbackState.sleepTimer.isActive) accentTint.copy(alpha = 0.30f) else pillTint,
                        tint = if (playbackState.sleepTimer.isActive) accentTint else Color.White,
                        onClick = onOpenSleepTimer,
                        modifier = Modifier.testTag("player_sleep_timer_button")
                    )
                }
            }

            // 4. Title + Artist on Left | Heart & Offline Download right beside Heart on Right
            item {
                Spacer(modifier = Modifier.height(22.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 26.dp, end = 16.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 23.sp
                            ),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = { onToggleFavorite(track) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("player_favorite_button")
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isFavorite) "Remove from liked" else "Add to liked",
                            tint = if (isFavorite) accentTint else Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    IconButton(
                        onClick = { onToggleDownload(track) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("player_download_button")
                    ) {
                        when (downloadStatus) {
                            DownloadStatus.COMPLETED -> Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Downloaded offline — tap to remove",
                                tint = YtmSuccessGreen,
                                modifier = Modifier.size(25.dp)
                            )
                            DownloadStatus.DOWNLOADING -> CircularProgressIndicator(
                                color = accentTint,
                                strokeWidth = 2.4.dp,
                                modifier = Modifier.size(22.dp)
                            )
                            DownloadStatus.FAILED -> Icon(
                                imageVector = Icons.Rounded.DownloadForOffline,
                                contentDescription = "Download failed — tap to retry",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(25.dp)
                            )
                            DownloadStatus.NONE -> Icon(
                                imageVector = Icons.Rounded.DownloadForOffline,
                                contentDescription = "Download for offline streaming",
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(25.dp)
                            )
                        }
                    }
                }
            }

            // 5. Scrubbable Seekbar + Timestamps + Transport Controls (with prominent Loop button)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 10.dp)
                ) {
                    Slider(
                        value = currentFraction,
                        onValueChange = { sliderOverride = it },
                        onValueChangeFinished = {
                            val targetMs = ((sliderOverride ?: currentFraction) * durationMs).toLong()
                            sliderOverride = null
                            onSeekTo(targetMs)
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                        )
                    )
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                    ) {
                        val displayedPos = ((sliderOverride ?: currentFraction) * durationMs).toLong()
                        Text(
                            text = formatDuration(displayedPos),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                        Text(
                            text = formatDuration(playbackState.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                    }

                    if (playbackState.playerError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            color = Color.Black.copy(alpha = 0.38f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = playbackState.playerError,
                                    color = Color(0xFFFFB4AB),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(onClick = onRetryPlayback) {
                                    Text("Retry")
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // Shuffle
                        IconButton(
                            onClick = onToggleShuffle,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("player_shuffle_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = if (playbackState.shuffleEnabled) "Shuffle on" else "Shuffle off",
                                tint = if (playbackState.shuffleEnabled) Color.White else Color.White.copy(alpha = 0.50f),
                                modifier = Modifier.size(26.dp)
                            )
                        }

                        // Previous
                        IconButton(
                            onClick = onSkipPrevious,
                            modifier = Modifier
                                .size(52.dp)
                                .testTag("player_previous_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = "Previous",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp)
                            )
                        }

                        // Large Play/Pause Circle
                        Surface(
                            onClick = onTogglePlayPause,
                            shape = CircleShape,
                            color = playCircleColor,
                            tonalElevation = 6.dp,
                            modifier = Modifier
                                .size(68.dp)
                                .testTag("full_player_play_pause")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (playbackState.isBuffering) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.6.dp,
                                        modifier = Modifier.size(28.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                                        tint = Color.White,
                                        modifier = Modifier.size(38.dp)
                                    )
                                }
                            }
                        }

                        // Next
                        IconButton(
                            onClick = onSkipNext,
                            modifier = Modifier
                                .size(52.dp)
                                .testTag("player_next_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = "Next",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp)
                            )
                        }

                        // Loop / Repeat Button (OFF -> ONE -> ALL -> OFF)
                        val repeatActive = playbackState.repeatMode != Player.REPEAT_MODE_OFF
                        IconButton(
                            onClick = onCycleRepeat,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(if (repeatActive) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                                .testTag("player_repeat_button")
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = if (playbackState.repeatMode == Player.REPEAT_MODE_ONE) {
                                        Icons.Rounded.RepeatOne
                                    } else {
                                        Icons.Rounded.Repeat
                                    },
                                    contentDescription = when (playbackState.repeatMode) {
                                        Player.REPEAT_MODE_ONE -> "Loop current song"
                                        Player.REPEAT_MODE_ALL -> "Loop queue"
                                        else -> "Loop off"
                                    },
                                    tint = if (repeatActive) accentTint else Color.White.copy(alpha = 0.50f),
                                    modifier = Modifier.size(26.dp)
                                )
                                if (playbackState.repeatMode == Player.REPEAT_MODE_ALL) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(4.dp)
                                            .clip(CircleShape)
                                            .background(accentTint)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    // Compact Volume Slider Row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                            contentDescription = "Volume down",
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(18.dp)
                        )
                        Slider(
                            value = volumeFraction,
                            onValueChange = { newVal ->
                                volumeFraction = newVal.coerceIn(0f, 1f)
                                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val targetVol = (volumeFraction * maxVol).roundToInt().coerceIn(0, maxVol)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White.copy(alpha = 0.9f),
                                activeTrackColor = accentTint,
                                inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp)
                                .testTag("player_volume_slider")
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Volume up",
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // 6. Centered Bottom Expand Chevron (^ -> UP NEXT | LYRICS | DETAILS | RELATED)
            item {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                ) {
                    IconButton(
                        onClick = {
                            showQueueSection = !showQueueSection
                            if (showQueueSection) {
                                scope.launch {
                                    delay(50L)
                                    listState.animateScrollToItem(6)
                                }
                            }
                        },
                        modifier = Modifier.testTag("player_queue_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (showQueueSection) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                            contentDescription = if (showQueueSection) "Hide queue drawer" else "Show Up Next queue & lyrics",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            if (showQueueSection) {
                // Bottom Tabs: UP NEXT | LYRICS | DETAILS | RELATED
                item {
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        listOf("UP NEXT", "LYRICS", "DETAILS", "RELATED").forEachIndexed { idx, label ->
                            val selected = bottomTab == idx
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { bottomTab = idx }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.58f)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .width(36.dp)
                                        .height(2.dp)
                                        .background(if (selected) Color.White else Color.Transparent)
                                )
                            }
                        }
                    }
                }

                when (bottomTab) {
                    0 -> {
                        itemsIndexed(playbackState.queue) { idx, qTrack ->
                            val active = idx == playbackState.currentIndex
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (active) Color.White.copy(alpha = 0.12f) else Color.Transparent
                                    )
                                    .holdTwoSecondsForOptions(key = qTrack.id) { onOpenTrackOptions(qTrack) }
                                    .clickable { onSelectQueueIndex(idx) }
                                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                            ) {
                                TrackArtwork(
                                    thumbnailUrl = qTrack.thumbnailUrl,
                                    contentDescription = qTrack.title,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = qTrack.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (active) accentTint else Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${qTrack.artist} • ${formatDuration(qTrack.durationMs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.68f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (idx > 0) {
                                    IconButton(
                                        onClick = { onMoveQueueItem(idx, idx - 1) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowUpward,
                                            contentDescription = "Move up in queue",
                                            tint = Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                if (idx < playbackState.queue.lastIndex) {
                                    IconButton(
                                        onClick = { onMoveQueueItem(idx, idx + 1) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowDownward,
                                            contentDescription = "Move down in queue",
                                            tint = Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                if (playbackState.queue.size > 1) {
                                    IconButton(
                                        onClick = { onRemoveQueueItem(idx) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove from queue",
                                            tint = Color.White.copy(alpha = 0.72f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    1 -> {
                        item {
                            Surface(
                                color = Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(380.dp)
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                LyricsView(
                                    lyricsState = lyricsState,
                                    positionMs = playbackState.positionMs,
                                    accentColor = accentTint,
                                    isCompactStage = false,
                                    onSeekTo = onSeekTo,
                                    onRetry = onRetryLyrics,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                    2 -> {
                        item {
                            Surface(
                                color = Color.White.copy(alpha = 0.10f),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 8.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    Text(track.title, style = MaterialTheme.typography.titleMedium, color = Color.White)
                                    Text(
                                        text = track.description.ifBlank {
                                            "Streaming ad-free audio via Jetpack Media3 ExoPlayer with offline caching."
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White.copy(alpha = 0.78f)
                                    )
                                    Text(
                                        text = "Offline status: ${downloadStatus.name} • Background Playback: Enabled",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = YtmSuccessGreen
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        val related = playbackState.queue.filter { it.id != track.id }.ifEmpty { playbackState.queue }
                        itemsIndexed(related) { _, rTrack ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .holdTwoSecondsForOptions(key = rTrack.id) { onOpenTrackOptions(rTrack) }
                                    .clickable {
                                        val idx = playbackState.queue.indexOfFirst { it.id == rTrack.id }
                                        if (idx >= 0) onSelectQueueIndex(idx)
                                    }
                                    .padding(horizontal = 20.dp, vertical = 8.dp)
                            ) {
                                TrackArtwork(
                                    thumbnailUrl = rTrack.thumbnailUrl,
                                    contentDescription = rTrack.title,
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rTrack.title, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1)
                                    Text(rTrack.artist, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.68f), maxLines = 1)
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
private fun PlayerActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    containerColor: Color,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        color = containerColor,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.4.sp
                ),
                color = tint
            )
        }
    }
}

private fun shareTrackFromPlayer(context: Context, track: MediaTrack) {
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
    val chooser = Intent.createChooser(intent, "Share ${track.title}")
    if (context.findActivity() == null) {
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
