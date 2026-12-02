package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.model.DownloadStatus
import com.example.model.MediaTrack

@Entity(tableName = "cached_tracks")
data class CachedTrackEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artist: String,
    val albumOrChannel: String,
    val thumbnailUrl: String,
    val streamUrl: String,
    val videoUrl: String?,
    val durationMs: Long,
    val hasVideo: Boolean,
    val cachedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadStatus: String = DownloadStatus.NONE.name,
    val cachedAtEpochMs: Long = System.currentTimeMillis()
) {
    fun toMediaTrack(): MediaTrack = MediaTrack(
        id = trackId,
        title = title,
        artist = artist,
        albumOrChannel = albumOrChannel,
        thumbnailUrl = thumbnailUrl,
        streamUrl = streamUrl,
        videoUrl = videoUrl,
        durationMs = durationMs,
        hasVideo = hasVideo,
        category = "Offline",
        youtubeVideoId = if (trackId.startsWith("yt_")) trackId.removePrefix("yt_").takeIf { it.isNotBlank() } else null,
        hasDirectStream = streamUrl.startsWith("file://") ||
            (streamUrl.startsWith("http") && !streamUrl.contains("youtube.com/watch"))
    )
}
