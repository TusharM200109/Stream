package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.serialization.Serializable

enum class ThemeMode(val label: String) {
    DYNAMIC("Dynamic"),
    SYSTEM("System default"),
    DARK("Dark"),
    LIGHT("Light");

    companion object {
        fun fromRaw(raw: String?): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: DYNAMIC
    }
}

enum class PlayerUiStyle(val label: String, val description: String) {
    STANDARD("Standard", "Classic playback controls without edge swipe gestures"),
    GESTURE("Gesture", "Swipe left/right for brightness & volume, double-tap seek");

    companion object {
        fun fromRaw(raw: String?): PlayerUiStyle =
            entries.firstOrNull { it.name == raw } ?: GESTURE
    }
}

enum class DiscoverContentMode(val label: String, val description: String) {
    ALL("All Music & Videos", "Personalized feed, mixes, and videos"),
    MUSIC_ONLY("Music & Songs Only", "Focus on audio tracks and albums"),
    VIDEOS_ONLY("Music Videos Only", "Official music videos and live performances"),
    CHARTS("Charts & Trending", "Top regional and global trending tracks");

    companion object {
        fun fromRaw(raw: String?): DiscoverContentMode =
            entries.firstOrNull { it.name == raw } ?: ALL
    }
}

enum class StreamingQuality(val label: String, val description: String) {
    LOW("Low", "Data saver (~64–96 kbps)"),
    HIGH("High", "Highest available audio & video bitrate");

    companion object {
        fun fromRaw(raw: String?): StreamingQuality =
            entries.firstOrNull { it.name == raw } ?: HIGH
    }
}

enum class DownloadFileFormat(
    val label: String,
    val primaryExtension: String,
    val mimeType: String
) {
    OPUS_OGG("Opus / OGG", "ogg", "audio/ogg"),
    M4A("M4A (AAC)", "m4a", "audio/mp4");

    companion object {
        fun fromRaw(raw: String?): DownloadFileFormat =
            entries.firstOrNull { it.name == raw } ?: M4A
    }
}

enum class EqualizerPreset(val label: String, val bandsMb: List<Int>) {
    FLAT("Flat", listOf(0, 0, 0, 0, 0)),
    BASS_BOOST("Bass Boost", listOf(650, 450, 50, 100, 200)),
    POP("Pop", listOf(-100, 300, 450, 300, -100)),
    ROCK("Rock", listOf(500, 300, -100, 350, 500)),
    JAZZ("Jazz", listOf(350, 200, -150, 250, 350)),
    CLASSICAL("Classical", listOf(400, 200, -100, 250, 450)),
    VOCAL("Vocal", listOf(-200, -100, 500, 400, 100)),
    CUSTOM("Custom", listOf(0, 0, 0, 0, 0));

    companion object {
        fun fromRaw(raw: String?): EqualizerPreset =
            entries.firstOrNull { it.name == raw } ?: FLAT
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DYNAMIC,
    val languageTag: String = "",
    val playerUiStyle: PlayerUiStyle = PlayerUiStyle.GESTURE,
    val discoverContentMode: DiscoverContentMode = DiscoverContentMode.ALL,
    val discoverRegionCode: String = "IN",
    val homeContentCount: Int = 24,
    val cacheHomeFeedData: Boolean = true,
    val streamingQuality: StreamingQuality = StreamingQuality.HIGH,
    val loudnessNormalization: Boolean = false,
    val cacheSongs: Boolean = true,
    val skipSilence: Boolean = false,
    val restoreLastPlaybackSession: Boolean = true,
    val autoOpenPlayerScreen: Boolean = false,
    val equalizerEnabled: Boolean = false,
    val equalizerPreset: EqualizerPreset = EqualizerPreset.FLAT,
    val equalizerBandsMb: List<Int> = listOf(0, 0, 0, 0, 0),
    val stopMusicOnTaskClear: Boolean = false,
    val autoDownloadFavorites: Boolean = false,
    val downloadFileFormat: DownloadFileFormat = DownloadFileFormat.M4A,
    val exportLocationUri: String = "",
    val exportLocationLabel: String = ""
)

@Serializable
data class LastPlaybackSession(
    val track: MediaTrack,
    val queue: List<MediaTrack> = emptyList(),
    val positionMs: Long = 0L,
    val playerModeName: String = "SONG"
)

enum class PlayerMode {
    SONG, VIDEO
}

enum class MoodCategory(val label: String, val query: String) {
    ALL("All", "trending music video"),
    ENERGIZE("Energize", "electronic dance music upbeat"),
    RELAX("Relax", "lofi chill beats acoustic"),
    WORKOUT("Workout", "workout pump hip hop rock"),
    FOCUS("Focus", "ambient instrumental study music"),
    COMMUTE("Commute", "indie pop driving playlist"),
    PARTY("Party", "dance pop club hits")
}

enum class DownloadStatus {
    NONE, DOWNLOADING, COMPLETED, FAILED;

