package com.example.data.remote

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class YouTubeVideoListResponse(
    val items: List<YouTubeVideoItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class YouTubeVideoItem(
    val id: String = "",
    val snippet: YouTubeSnippet? = null,
    val contentDetails: YouTubeContentDetails? = null,
    val statistics: YouTubeStatistics? = null,
    val status: YouTubeStatus? = null
)

@JsonClass(generateAdapter = true)
data class YouTubeStatus(
    val embeddable: Boolean = true
)

@JsonClass(generateAdapter = true)
data class YouTubeSearchResponse(
    val items: List<YouTubeSearchItem> = emptyList()
)

@JsonClass(generateAdapter = true)
data class YouTubeSearchItem(
    val id: YouTubeSearchId? = null,
    val snippet: YouTubeSnippet? = null
)

@JsonClass(generateAdapter = true)
data class YouTubeSearchId(
    val videoId: String? = null
)

@JsonClass(generateAdapter = true)
data class YouTubeSnippet(
    val title: String = "",
    val description: String = "",
    val channelTitle: String = "",
    val thumbnails: YouTubeThumbnails? = null
)

@JsonClass(generateAdapter = true)
data class YouTubeThumbnails(
    val high: YouTubeThumbnail? = null,
    val medium: YouTubeThumbnail? = null,
    val standard: YouTubeThumbnail? = null,
    val maxres: YouTubeThumbnail? = null
) {
    fun bestUrl(): String =
        maxres?.url ?: standard?.url ?: high?.url ?: medium?.url ?: ""
}

@JsonClass(generateAdapter = true)
data class YouTubeThumbnail(
    val url: String = ""
)

@JsonClass(generateAdapter = true)
data class YouTubeContentDetails(
    val duration: String? = null
)

@JsonClass(generateAdapter = true)
data class YouTubeStatistics(
    val viewCount: String? = null
)

object YouTubeParsers {
    private val isoRegex = Regex("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?")

    fun parseIsoDurationMs(iso: String?): Long {
        if (iso.isNullOrBlank()) return 210_000L
        val match = isoRegex.matchEntire(iso) ?: return 210_000L
        val hours = match.groupValues[1].toLongOrNull() ?: 0L
        val minutes = match.groupValues[2].toLongOrNull() ?: 0L
        val seconds = match.groupValues[3].toLongOrNull() ?: 0L
        val totalMs = ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L
        return if (totalMs > 0L) totalMs else 210_000L
    }

    fun formatViewCount(raw: String?): String {
        val count = raw?.toLongOrNull() ?: return ""
        return when {
            count >= 1_000_000_000L -> String.format("%.1fB views", count / 1_000_000_000.0)
            count >= 1_000_000L -> String.format("%.1fM views", count / 1_000_000.0)
            count >= 1_000L -> String.format("%.1fK views", count / 1_000.0)
            else -> "$count views"
        }
    }
}
