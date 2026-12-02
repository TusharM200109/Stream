package com.example.data.remote

import android.util.Log
import com.example.Constants
import com.example.data.local.WidgetPreferencesStore
import com.example.model.CategorizedSearchResults
import com.example.model.DiscoverContentMode
import com.example.model.DownloadFileFormat
import com.example.model.HomeDynamicSections
import com.example.model.MediaTrack
import com.example.model.MoodCategory
import com.example.model.PlaylistDoc
import com.example.model.SearchArtistItem
import com.example.model.SearchPlaylistItem
import com.example.model.StreamingQuality
import com.example.util.LanguageCatalog
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class YouTubeRepository(
    private val preferencesStore: WidgetPreferencesStore,
    private val bridgeClient: YtMusicBridgeClient = YtMusicBridgeClient(),
    private val nativeYtMusicClient: YtMusicNativeClient = YtMusicNativeClient()
) {

    private val apiKey: String
        get() = Constants.YOUTUBE_API_KEY

    val isYouTubeApiKeyConfigured: Boolean
        get() = Constants.isYouTubeApiKeyConfigured

    private val apiService: YouTubeApiService by lazy {
        val logger = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(logger)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
        val moshi = Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()
        Retrofit.Builder()
            .baseUrl(Constants.YOUTUBE_API_BASE_URL)
            .client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(YouTubeApiService::class.java)
    }

    suspend fun testBridgeConnection(baseUrl: String, apiToken: String): Result<BridgeHealthResponse> =
        bridgeClient.checkHealth(baseUrl, apiToken)

    fun validateBridgeUrl(baseUrl: String): String? =
        bridgeClient.validateUrl(baseUrl)

    fun getLastStreamResolutionDiagnostic(): String? =
        nativeYtMusicClient.lastStreamResolutionError

    suspend fun fetchHomeFeed(mood: MoodCategory): FeedResult = withContext(Dispatchers.IO) {
        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode
        val maxCount = settings.homeContentCount.coerceIn(10, 50)
        val discoverMode = settings.discoverContentMode
        val cacheKey = "${mood.name}_${langCode}_${regionCode}_${discoverMode.name}_$maxCount"

        val bridge = preferencesStore.getBridgeSettingsSnapshot()
        var bridgeWarning: String? = null

        if (bridge.enabled && bridge.baseUrl.isNotBlank() && bridgeClient.validateUrl(bridge.baseUrl) == null) {
            try {
                val rawBridgeTracks = if (discoverMode == DiscoverContentMode.CHARTS && mood == MoodCategory.ALL) {
                    bridgeClient.getCharts(bridge)
                } else {
                    bridgeClient.getFeed(bridge, mood)
                }
                val bridgeTracks = applyDiscoverFilter(rawBridgeTracks, discoverMode).take(maxCount)
                if (bridgeTracks.isNotEmpty()) {
                    if (settings.cacheHomeFeedData) {
                        preferencesStore.saveCachedHomeFeed(cacheKey, bridgeTracks)
                    }
                    return@withContext FeedResult(
                        tracks = bridgeTracks,
                        isUsingLiveApi = true,
                        statusMessage = "Connected to custom Python ytmusicapi server"
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Custom Python ytmusicapi bridge feed failed; falling back to built-in YouTube Music", e)
                bridgeWarning = "Custom server unreachable (${bridgeClient.formatReadableError(e)}). Using built-in YouTube Music."
            }
        }

        // Pre-connected built-in YouTube Music engine (zero config required for any user)
        val nativeTracks = runCatching {
            nativeYtMusicClient.getFeed(
                mood = mood,
                languageCode = langCode,
                regionCode = regionCode,
                discoverMode = discoverMode,
                maxCount = maxCount
            )
        }
            .onFailure { Log.w(TAG, "Built-in YouTube Music feed failed", it) }
            .getOrDefault(emptyList())
        if (nativeTracks.isNotEmpty()) {
            val limited = nativeTracks.take(maxCount)
            if (settings.cacheHomeFeedData) {
                preferencesStore.saveCachedHomeFeed(cacheKey, limited)
            }
            return@withContext FeedResult(
                tracks = limited,
                isUsingLiveApi = true,
                statusMessage = bridgeWarning
            )
        }

        if (isYouTubeApiKeyConfigured) {
            try {
                val tracks = if (mood == MoodCategory.ALL && discoverMode != DiscoverContentMode.VIDEOS_ONLY) {
                    val res = apiService.getPopularMusicVideos(maxResults = maxCount.coerceAtMost(50), apiKey = apiKey)
                    res.items
                        .filter { it.status?.embeddable != false }
                        .mapIndexed { idx, item -> mapVideoItem(item, idx, mood.label) }
                } else {
                    searchYouTubeTracks(mood.query, mood.label)
                }
                val filtered = applyDiscoverFilter(tracks, discoverMode).take(maxCount)
                if (filtered.isNotEmpty()) {
                    if (settings.cacheHomeFeedData) {
                        preferencesStore.saveCachedHomeFeed(cacheKey, filtered)
                    }
                    return@withContext FeedResult(filtered, true, bridgeWarning)
                }
            } catch (e: Exception) {
                Log.w(TAG, "YouTube Data API v3 request failed; checking home cache / built-in catalog", e)
            }
        }

        if (settings.cacheHomeFeedData) {
            val cachedHome = preferencesStore.getCachedHomeFeed(cacheKey)
                .ifEmpty { preferencesStore.getCachedHomeFeed(null) }
            if (cachedHome.isNotEmpty()) {
                return@withContext FeedResult(
                    tracks = applyDiscoverFilter(cachedHome, discoverMode).take(maxCount),
                    isUsingLiveApi = false,
                    statusMessage = bridgeWarning ?: "Showing cached home screen content."
                )
            }
        }

        FeedResult(
            tracks = applyDiscoverFilter(filterBuiltInCatalog(mood), discoverMode).take(maxCount),
            isUsingLiveApi = false,
            statusMessage = bridgeWarning
                ?: "Offline or live catalog unreachable right now. Showing built-in offline-ready tracks."
        )
    }

    private fun applyDiscoverFilter(
        tracks: List<MediaTrack>,
        mode: DiscoverContentMode
    ): List<MediaTrack> = when (mode) {
        DiscoverContentMode.VIDEOS_ONLY -> tracks.filter { it.hasVideo }.ifEmpty { tracks }
        else -> tracks
    }

    suspend fun fetchCharts(): List<MediaTrack> = withContext(Dispatchers.IO) {
        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode
        val maxCount = settings.homeContentCount.coerceIn(10, 50)

        val bridge = preferencesStore.getBridgeSettingsSnapshot()
        if (bridge.enabled && bridge.baseUrl.isNotBlank() && bridgeClient.validateUrl(bridge.baseUrl) == null) {
            try {
                val bridgeCharts = bridgeClient.getCharts(bridge)
                if (bridgeCharts.isNotEmpty()) return@withContext bridgeCharts.take(maxCount)
            } catch (e: Exception) {
                Log.w(TAG, "Custom Python bridge charts failed; falling back", e)
            }
        }

        val nativeCharts = runCatching {
            nativeYtMusicClient.getCharts(
                languageCode = langCode,
                regionCode = regionCode,
                maxCount = maxCount
            )
        }
            .onFailure { Log.w(TAG, "Built-in YouTube Music charts failed", it) }
            .getOrDefault(emptyList())
        if (nativeCharts.isNotEmpty()) return@withContext nativeCharts.take(maxCount)

        if (!isYouTubeApiKeyConfigured) return@withContext builtInCatalog.shuffled().take(10)
        try {
            val res = apiService.getPopularMusicVideos(maxResults = maxCount.coerceAtMost(50), apiKey = apiKey)
            res.items
                .filter { it.status?.embeddable != false }
                .mapIndexed { idx, item -> mapVideoItem(item, idx, "Chart") }
                .ifEmpty { builtInCatalog }
        } catch (e: Exception) {
            Log.w(TAG, "Charts fetch failed", e)
            builtInCatalog
        }
    }

    suspend fun search(query: String, filter: String? = null): List<MediaTrack> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext builtInCatalog
        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode

        val bridge = preferencesStore.getBridgeSettingsSnapshot()
        if (bridge.enabled && bridge.baseUrl.isNotBlank() && bridgeClient.validateUrl(bridge.baseUrl) == null) {
            try {
                val bridgeResults = bridgeClient.search(bridge, trimmed, filter)
                if (bridgeResults.isNotEmpty()) return@withContext bridgeResults
            } catch (e: Exception) {
                Log.w(TAG, "Custom Python bridge search failed; falling back", e)
            }
        }

        val nativeResults = runCatching {
            nativeYtMusicClient.search(
                query = trimmed,
                filter = filter,
                languageCode = langCode,
                regionCode = regionCode
            )
        }
            .onFailure { Log.w(TAG, "Built-in YouTube Music search failed", it) }
            .getOrDefault(emptyList())
        if (nativeResults.isNotEmpty()) return@withContext nativeResults

        if (!isYouTubeApiKeyConfigured) {
            return@withContext builtInCatalog.filter {
                it.title.contains(trimmed, ignoreCase = true) ||
                    it.artist.contains(trimmed, ignoreCase = true) ||
                    it.category.contains(trimmed, ignoreCase = true)
            }.ifEmpty { builtInCatalog }
        }
        try {
            searchYouTubeTracks(trimmed, "Search")
        } catch (e: Exception) {
            Log.w(TAG, "YouTube search failed", e)
            builtInCatalog.filter {
                it.title.contains(trimmed, ignoreCase = true) ||
                    it.artist.contains(trimmed, ignoreCase = true)
            }
        }
    }

    suspend fun fetchSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode
        runCatching {
            nativeYtMusicClient.getSearchSuggestions(
                query = trimmed,
                languageCode = langCode,
                regionCode = regionCode
            )
        }.getOrDefault(emptyList())
    }

    suspend fun searchCategorized(
        query: String,
        userPlaylists: List<PlaylistDoc> = emptyList()
    ): CategorizedSearchResults = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext CategorizedSearchResults()

        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode

        val nativeCategorized = runCatching {
            nativeYtMusicClient.searchCategorized(
                query = trimmed,
                languageCode = langCode,
                regionCode = regionCode
            )
        }.getOrNull()

        val matchingUserPlaylists = userPlaylists
            .filter {
                it.name.contains(trimmed, ignoreCase = true) ||
                    it.description.contains(trimmed, ignoreCase = true)
            }
            .map { pl ->
                SearchPlaylistItem(
                    id = pl.id,
                    title = pl.name,
                    subtitle = "Your Playlist • ${pl.trackCount} tracks",
                    thumbnailUrl = pl.coverUrl,
                    isUserPlaylist = true
                )
            }

        if (nativeCategorized != null && nativeCategorized.songs.isNotEmpty()) {
            return@withContext nativeCategorized.copy(
                playlists = (matchingUserPlaylists + nativeCategorized.playlists).distinctBy { it.id }
            )
        }

        val fallbackSongs = search(trimmed, filter = null)
        val derivedArtists = fallbackSongs
            .mapNotNull { track ->
                val name = track.artist.split(",", "&").firstOrNull()?.trim().orEmpty()
                if (name.isBlank()) null
                else SearchArtistItem(
                    name = name,
                    thumbnailUrl = track.thumbnailUrl,
                    subtitle = "Artist",
                    topTrack = track
                )
            }
            .distinctBy { it.name.lowercase() }
            .take(8)

        CategorizedSearchResults(
            query = trimmed,
            topResult = fallbackSongs.firstOrNull(),
            songs = fallbackSongs,
            artists = derivedArtists,
            playlists = matchingUserPlaylists
        )
    }

    suspend fun fetchRelatedRecommendations(anchor: MediaTrack): HomeDynamicSections = withContext(Dispatchers.IO) {
        val primaryArtist = anchor.artist
            .split(",", "&")
            .firstOrNull()
            ?.removeSuffix(" - Topic")
            ?.trim()
            .orEmpty()

        val radioTracks = anchor.youtubeVideoId?.takeIf { it.isNotBlank() }?.let { vid ->
            fetchRadioQueue(vid)
        }.orEmpty().filter { it.id != anchor.id }

        val artistTracks = if (primaryArtist.isNotBlank()) {
            fetchArtistTracks(primaryArtist).filter { it.id != anchor.id }
        } else {
            emptyList()
        }

        val moreLike = (radioTracks.take(10) + artistTracks.take(4))
            .distinctBy { it.id }
            .ifEmpty {
                builtInCatalog.filter {
                    it.id != anchor.id && (it.category.equals(anchor.category, ignoreCase = true) || it.artist.contains(primaryArtist, true))
                }.ifEmpty { builtInCatalog.filter { it.id != anchor.id } }
            }

        val becauseArtist = artistTracks
            .distinctBy { it.id }
            .take(12)

        val radioMix = (radioTracks.drop(4) + radioTracks.take(4) + artistTracks.drop(3))
            .distinctBy { it.id }
            .filter { it.id != anchor.id }
            .take(15)
            .ifEmpty { moreLike }

        HomeDynamicSections(
            anchorTrack = anchor,
            moreLikeTrack = moreLike,
            artistName = primaryArtist.ifBlank { anchor.artist },
            becauseArtist = becauseArtist,
            radioMix = radioMix,
            isLoading = false
        )
    }

    suspend fun fetchRadioQueue(videoId: String): List<MediaTrack> = withContext(Dispatchers.IO) {
        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode
        val bridge = preferencesStore.getBridgeSettingsSnapshot()
        if (bridge.enabled && bridge.baseUrl.isNotBlank() && bridgeClient.validateUrl(bridge.baseUrl) == null) {
            val bridgeRadio = runCatching { bridgeClient.getRadio(bridge, videoId) }.getOrDefault(emptyList())
            if (bridgeRadio.isNotEmpty()) return@withContext bridgeRadio
        }
        return@withContext runCatching {
            nativeYtMusicClient.getRadio(videoId, languageCode = langCode, regionCode = regionCode)
        }.getOrDefault(emptyList())
    }

    suspend fun fetchArtistTracks(artistName: String): List<MediaTrack> = withContext(Dispatchers.IO) {
        val clean = artistName.trim()
        if (clean.isBlank()) return@withContext builtInCatalog
        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode
        val bridge = preferencesStore.getBridgeSettingsSnapshot()
        if (bridge.enabled && bridge.baseUrl.isNotBlank() && bridgeClient.validateUrl(bridge.baseUrl) == null) {
            val bridgeRes = runCatching { bridgeClient.search(bridge, clean, "songs") }.getOrDefault(emptyList())
            if (bridgeRes.isNotEmpty()) return@withContext bridgeRes
        }
        val nativeRes = runCatching {
            nativeYtMusicClient.getArtistTracks(clean, languageCode = langCode, regionCode = regionCode)
        }.getOrDefault(emptyList())
        if (nativeRes.isNotEmpty()) return@withContext nativeRes
        if (isYouTubeApiKeyConfigured) {
            val ytRes = runCatching { searchYouTubeTracks(clean, clean) }.getOrDefault(emptyList())
            if (ytRes.isNotEmpty()) return@withContext ytRes
        }
        builtInCatalog.filter {
            it.artist.contains(clean, ignoreCase = true) || it.title.contains(clean, ignoreCase = true)
        }.ifEmpty { builtInCatalog }
    }

    suspend fun fetchAlbumTracks(albumTitle: String, artistName: String): List<MediaTrack> = withContext(Dispatchers.IO) {
        val query = listOf(albumTitle.trim(), artistName.trim()).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return@withContext builtInCatalog
        val settings = preferencesStore.getAppSettingsSnapshot()
        val langCode = LanguageCatalog.resolveApiLanguageCode(settings.languageTag)
        val regionCode = settings.discoverRegionCode
        val bridge = preferencesStore.getBridgeSettingsSnapshot()
        if (bridge.enabled && bridge.baseUrl.isNotBlank() && bridgeClient.validateUrl(bridge.baseUrl) == null) {
            val bridgeRes = runCatching { bridgeClient.search(bridge, query, "songs") }.getOrDefault(emptyList())
            if (bridgeRes.isNotEmpty()) return@withContext bridgeRes
        }
        val nativeRes = runCatching {
            nativeYtMusicClient.getAlbumTracks(albumTitle, artistName, languageCode = langCode, regionCode = regionCode)
        }.getOrDefault(emptyList())
        if (nativeRes.isNotEmpty()) return@withContext nativeRes
        if (isYouTubeApiKeyConfigured) {
            val ytRes = runCatching { searchYouTubeTracks(query, albumTitle.ifBlank { "Album" }) }.getOrDefault(emptyList())
            if (ytRes.isNotEmpty()) return@withContext ytRes
        }
        builtInCatalog.filter {
            it.albumOrChannel.contains(albumTitle, ignoreCase = true) ||
                it.artist.contains(artistName, ignoreCase = true)
        }.ifEmpty { builtInCatalog }
    }

    suspend fun resolveDirectStreamsForOffline(
        track: MediaTrack,
        streamingQuality: StreamingQuality = StreamingQuality.HIGH,
        preferredFormat: DownloadFileFormat = DownloadFileFormat.M4A,
        forceRefresh: Boolean = false,
        excludeUrls: Set<String> = emptySet(),
        allowHlsStreamingFallback: Boolean = false
    ): YtMusicNativeClient.ResolvedDirectStreams? =
        withContext(Dispatchers.IO) {
            val isStaticNonCdnStream = track.hasDirectStream &&
                track.streamUrl.startsWith("http") &&
                !track.streamUrl.contains("youtube.com/watch", ignoreCase = true) &&
                !track.streamUrl.contains("googlevideo.com", ignoreCase = true) &&
                track.streamUrl !in excludeUrls

            if (!forceRefresh && isStaticNonCdnStream && track.youtubeVideoId.isNullOrBlank()) {
                return@withContext YtMusicNativeClient.ResolvedDirectStreams(
                    audioUrl = track.streamUrl,
                    videoUrl = track.videoUrl,
                    userAgent = "PulseStream/1.0 (Android Media3)",
                    durationMs = track.durationMs
                )
            }

            val videoId = track.youtubeVideoId?.trim().orEmpty()
            if (videoId.isBlank()) {
                return@withContext if (track.hasDirectStream &&
                    track.streamUrl.startsWith("http") &&
                    track.streamUrl !in excludeUrls
                ) {
                    YtMusicNativeClient.ResolvedDirectStreams(
                        audioUrl = track.streamUrl,
                        videoUrl = track.videoUrl,
                        userAgent = "PulseStream/1.0 (Android Media3)",
                        durationMs = track.durationMs
                    )
                } else {
                    null
                }
            }

            val bridge = preferencesStore.getBridgeSettingsSnapshot()
            if (bridge.enabled && bridge.baseUrl.isNotBlank() && bridgeClient.validateUrl(bridge.baseUrl) == null) {
                val bridgeStream = bridgeClient.getDirectStream(bridge, videoId)
                val bAudio = bridgeStream?.audioUrl?.trim()
                if (!bAudio.isNullOrBlank() && bAudio.startsWith("http") && bAudio !in excludeUrls) {
                    return@withContext YtMusicNativeClient.ResolvedDirectStreams(
                        audioUrl = bAudio,
                        videoUrl = bridgeStream.videoUrl?.trim()?.takeIf { it.startsWith("http") },
                        userAgent = bridgeStream.userAgent?.takeIf { it.isNotBlank() } ?: "PulseStream/1.0 (Android Media3)",
                        durationMs = bridgeStream.durationMs.takeIf { it > 0L } ?: track.durationMs
                    )
                }
            }

            nativeYtMusicClient.resolveDirectStreams(
                videoId = videoId,
                streamingQuality = streamingQuality,
                preferredFormat = preferredFormat,
                excludeUrls = excludeUrls,
                allowHlsStreamingFallback = allowHlsStreamingFallback
            ) ?: if (!forceRefresh && isStaticNonCdnStream) {
                YtMusicNativeClient.ResolvedDirectStreams(
                    audioUrl = track.streamUrl,
                    videoUrl = track.videoUrl,
                    userAgent = "PulseStream/1.0 (Android Media3)",
                    durationMs = track.durationMs
                )
            } else {
                null
            }
        }

    private suspend fun searchYouTubeTracks(query: String, category: String): List<MediaTrack> {
        var searchRes = apiService.searchMusic(query = query, videoCategoryId = "10", apiKey = apiKey)
        var ids = searchRes.items.mapNotNull { it.id?.videoId }.distinct()
        if (ids.isEmpty()) {
            searchRes = apiService.searchMusic(query = query, videoCategoryId = null, apiKey = apiKey)
            ids = searchRes.items.mapNotNull { it.id?.videoId }.distinct()
        }
        if (ids.isEmpty()) return emptyList()
        val details = apiService.getVideosByIds(ids = ids.joinToString(","), apiKey = apiKey)
        return details.items
            .filter { it.status?.embeddable != false }
            .mapIndexed { idx, item -> mapVideoItem(item, idx, category) }
    }

    private fun mapVideoItem(item: YouTubeVideoItem, index: Int, category: String): MediaTrack {
        val snippet = item.snippet
        val streamPair = playableMediaPool[abs(item.id.hashCode() + index) % playableMediaPool.size]
        return MediaTrack(
            id = "yt_${item.id}",
            title = snippet?.title?.ifBlank { "Music Track" } ?: "Music Track",
            artist = snippet?.channelTitle?.removeSuffix(" - Topic")?.ifBlank { "Artist" } ?: "Artist",
            albumOrChannel = snippet?.channelTitle ?: "",
            thumbnailUrl = snippet?.thumbnails?.bestUrl().orEmpty(),
            streamUrl = streamPair.audioUrl,
            videoUrl = streamPair.videoUrl,
            durationMs = YouTubeParsers.parseIsoDurationMs(item.contentDetails?.duration),
            hasVideo = true,
            viewCountText = YouTubeParsers.formatViewCount(item.statistics?.viewCount),
            category = category,
            description = snippet?.description?.take(400).orEmpty(),
            youtubeVideoId = item.id
        )
    }

    private fun filterBuiltInCatalog(mood: MoodCategory): List<MediaTrack> {
        if (mood == MoodCategory.ALL) return builtInCatalog
        val filtered = builtInCatalog.filter { it.category.equals(mood.label, ignoreCase = true) }
        return filtered.ifEmpty { builtInCatalog }
    }

    data class FeedResult(
        val tracks: List<MediaTrack>,
        val isUsingLiveApi: Boolean,
        val statusMessage: String?
    )

    private data class PlayableStreamPair(
        val audioUrl: String,
        val videoUrl: String
    )

    companion object {
        private const val TAG = "YouTubeRepository"

        // Open-licensed, ad-free HTTPS media streams so Media3 ExoPlayer & SimpleCache
        // genuinely stream, cache, and play both audio and HD video offline with zero ads.
        private val playableMediaPool = listOf(
            PlayableStreamPair(
                audioUrl = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3",
                videoUrl = "https://storage.googleapis.com/gtv-videos-bucket/sample/ForBiggerBlazes.mp4"
            ),
            PlayableStreamPair(
                audioUrl = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-2.mp3",
                videoUrl = "https://storage.googleapis.com/gtv-videos-bucket/sample/ForBiggerEscapes.mp4"
            ),
            PlayableStreamPair(
                audioUrl = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-3.mp3",
                videoUrl = "https://storage.googleapis.com/gtv-videos-bucket/sample/ForBiggerFun.mp4"
            ),
            PlayableStreamPair(
                audioUrl = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-4.mp3",
                videoUrl = "https://storage.googleapis.com/gtv-videos-bucket/sample/ForBiggerJoy.mp4"
            ),
            PlayableStreamPair(
                audioUrl = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-5.mp3",
                videoUrl = "https://storage.googleapis.com/gtv-videos-bucket/sample/ForBiggerMeltdowns.mp4"
            ),
            PlayableStreamPair(
                audioUrl = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-6.mp3",
                videoUrl = "https://storage.googleapis.com/gtv-videos-bucket/sample/WeAreGoingOnBullrun.mp4"
            )
        )

        val builtInCatalog: List<MediaTrack> = listOf(
            MediaTrack(
                id = "ps_neon_horizon",
                title = "Neon Horizon (Live Session)",
                artist = "Synthwave Collective",
                albumOrChannel = "Midnight Sessions",
                thumbnailUrl = "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=600&q=80",
                streamUrl = playableMediaPool[0].audioUrl,
                videoUrl = playableMediaPool[0].videoUrl,
                durationMs = 372_000L,
                hasVideo = true,
                viewCountText = "4.2M views",
                category = "Energize",
                description = "High-energy synthwave live performance recorded in studio quality with zero interruptions."
            ),
            MediaTrack(
                id = "ps_obsidian_rain",
                title = "Obsidian Rain",
                artist = "Mira Solis",
                albumOrChannel = "Nocturne EP",
                thumbnailUrl = "https://images.unsplash.com/photo-1470225620780-dba8ba36b745?w=600&q=80",
                streamUrl = playableMediaPool[1].audioUrl,
                videoUrl = playableMediaPool[1].videoUrl,
                durationMs = 425_000L,
                hasVideo = true,
                viewCountText = "1.8M views",
                category = "Relax",
                description = "Atmospheric downtempo electronics and warm analog Rhodes textures."
            ),
            MediaTrack(
                id = "ps_velocity_pulse",
                title = "Velocity Pulse",
                artist = "Kairo & The Grid",
                albumOrChannel = "Overdrive",
                thumbnailUrl = "https://images.unsplash.com/photo-1493225457124-a3eb161ffa5f?w=600&q=80",
                streamUrl = playableMediaPool[2].audioUrl,
                videoUrl = playableMediaPool[2].videoUrl,
                durationMs = 340_000L,
                hasVideo = true,
                viewCountText = "9.1M views",
                category = "Workout",
                description = "Driving 132 BPM electronic basslines engineered for peak cardio sessions."
            ),
            MediaTrack(
                id = "ps_deep_focus_drift",
                title = "Deep Focus Drift",
                artist = "Atelier Ambient",
                albumOrChannel = "Flow State",
                thumbnailUrl = "https://images.unsplash.com/photo-1514525253161-7a46d19cd819?w=600&q=80",
                streamUrl = playableMediaPool[3].audioUrl,
                videoUrl = playableMediaPool[3].videoUrl,
                durationMs = 304_000L,
                hasVideo = true,
                viewCountText = "2.4M views",
                category = "Focus",
                description = "Minimalist polyrhythmic pads designed for uninterrupted deep work."
            ),
            MediaTrack(
                id = "ps_subterranean_echo",
                title = "Subterranean Echo",
                artist = "Vespera",
                albumOrChannel = "City Transit",
                thumbnailUrl = "https://images.unsplash.com/photo-1459749411175-04bf5292ceea?w=600&q=80",
                streamUrl = playableMediaPool[4].audioUrl,
                videoUrl = playableMediaPool[4].videoUrl,
                durationMs = 353_000L,
                hasVideo = true,
                viewCountText = "3.7M views",
                category = "Commute",
                description = "Melodic indie-electronic grooves for late-evening metro rides."
            ),
            MediaTrack(
                id = "ps_crimson_rooftop",
                title = "Crimson Rooftop",
                artist = "DJ Nova & Sol",
                albumOrChannel = "After Hours",
                thumbnailUrl = "https://images.unsplash.com/photo-1501386761578-eac5c94b800a?w=600&q=80",
                streamUrl = playableMediaPool[5].audioUrl,
                videoUrl = playableMediaPool[5].videoUrl,
                durationMs = 290_000L,
                hasVideo = true,
                viewCountText = "6.5M views",
                category = "Party",
                description = "Nu-disco brass and crisp house percussion from the Rooftop Live Series."
            ),
            MediaTrack(
                id = "ps_solar_flare",
                title = "Solar Flare Anthem",
                artist = "Apex Theory",
                albumOrChannel = "Kinetic",
                thumbnailUrl = "https://images.unsplash.com/photo-1518609878373-06d740f60d8b?w=600&q=80",
                streamUrl = playableMediaPool[0].audioUrl,
                videoUrl = playableMediaPool[1].videoUrl,
                durationMs = 372_000L,
                hasVideo = true,
                viewCountText = "5.0M views",
                category = "Energize",
                description = "Festival-ready melodic progressive synth anthem."
            ),
            MediaTrack(
                id = "ps_velvet_acoustic",
                title = "Velvet Moon (Unplugged)",
                artist = "Elena Vance",
                albumOrChannel = "Acoustic Room",
                thumbnailUrl = "https://images.unsplash.com/photo-1511379938547-c1f69419868d?w=600&q=80",
                streamUrl = playableMediaPool[3].audioUrl,
                videoUrl = playableMediaPool[2].videoUrl,
                durationMs = 304_000L,
                hasVideo = true,
                viewCountText = "1.2M views",
                category = "Relax",
                description = "Intimate acoustic guitar and warm vocal harmonies."
            )
        )
    }
}