    companion object {
        fun fromRaw(raw: String?): DownloadStatus =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

@Serializable
data class MediaTrack(
    val id: String,
    val title: String,
    val artist: String,
    val albumOrChannel: String = "",
    val thumbnailUrl: String = "",
    val streamUrl: String,
    val videoUrl: String? = null,
    val durationMs: Long = 0L,
    val hasVideo: Boolean = false,
    val viewCountText: String = "",
    val category: String = "Music",
    val description: String = "",
    val youtubeVideoId: String? = null,
    val hasDirectStream: Boolean = false
) {
    val sanitizedDocId: String
        get() = id.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(120).ifBlank { "track_item" }

    fun withoutEphemeralDirectUrl(): MediaTrack {
        val vid = youtubeVideoId?.trim()
        val isEphemeralCdn = streamUrl.contains("googlevideo.com", ignoreCase = true) ||
            streamUrl.contains("piped", ignoreCase = true) && !vid.isNullOrBlank()
        return if (!vid.isNullOrBlank() && streamUrl.startsWith("http") &&
            (isEphemeralCdn || !hasDirectStream)
        ) {
            copy(
                streamUrl = "https://www.youtube.com/watch?v=$vid",
                videoUrl = null,
                hasDirectStream = false
            )
        } else {
            this
        }
    }
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class UserProfileDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val themeMode: String = ThemeMode.DYNAMIC.name,
    val offlineOnly: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PlaylistDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val description: String = "",
    val coverUrl: String = "",
    val trackCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PlaylistTrackDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val playlistId: String = "",
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val thumbnailUrl: String = "",
    val streamUrl: String = "",
    val videoUrl: String? = null,
    val durationMs: Long = 0L,
    val hasVideo: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toMediaTrack(): MediaTrack = MediaTrack(
        id = trackId,
        title = title,
        artist = artist,
        thumbnailUrl = thumbnailUrl,
        streamUrl = streamUrl,
        videoUrl = videoUrl,
        durationMs = durationMs,
        hasVideo = hasVideo,
        youtubeVideoId = if (trackId.startsWith("yt_")) trackId.removePrefix("yt_").takeIf { it.isNotBlank() } else null,
        hasDirectStream = streamUrl.startsWith("file://") || (
            streamUrl.startsWith("http") &&
                !streamUrl.contains("youtube.com/watch", ignoreCase = true) &&
                !streamUrl.contains("googlevideo.com", ignoreCase = true)
            )
    )
}

@Keep
@IgnoreExtraProperties
data class FavoriteTrackDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val thumbnailUrl: String = "",
    val streamUrl: String = "",
    val videoUrl: String? = null,
    val durationMs: Long = 0L,
    val hasVideo: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toMediaTrack(): MediaTrack = MediaTrack(
        id = trackId,
        title = title,
        artist = artist,
        thumbnailUrl = thumbnailUrl,
        streamUrl = streamUrl,
        videoUrl = videoUrl,
        durationMs = durationMs,
        hasVideo = hasVideo,
        youtubeVideoId = if (trackId.startsWith("yt_")) trackId.removePrefix("yt_").takeIf { it.isNotBlank() } else null,
        hasDirectStream = streamUrl.startsWith("file://") || (
            streamUrl.startsWith("http") &&
                !streamUrl.contains("youtube.com/watch", ignoreCase = true) &&
                !streamUrl.contains("googlevideo.com", ignoreCase = true)
            )
    )
}

fun MediaTrack.toFirestoreTrackPayload(
    userId: String,
    playlistId: String? = null
): Map<String, Any> {
    val persistedTrack = withoutEphemeralDirectUrl()
    val map = mutableMapOf<String, Any?>(
        "userId" to userId,
        "trackId" to persistedTrack.sanitizedDocId,
        "title" to persistedTrack.title.take(200).ifBlank { "Untitled Track" },
        "artist" to persistedTrack.artist.take(120).ifBlank { "Unknown Artist" },
        "thumbnailUrl" to persistedTrack.thumbnailUrl.take(500),
        "streamUrl" to persistedTrack.streamUrl.take(1000),
        "videoUrl" to persistedTrack.videoUrl?.takeIf { it.isNotBlank() }?.take(1000),
        "durationMs" to persistedTrack.durationMs.coerceIn(0L, 86_400_000L),
        "hasVideo" to persistedTrack.hasVideo,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
    if (playlistId != null) {
        map["playlistId"] = playlistId
    }
    @Suppress("UNCHECKED_CAST")
    return map.filterValues { it != null } as Map<String, Any>
}

@Serializable
data class LyricLine(
    val timestampMs: Long? = null,
    val text: String
)

data class TrackLyrics(
    val trackId: String,
    val lines: List<LyricLine>,
    val isSynced: Boolean,
    val source: String
)

data class SearchArtistItem(
    val name: String,
    val thumbnailUrl: String,
    val subtitle: String,
    val topTrack: MediaTrack? = null
)

data class SearchPlaylistItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String,
    val isUserPlaylist: Boolean = false,
    val tracks: List<MediaTrack> = emptyList()
)

data class CategorizedSearchResults(
    val query: String = "",
    val topResult: MediaTrack? = null,
    val songs: List<MediaTrack> = emptyList(),
    val artists: List<SearchArtistItem> = emptyList(),
    val playlists: List<SearchPlaylistItem> = emptyList()
)

data class SearchSuggestionItem(
    val text: String,
    val isRecent: Boolean = false,
    val matchedTrack: MediaTrack? = null
)

data class HomeDynamicSections(
    val anchorTrack: MediaTrack? = null,
    val moreLikeTrack: List<MediaTrack> = emptyList(),
    val artistName: String = "",
    val becauseArtist: List<MediaTrack> = emptyList(),
    val radioMix: List<MediaTrack> = emptyList(),
    val isLoading: Boolean = false
)

