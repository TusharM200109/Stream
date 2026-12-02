package com.example.data.remote

import android.net.Uri
import com.example.data.local.BridgeSettings
import com.example.model.MediaTrack
import com.example.model.MoodCategory
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class BridgeHealthResponse(
    val ok: Boolean = false,
    val library: String = "",
    val authenticated: Boolean = false
)

@JsonClass(generateAdapter = true)
data class BridgeTrackListResponse(
    val items: List<BridgeTrackDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BridgeTrackDto(
    val videoId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val thumbnailUrl: String = "",
    val durationMs: Long = 0L,
    val hasVideo: Boolean = false,
    val viewCountText: String = "",
    val category: String = "Music",
    val streamUrl: String? = null,
    val videoUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class BridgeStreamResponse(
    val audioUrl: String? = null,
    val videoUrl: String? = null,
    val userAgent: String? = null,
    val durationMs: Long = 0L
)

interface YtMusicBridgeService {
    @GET("health")
    suspend fun health(
        @Header("Authorization") authorization: String?
    ): BridgeHealthResponse

    @GET("feed")
    suspend fun getFeed(
        @Query("mood") mood: String,
        @Header("Authorization") authorization: String?
    ): BridgeTrackListResponse

    @GET("charts")
    suspend fun getCharts(
        @Query("country") country: String = "IN",
        @Header("Authorization") authorization: String?
    ): BridgeTrackListResponse

    @GET("search")
    suspend fun search(
        @Query("q") query: String,
        @Query("filter") filter: String?,
        @Header("Authorization") authorization: String?
    ): BridgeTrackListResponse

    @GET("radio")
    suspend fun getRadio(
        @Query("videoId") videoId: String,
        @Header("Authorization") authorization: String?
    ): BridgeTrackListResponse

    @GET("stream")
    suspend fun getStream(
        @Query("videoId") videoId: String,
        @Header("Authorization") authorization: String?
    ): BridgeStreamResponse
}

class YtMusicBridgeClient {

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()
    }

    private val okHttpClient: OkHttpClient by lazy {
        val logger = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        OkHttpClient.Builder()
            .addInterceptor(logger)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var cachedServicePair: Pair<String, YtMusicBridgeService>? = null

    fun validateUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return "Enter your Python ytmusicapi server URL."
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return "Invalid URL format."
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return "URL must start with https:// (or http://10.0.2.2:8000 for emulator)."
        }
        if (host.isBlank()) return "URL must include a valid host or IP."
        if (scheme == "http" && host !in setOf("10.0.2.2", "localhost", "127.0.0.1")) {
            return "Remote servers must use https:// (only local emulator 10.0.2.2/localhost supports http://)."
        }
        return null
    }

    private fun serviceFor(baseUrl: String): YtMusicBridgeService {
        val normalized = baseUrl.trim().trimEnd('/') + "/"
        val existing = cachedServicePair
        if (existing != null && existing.first == normalized) {
            return existing.second
        }
        val service = Retrofit.Builder()
            .baseUrl(normalized)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(YtMusicBridgeService::class.java)
        cachedServicePair = normalized to service
        return service
    }

    private fun authHeader(token: String): String? =
        token.trim().takeIf { it.isNotEmpty() }?.let { "Bearer $it" }

    suspend fun checkHealth(baseUrl: String, apiToken: String): Result<BridgeHealthResponse> =
        withContext(Dispatchers.IO) {
            val validationError = validateUrl(baseUrl)
            if (validationError != null) {
                return@withContext Result.failure(IllegalArgumentException(validationError))
            }
            try {
                val res = serviceFor(baseUrl).health(authHeader(apiToken))
                if (!res.ok) {
                    Result.failure(IllegalStateException("Server responded, but ytmusicapi reported not ready."))
                } else {
                    Result.success(res)
                }
            } catch (e: Exception) {
                Result.failure(IllegalStateException(formatReadableError(e), e))
            }
        }

    suspend fun getFeed(settings: BridgeSettings, mood: MoodCategory): List<MediaTrack> =
        withContext(Dispatchers.IO) {
            val res = serviceFor(settings.baseUrl).getFeed(
                mood = mood.name.lowercase(),
                authorization = authHeader(settings.apiToken)
            )
            res.items.mapNotNull { mapTrack(it, mood.label) }
        }

    suspend fun getCharts(settings: BridgeSettings): List<MediaTrack> =
        withContext(Dispatchers.IO) {
            val res = serviceFor(settings.baseUrl).getCharts(
                country = "IN",
                authorization = authHeader(settings.apiToken)
            )
            res.items.mapNotNull { mapTrack(it, "Chart") }
        }

    suspend fun search(settings: BridgeSettings, query: String, filter: String?): List<MediaTrack> =
        withContext(Dispatchers.IO) {
            val res = serviceFor(settings.baseUrl).search(
                query = query,
                filter = filter,
                authorization = authHeader(settings.apiToken)
            )
            res.items.mapNotNull { mapTrack(it, "Search") }
        }

    suspend fun getRadio(settings: BridgeSettings, videoId: String): List<MediaTrack> =
        withContext(Dispatchers.IO) {
            val res = serviceFor(settings.baseUrl).getRadio(
                videoId = videoId,
                authorization = authHeader(settings.apiToken)
            )
            res.items.mapNotNull { mapTrack(it, "Radio") }
        }

    suspend fun getDirectStream(settings: BridgeSettings, videoId: String): BridgeStreamResponse? =
        withContext(Dispatchers.IO) {
            runCatching {
                serviceFor(settings.baseUrl).getStream(
                    videoId = videoId,
                    authorization = authHeader(settings.apiToken)
                )
            }.getOrNull()
        }

    private fun mapTrack(dto: BridgeTrackDto, defaultCategory: String): MediaTrack? {
        val vid = dto.videoId.trim()
        if (vid.isBlank()) return null
        val directStream = dto.streamUrl?.trim()?.takeIf { it.startsWith("http") }
        val directVideo = dto.videoUrl?.trim()?.takeIf { it.startsWith("http") }
        return MediaTrack(
            id = "yt_$vid",
            title = dto.title.ifBlank { "Music Track" },
            artist = dto.artist.ifBlank { "YouTube Music Artist" },
            albumOrChannel = dto.album,
            thumbnailUrl = dto.thumbnailUrl,
            streamUrl = directStream ?: "https://www.youtube.com/watch?v=$vid",
            videoUrl = directVideo,
            durationMs = dto.durationMs.takeIf { it > 0L } ?: 210_000L,
            hasVideo = dto.hasVideo || directVideo != null,
            viewCountText = dto.viewCountText,
            category = dto.category.ifBlank { defaultCategory },
            description = if (directStream != null) {
                "Streaming direct audio via Python ytmusicapi bridge."
            } else {
                "Discovered via Python ytmusicapi bridge."
            },
            youtubeVideoId = vid,
            hasDirectStream = directStream != null
        )
    }

    fun formatReadableError(error: Throwable): String = when (error) {
        is HttpException -> when (error.code()) {
            401, 403 -> "Unauthorized (${error.code()}) — check your API token."
            404 -> "Endpoint not found (404) — make sure you're running python-bridge/server.py."
            else -> "Server error HTTP ${error.code()}."
        }
        is ConnectException -> "Connection refused — verify uvicorn is running and reachable."
        is SocketTimeoutException -> "Connection timed out — check server URL or firewall."
        is UnknownHostException -> "Host not found — check the server address."
        else -> error.localizedMessage ?: "Unable to reach Python ytmusicapi bridge."
    }
}
