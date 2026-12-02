package com.example.ui.components

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.LrcParser
import com.example.ui.viewmodel.LyricsUiState

@Composable
fun LyricsView(
    lyricsState: LyricsUiState,
    positionMs: Long,
    accentColor: Color,
    isCompactStage: Boolean = false,
    onSeekTo: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (lyricsState) {
        is LyricsUiState.Idle,
        is LyricsUiState.Loading -> {
            Box(
                contentAlignment = Alignment.Center,
                modifier = modifier
                    .fillMaxSize()
                    .padding(24.dp)
                    .testTag("lyrics_loading")
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = accentColor, modifier = Modifier.size(32.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Loading synced lyrics...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                }
            }
        }

        is LyricsUiState.Unavailable -> {
            Box(
                contentAlignment = Alignment.Center,
                modifier = modifier
                    .fillMaxSize()
                    .padding(24.dp)
                    .testTag("lyrics_unavailable")
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.52f),
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = lyricsState.reason.ifBlank { "Lyrics not available for this track" },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.85f),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(onClick = onRetry) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Try Again", color = Color.White)
                    }
                }
            }
        }

        is LyricsUiState.Loaded -> {
            val lyrics = lyricsState.lyrics
            val lines = lyrics.lines
            val activeIndex = if (lyrics.isSynced) {
                LrcParser.findActiveLineIndex(lines, positionMs)
            } else {
                -1
            }

            val listState = rememberLazyListState()
            LaunchedEffect(activeIndex, lyrics.trackId) {
                if (lyrics.isSynced && activeIndex >= 0) {
                    // Keep active line centered in the viewport
                    val viewportOffset = if (isCompactStage) -140 else -180
                    runCatching {
                        listState.animateScrollToItem(
                            index = activeIndex,
                            scrollOffset = viewportOffset
                        )
                    }
                }
            }

            Column(
                modifier = modifier
                    .fillMaxSize()
                    .testTag("lyrics_loaded_container")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Surface(
                        color = accentColor.copy(alpha = 0.24f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = if (lyrics.isSynced) "SYNCED LYRICS • TAP LINE TO SEEK" else "${lyrics.source.uppercase()} • PLAIN TEXT",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        start = 18.dp,
                        end = 18.dp,
                        top = if (isCompactStage) 48.dp else 16.dp,
                        bottom = if (isCompactStage) 72.dp else 40.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(lines) { index, line ->
                        val isActive = lyrics.isSynced && index == activeIndex
                        val isPast = lyrics.isSynced && activeIndex >= 0 && index < activeIndex
                        val targetColor = when {
                            !lyrics.isSynced -> Color.White.copy(alpha = 0.90f)
                            isActive -> Color.White
                            isPast -> Color.White.copy(alpha = 0.36f)
                            else -> Color.White.copy(alpha = 0.56f)
                        }
                        val animatedColor by animateColorAsState(
                            targetValue = targetColor,
                            label = "lyric_line_color"
                        )
                        val ts = line.timestampMs

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isActive) Color.White.copy(alpha = 0.12f) else Color.Transparent
                                )
                                .then(
                                    if (ts != null) {
                                        Modifier.clickable { onSeekTo(ts) }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            if (ts != null && !isCompactStage) {
                                Text(
                                    text = formatDuration(ts),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isActive) accentColor else Color.White.copy(alpha = 0.38f),
                                    modifier = Modifier.width(42.dp)
                                )
                            }
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = when {
                                        isActive -> 21.sp
                                        isCompactStage -> 17.sp
                                        else -> 18.sp
                                    },
                                    lineHeight = if (isActive) 28.sp else 24.sp,
                                    fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.SemiBold
                                ),
                                color = animatedColor,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
