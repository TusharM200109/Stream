package com.example.data.remote

import android.util.Log
import com.example.model.CategorizedSearchResults
import com.example.model.DiscoverContentMode
import com.example.model.DownloadFileFormat
import com.example.model.MediaTrack
import com.example.model.MoodCategory
import com.example.model.SearchArtistItem
import com.example.model.SearchPlaylistItem
import com.example.model.StreamingQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Built-in, zero-config Kotlin YouTube Music (ytmusicapi WEB_REMIX) client.
 * Pre-connects PulseStream to YouTube Music home feeds, charts, song/video search,
 * and Up Next radio queues for every user out of the box—without needing any
 * external PowerShell server, custom URL, or API key setup.
 */
class YtMusicNativeClient {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private val mirrorClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    var lastStreamResolutionError: String? = null
        private set

    suspend fun getFeed(
        mood: MoodCategory,
        languageCode: String = "en",
        regionCode: String = "IN",
        discoverMode: DiscoverContentMode = DiscoverContentMode.ALL,
        maxCount: Int = 28
    ): List<MediaTrack> = withContext(Dispatchers.IO) {
        val targetLimit = maxCount.coerceIn(10, 50)
        val collected = LinkedHashMap<String, MediaTrack>()

        if (mood == MoodCategory.ALL && discoverMode == DiscoverContentMode.CHARTS) {
            val charts = getCharts(languageCode = languageCode, regionCode = regionCode, maxCount = targetLimit)
            charts.forEach { t ->
                t.youtubeVideoId?.let { vid -> collected.putIfAbsent(vid, t) }
            }
            return@withContext collected.values.take(targetLimit)
        }

        if (mood == MoodCategory.ALL && discoverMode != DiscoverContentMode.VIDEOS_ONLY) {
            runCatching {
                val homeJson = postInnerTube(
                    endpoint = "browse",
                    payload = JSONObject().put("browseId", "FEmusic_home"),
                    languageCode = languageCode,
                    regionCode = regionCode
                )
                extractTracksRecursive(
                    node = homeJson,
                    defaultCategory = "Home",
                    maxLimit = maxOf(targetLimit + 8, 40),
                    out = collected
                )
            }.onFailure { err ->
                Log.w(TAG, "Built-in FEmusic_home browse failed: ${err.localizedMessage}")
            }

            if (collected.size < targetLimit) {
                runCatching {
                    val charts = getCharts(languageCode = languageCode, regionCode = regionCode, maxCount = targetLimit)
                    charts.forEach { collected.putIfAbsent(it.youtubeVideoId.orEmpty(), it) }
                }
            }
        }

        val searchFilter = when (discoverMode) {
            DiscoverContentMode.VIDEOS_ONLY -> "videos"
            DiscoverContentMode.MUSIC_ONLY -> "songs"
            else -> "songs"
        }

        if (mood != MoodCategory.ALL || discoverMode == DiscoverContentMode.VIDEOS_ONLY || collected.size < targetLimit) {
            val query = when {
                mood != MoodCategory.ALL -> mood.query
                discoverMode == DiscoverContentMode.VIDEOS_ONLY -> "official music video hits"
                else -> "top music hits"
            }
            val songResults = runCatching {
                searchInternal(
                    query = query,
                    filter = searchFilter,
                    defaultCategory = mood.label,
                    languageCode = languageCode,
                    regionCode = regionCode,
                    maxCount = targetLimit
                )
            }.getOrDefault(emptyList())
            songResults.forEach { t ->
                val vid = t.youtubeVideoId
                if (!vid.isNullOrBlank()) collected.putIfAbsent(vid, t)
            }
        }

        val values = if (discoverMode == DiscoverContentMode.VIDEOS_ONLY) {
            collected.values.filter { it.hasVideo }.ifEmpty { collected.values }
        } else {
            collected.values
        }
        values.take(targetLimit)
    }

    suspend fun getCharts(
        languageCode: String = "en",
        regionCode: String = "IN",
        maxCount: Int = 25
    ): List<MediaTrack> = withContext(Dispatchers.IO) {
        val targetLimit = maxCount.coerceIn(10, 50)
        val cleanRegion = regionCode.trim().uppercase().ifBlank { "IN" }
        val collected = LinkedHashMap<String, MediaTrack>()

        runCatching {
            val chartsJson = postInnerTube(
                endpoint = "browse",
                payload = JSONObject()
                    .put("browseId", "FEmusic_charts")
                    .put(
                        "formData",
                        JSONObject().put("selectedValues", JSONArray().put(cleanRegion))
                    ),
                languageCode = languageCode,
                regionCode = cleanRegion
            )
            extractTracksRecursive(
                node = chartsJson,
                defaultCategory = "Chart",
                maxLimit = maxOf(targetLimit + 8, 40),
                out = collected
            )
        }.onFailure { err ->
            Log.w(TAG, "Built-in FEmusic_charts browse failed: ${err.localizedMessage}")
        }

        if (collected.size < targetLimit) {
            val fallback = runCatching {
                searchInternal(
                    query = "top music charts $cleanRegion",
                    filter = "songs",
                    defaultCategory = "Chart",
                    languageCode = languageCode,
                    regionCode = cleanRegion,
                    maxCount = targetLimit
                )
            }.getOrDefault(emptyList())
            fallback.forEach { t ->
                val vid = t.youtubeVideoId
                if (!vid.isNullOrBlank()) collected.putIfAbsent(vid, t)
            }
        }

        collected.values.take(targetLimit)
    }

    internal fun parseInnerTubePayload(
        json: JSONObject,
        defaultCategory: String = "Search",
        forceHasVideo: Boolean = false
    ): List<MediaTrack> {
        val collected = LinkedHashMap<String, MediaTrack>()
        extractTracksRecursive(
            node = json,
            defaultCategory = defaultCategory,
            forceHasVideo = forceHasVideo,
            maxLimit = 55,
            out = collected
        )
        return collected.values.toList()
    }

    suspend fun search(
        query: String,
        filter: String?,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): List<MediaTrack> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        searchInternal(
            query = trimmed,
            filter = filter,
            defaultCategory = "Search",
            languageCode = languageCode,
            regionCode = regionCode
        )
    }

    suspend fun getArtistTracks(
        artistName: String,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): List<MediaTrack> = withContext(Dispatchers.IO) {
        val clean = artistName.trim()
        if (clean.isBlank()) return@withContext emptyList()
        val songs = searchInternal(
            query = clean,
            filter = "songs",
            defaultCategory = clean,
            languageCode = languageCode,
            regionCode = regionCode
        )
        val matching = songs.filter { it.artist.contains(clean, ignoreCase = true) }
        if (matching.size >= 4) matching else (matching + songs).distinctBy { it.id }
    }

    suspend fun getAlbumTracks(
        albumTitle: String,
        artistName: String,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): List<MediaTrack> = withContext(Dispatchers.IO) {
        val query = listOf(albumTitle.trim(), artistName.trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (query.isBlank()) return@withContext emptyList()
        searchInternal(
            query = query,
            filter = "songs",
            defaultCategory = albumTitle.ifBlank { "Album" },
            languageCode = languageCode,
            regionCode = regionCode
        )
    }

    suspend fun getRadio(
        videoId: String,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): List<MediaTrack> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return@withContext emptyList()

        val collected = LinkedHashMap<String, MediaTrack>()
        runCatching {
            val nextJson = postInnerTube(
                endpoint = "next",
                payload = JSONObject()
                    .put("videoId", cleanId)
                    .put("playlistId", "RDAMVM$cleanId")
                    .put("isAudioOnly", true),
                languageCode = languageCode,
                regionCode = regionCode
            )
            extractTracksRecursive(nextJson, defaultCategory = "Radio", out = collected)
        }.onFailure { err ->
            Log.w(TAG, "Built-in YTM radio failed for $cleanId: ${err.localizedMessage}")
        }

        collected.remove(cleanId)
        collected.values.take(20)
    }

    suspend fun getSearchSuggestions(
        query: String,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()
        val results = LinkedHashSet<String>()
        runCatching {
            val res = postInnerTube(
                endpoint = "music/get_search_suggestions",
                payload = JSONObject().put("input", clean),
                languageCode = languageCode,
                regionCode = regionCode
            )
            extractSearchSuggestionsRecursive(res, results)
        }.onFailure { err ->
            Log.d(TAG, "YTM search suggestions unavailable: ${err.localizedMessage}")
        }
        results.take(8)
    }

    suspend fun searchCategorized(
        query: String,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): CategorizedSearchResults = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext CategorizedSearchResults()

        val songsMap = LinkedHashMap<String, MediaTrack>()
        val artistsMap = LinkedHashMap<String, SearchArtistItem>()
        val playlistsMap = LinkedHashMap<String, SearchPlaylistItem>()
        var cardTopResult: MediaTrack? = null

        runCatching {
            val unfilteredJson = postInnerTube(
                endpoint = "search",
                payload = JSONObject().put("query", trimmed),
                languageCode = languageCode,
                regionCode = regionCode
            )
            cardTopResult = extractCardShelfTopTrack(unfilteredJson)
            extractTracksRecursive(
                node = unfilteredJson,
                defaultCategory = "Search",
                maxLimit = 30,
                out = songsMap
            )
            extractCategorizedEntitiesRecursive(
                node = unfilteredJson,
                artistsOut = artistsMap,
                playlistsOut = playlistsMap
            )
        }.onFailure { err ->
            Log.w(TAG, "Unfiltered categorized search failed: ${err.localizedMessage}")
        }

        // Also run song-filtered search so "Songs" category always has rich playable results
        if (songsMap.size < 8) {
            runCatching {
                val songList = searchInternal(
                    query = trimmed,
                    filter = "songs",
                    defaultCategory = "Search",
                    languageCode = languageCode,
                    regionCode = regionCode,
                    maxCount = 20
                )
                songList.forEach { t ->
                    t.youtubeVideoId?.let { vid -> songsMap.putIfAbsent(vid, t) }
                }
            }
        }

        val songs = songsMap.values.toList()
        val finalTop = cardTopResult ?: songs.firstOrNull()
        cardTopResult?.youtubeVideoId?.let { vid ->
            if (!songsMap.containsKey(vid)) {
                // Keep card top result accessible in song list too
                songsMap[vid] = cardTopResult!!
            }
        }

        // Derive artist entries from song results if InnerTube didn't surface explicit artist shelf
        if (artistsMap.size < 3) {
            songs.forEach { track ->
                val primaryArtist = track.artist.split(",", "&").firstOrNull()?.trim().orEmpty()
                if (primaryArtist.isNotBlank() &&
                    !primaryArtist.equals("YouTube Music", ignoreCase = true) &&
                    !artistsMap.containsKey(primaryArtist.lowercase())
                ) {
                    artistsMap[primaryArtist.lowercase()] = SearchArtistItem(
                        name = primaryArtist,
                        thumbnailUrl = track.thumbnailUrl,
                        subtitle = "Artist • ${track.title}",
                        topTrack = track
                    )
                }
            }
        }

        CategorizedSearchResults(
            query = trimmed,
            topResult = finalTop,
            songs = songsMap.values.toList(),
            artists = artistsMap.values.take(10),
            playlists = playlistsMap.values.take(10)
        )
    }

    suspend fun getTrackLyrics(
        videoId: String,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): String? = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return@withContext null

        val nextJson = runCatching {
            postInnerTube(
                endpoint = "next",
                payload = JSONObject()
                    .put("videoId", cleanId)
                    .put("isAudioOnly", true),
                languageCode = languageCode,
                regionCode = regionCode
            )
        }.getOrNull() ?: return@withContext null

        val lyricsBrowseId = findLyricsBrowseId(nextJson) ?: return@withContext null
        val browseJson = runCatching {
            postInnerTube(
                endpoint = "browse",
                payload = JSONObject().put("browseId", lyricsBrowseId),
                languageCode = languageCode,
                regionCode = regionCode
            )
        }.getOrNull() ?: return@withContext null

        extractDescriptionShelfText(browseJson)?.takeIf { it.isNotBlank() }
    }

    private fun searchInternal(
        query: String,
        filter: String?,
        defaultCategory: String,
        languageCode: String = "en",
        regionCode: String = "IN",
        maxCount: Int = 25
    ): List<MediaTrack> {
        val limit = maxCount.coerceIn(10, 50)
        val collected = LinkedHashMap<String, MediaTrack>()
        val params = when (filter) {
            "songs" -> SEARCH_PARAMS_SONGS
            "videos" -> SEARCH_PARAMS_VIDEOS
            else -> null
        }

        runCatching {
            val body = JSONObject().put("query", query)
            if (params != null) body.put("params", params)
            val res = postInnerTube("search", body, languageCode = languageCode, regionCode = regionCode)
            extractTracksRecursive(
                node = res,
                defaultCategory = defaultCategory,
                forceHasVideo = (filter == "videos"),
                maxLimit = maxOf(limit + 8, 40),
                out = collected
            )
        }.onFailure { err ->
            Log.w(TAG, "Built-in YTM search failed ($filter): ${err.localizedMessage}")
        }

        // Fallback to unfiltered search if strict filter returned nothing
        if (collected.isEmpty() && params != null) {
            runCatching {
                val res = postInnerTube(
                    endpoint = "search",
                    payload = JSONObject().put("query", query),
                    languageCode = languageCode,
                    regionCode = regionCode
                )
                extractTracksRecursive(
                    node = res,
                    defaultCategory = defaultCategory,
                    forceHasVideo = (filter == "videos"),
                    maxLimit = maxOf(limit + 8, 40),
                    out = collected
                )
            }
        }

        return collected.values.take(limit)
    }

    private fun postInnerTube(
        endpoint: String,
        payload: JSONObject,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): JSONObject {
        val hl = languageCode.trim().ifBlank { "en" }
        val gl = regionCode.trim().uppercase().ifBlank { "IN" }
        val bodyJson = JSONObject(payload.toString())
        bodyJson.put(
            "context",
            JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "WEB_REMIX")
                    .put("clientVersion", "1.20241127.01.00")
                    .put("hl", hl)
                    .put("gl", gl)
            ).put("user", JSONObject())
        )

        val request = Request.Builder()
            .url("$INNERTUBE_BASE_URL$endpoint?prettyPrint=false")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", DESKTOP_CHROME_UA)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("X-Origin", "https://music.youtube.com")
            .header("Accept-Language", "$hl-$gl,$hl;q=0.9,en;q=0.8")
            .build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful || raw.isBlank()) {
                throw IllegalStateException("YouTube Music HTTP ${response.code}")
            }
            val parsed = JSONObject(raw)
            val visitor = parsed.optJSONObject("responseContext")
                ?.optString("visitorData")
                ?.trim()
                .orEmpty()
            if (visitor.isNotBlank()) {
                cachedVisitorData = visitor
            }
            return parsed
        }
    }

    private fun extractTracksRecursive(
        node: Any?,
        defaultCategory: String,
        forceHasVideo: Boolean = false,
        maxLimit: Int = 55,
        out: LinkedHashMap<String, MediaTrack>
    ) {
        if (out.size >= maxLimit) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { renderer ->
                    parseResponsiveItem(renderer, defaultCategory, forceHasVideo)?.let { track ->
                        track.youtubeVideoId?.let { vid -> out.putIfAbsent(vid, track) }
                    }
                }
                node.optJSONObject("musicTwoRowItemRenderer")?.let { renderer ->
                    parseTwoRowItem(renderer, defaultCategory, forceHasVideo)?.let { track ->
                        track.youtubeVideoId?.let { vid -> out.putIfAbsent(vid, track) }
                    }
                }
                node.optJSONObject("playlistPanelVideoRenderer")?.let { renderer ->
                    parsePlaylistPanelItem(renderer, defaultCategory)?.let { track ->
                        track.youtubeVideoId?.let { vid -> out.putIfAbsent(vid, track) }
                    }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key == "musicResponsiveListItemRenderer" ||
                        key == "musicTwoRowItemRenderer" ||
                        key == "playlistPanelVideoRenderer"
                    ) {
                        continue
                    }
                    extractTracksRecursive(node.opt(key), defaultCategory, forceHasVideo, maxLimit, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractTracksRecursive(node.opt(i), defaultCategory, forceHasVideo, maxLimit, out)
                }
            }
        }
    }

    private fun parseResponsiveItem(
        renderer: JSONObject,
        defaultCategory: String,
        forceHasVideo: Boolean
    ): MediaTrack? {
        val watchEndpoint = renderer
            .optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")
            ?.optJSONObject("watchEndpoint")

        val videoId = renderer.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            .ifBlank { watchEndpoint?.optString("videoId").orEmpty() }
            .ifBlank { findFirstVideoIdInFlexColumns(renderer) }
            .trim()
        if (videoId.isBlank()) return null

        val flexColumns = renderer.optJSONArray("flexColumns") ?: return null
        val title = flexColumns.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.let(::runsToString)
            .orEmpty()
            .trim()
        if (title.isBlank()) return null

        val secondaryRuns = collectFlexColumnRuns(flexColumns, startIndex = 1)
        val parsedMeta = parseMetadataRuns(secondaryRuns)
        val thumb = pickBestThumbnail(
            renderer.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        )

        val videoType = watchEndpoint
            ?.optJSONObject("watchEndpointMusicSupportedConfigs")
            ?.optJSONObject("watchEndpointMusicConfig")
            ?.optString("musicVideoType")
            .orEmpty()

        return MediaTrack(
            id = "yt_$videoId",
            title = title,
            artist = parsedMeta.artist.ifBlank { "YouTube Music" },
            albumOrChannel = parsedMeta.album,
            thumbnailUrl = thumb,
            streamUrl = "https://www.youtube.com/watch?v=$videoId",
            videoUrl = null,
            durationMs = parsedMeta.durationMs,
            hasVideo = forceHasVideo ||
                videoType.contains("OMV", ignoreCase = true) ||
                videoType.contains("UGC", ignoreCase = true) ||
                parsedMeta.hasVideoHint ||
                true,
            viewCountText = parsedMeta.views,
            category = defaultCategory,
            description = "Streaming live via built-in YouTube Music engine.",
            youtubeVideoId = videoId,
            hasDirectStream = false
        )
    }

    private fun parseTwoRowItem(
        renderer: JSONObject,
        defaultCategory: String,
        forceHasVideo: Boolean
    ): MediaTrack? {
        val watchEndpoint = renderer
            .optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?: renderer.optJSONObject("thumbnailOverlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")

        val videoId = watchEndpoint?.optString("videoId").orEmpty().trim()
        if (videoId.isBlank()) return null

        val title = runsToString(renderer.optJSONObject("title")).trim()
        if (title.isBlank()) return null

        val subtitleRuns = renderer.optJSONObject("subtitle")?.optJSONArray("runs") ?: JSONArray()
        val parsedMeta = parseMetadataRuns(listOf(subtitleRuns))
        val thumb = pickBestThumbnail(
            renderer.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        )

        return MediaTrack(
            id = "yt_$videoId",
            title = title,
            artist = parsedMeta.artist.ifBlank { "YouTube Music" },
            albumOrChannel = parsedMeta.album,
            thumbnailUrl = thumb,
            streamUrl = "https://www.youtube.com/watch?v=$videoId",
            videoUrl = null,
            durationMs = parsedMeta.durationMs,
            hasVideo = forceHasVideo || true,
            viewCountText = parsedMeta.views,
            category = defaultCategory,
            description = "Streaming live via built-in YouTube Music engine.",
            youtubeVideoId = videoId,
            hasDirectStream = false
        )
    }

    private fun parsePlaylistPanelItem(
        renderer: JSONObject,
        defaultCategory: String
    ): MediaTrack? {
        val videoId = renderer.optString("videoId").trim()
        if (videoId.isBlank()) return null

        val title = runsToString(renderer.optJSONObject("title")).trim()
        if (title.isBlank()) return null

        val bylineRuns = renderer.optJSONObject("longBylineText")?.optJSONArray("runs")
            ?: renderer.optJSONObject("shortBylineText")?.optJSONArray("runs")
            ?: JSONArray()
        val parsedMeta = parseMetadataRuns(listOf(bylineRuns))
        val lengthText = runsToString(renderer.optJSONObject("lengthText")).trim()
        val durationMs = parseDurationLabel(lengthText) ?: parsedMeta.durationMs
        val thumb = pickBestThumbnail(
            renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        )

        return MediaTrack(
            id = "yt_$videoId",
            title = title,
            artist = parsedMeta.artist.ifBlank { "YouTube Music" },
            albumOrChannel = parsedMeta.album,
            thumbnailUrl = thumb,
            streamUrl = "https://www.youtube.com/watch?v=$videoId",
            videoUrl = null,
            durationMs = durationMs,
            hasVideo = true,
            viewCountText = parsedMeta.views,
            category = defaultCategory,
            description = "Up Next Radio track via built-in YouTube Music engine.",
            youtubeVideoId = videoId,
            hasDirectStream = false
        )
    }

    private fun findFirstVideoIdInFlexColumns(renderer: JSONObject): String {
        val flex = renderer.optJSONArray("flexColumns") ?: return ""
        for (i in 0 until flex.length()) {
            val runs = flex.optJSONObject(i)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs") ?: continue
            for (r in 0 until runs.length()) {
                val vid = runs.optJSONObject(r)
                    ?.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("watchEndpoint")
                    ?.optString("videoId")
                    .orEmpty()
                if (vid.isNotBlank()) return vid
            }
        }
        return ""
    }

    private fun collectFlexColumnRuns(flexColumns: JSONArray, startIndex: Int): List<JSONArray> {
        val out = mutableListOf<JSONArray>()
        for (i in startIndex until flexColumns.length()) {
            val runs = flexColumns.optJSONObject(i)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs")
            if (runs != null) out += runs
        }
        return out
    }

    private data class ParsedMeta(
        val artist: String,
        val album: String,
        val durationMs: Long,
        val views: String,
        val hasVideoHint: Boolean
    )

    private fun parseMetadataRuns(runArrays: List<JSONArray>): ParsedMeta {
        val artists = mutableListOf<String>()
        var album = ""
        var durationMs = 0L
        var views = ""
        var hasVideoHint = false
        val fallbackNames = mutableListOf<String>()

        for (runs in runArrays) {
            for (i in 0 until runs.length()) {
                val runObj = runs.optJSONObject(i) ?: continue
                val text = runObj.optString("text").trim()
                if (text.isBlank() || text == "•" || text == "&" || text == ",") continue

                val lower = text.lowercase()
                if (lower == "song" || lower == "ep" || lower == "single" || lower == "album") continue
                if (lower == "video") {
                    hasVideoHint = true
                    continue
                }

                val parsedDur = parseDurationLabel(text)
                if (parsedDur != null) {
                    durationMs = parsedDur
                    continue
                }

                if (lower.contains("view") || lower.contains("play")) {
                    views = text
                    continue
                }

                val pageType = runObj.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("browseEndpoint")
                    ?.optJSONObject("browseEndpointContextSupportedConfigs")
                    ?.optJSONObject("browseEndpointContextMusicConfig")
                    ?.optString("pageType")
                    .orEmpty()

                when (pageType) {
                    "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL" -> artists += text
                    "MUSIC_PAGE_TYPE_ALBUM" -> if (album.isBlank()) album = text
                    else -> if (!text.all { it.isDigit() }) fallbackNames += text
                }
            }
        }

        val finalArtist = if (artists.isNotEmpty()) {
            artists.distinct().joinToString(", ")
        } else {
            fallbackNames.firstOrNull().orEmpty()
        }
        if (album.isBlank() && artists.isEmpty() && fallbackNames.size > 1) {
            album = fallbackNames[1]
        }

        return ParsedMeta(
            artist = finalArtist,
            album = album,
            durationMs = if (durationMs > 0L) durationMs else 210_000L,
            views = views,
            hasVideoHint = hasVideoHint
        )
    }

    private fun runsToString(textObj: JSONObject?): String {
        val runs = textObj?.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString()
    }

    private fun parseDurationLabel(text: String): Long? {
        if (!DURATION_REGEX.matches(text)) return null
        val parts = text.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]) * 1000L
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
            else -> null
        }
    }

    private fun pickBestThumbnail(thumbnails: JSONArray?): String {
        if (thumbnails == null || thumbnails.length() == 0) return ""
        var best = ""
        for (i in thumbnails.length() - 1 downTo 0) {
            val url = thumbnails.optJSONObject(i)?.optString("url").orEmpty().trim()
            if (url.isNotBlank()) {
                best = if (url.startsWith("//")) "https:$url" else url
                break
            }
        }
        return best.replace("=w60-h60-", "=w544-h544-")
            .replace("=w120-h120-", "=w544-h544-")
    }

    private fun extractSearchSuggestionsRecursive(node: Any?, out: LinkedHashSet<String>) {
        if (out.size >= 10) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("searchSuggestionRenderer")?.let { renderer ->
                    val text = runsToString(renderer.optJSONObject("suggestion")).trim()
                    if (text.isNotBlank()) out.add(text)
                }
                node.optJSONObject("historySuggestionRenderer")?.let { renderer ->
                    val text = runsToString(renderer.optJSONObject("suggestion")).trim()
                    if (text.isNotBlank()) out.add(text)
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractSearchSuggestionsRecursive(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractSearchSuggestionsRecursive(node.opt(i), out)
                }
            }
        }
    }

    private fun extractCardShelfTopTrack(node: Any?): MediaTrack? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicCardShelfRenderer")?.let { card ->
                    val onTap = card.optJSONObject("onTap")
                        ?.optJSONObject("watchEndpoint")
                        ?: card.optJSONObject("thumbnailOverlay")
                            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                            ?.optJSONObject("content")
                            ?.optJSONObject("musicPlayButtonRenderer")
                            ?.optJSONObject("playNavigationEndpoint")
                            ?.optJSONObject("watchEndpoint")
                    val vid = onTap?.optString("videoId").orEmpty().trim()
                    if (vid.isNotBlank()) {
                        val title = runsToString(card.optJSONObject("title")).trim()
                        val subRuns = card.optJSONObject("subtitle")?.optJSONArray("runs") ?: JSONArray()
                        val meta = parseMetadataRuns(listOf(subRuns))
                        val thumb = pickBestThumbnail(
                            card.optJSONObject("thumbnail")
                                ?.optJSONObject("musicThumbnailRenderer")
                                ?.optJSONObject("thumbnail")
                                ?.optJSONArray("thumbnails")
                        )
                        if (title.isNotBlank()) {
                            return MediaTrack(
                                id = "yt_$vid",
                                title = title,
                                artist = meta.artist.ifBlank { "YouTube Music" },
                                albumOrChannel = meta.album,
                                thumbnailUrl = thumb,
                                streamUrl = "https://www.youtube.com/watch?v=$vid",
                                videoUrl = null,
                                durationMs = meta.durationMs,
                                hasVideo = true,
                                viewCountText = meta.views,
                                category = "Top Result",
                                description = "Top result from YouTube Music.",
                                youtubeVideoId = vid,
                                hasDirectStream = false
                            )
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = extractCardShelfTopTrack(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = extractCardShelfTopTrack(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun extractCategorizedEntitiesRecursive(
        node: Any?,
        artistsOut: LinkedHashMap<String, SearchArtistItem>,
        playlistsOut: LinkedHashMap<String, SearchPlaylistItem>
    ) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { renderer ->
                    val nav = renderer.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                    val browseId = nav?.optString("browseId").orEmpty()
                    val pageType = nav
                        ?.optJSONObject("browseEndpointContextSupportedConfigs")
                        ?.optJSONObject("browseEndpointContextMusicConfig")
                        ?.optString("pageType")
                        .orEmpty()
                    val flex = renderer.optJSONArray("flexColumns")
                    val title = flex?.optJSONObject(0)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                        ?.let(::runsToString)
                        .orEmpty()
                        .trim()
                    val subtitle = flex?.optJSONObject(1)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                        ?.let(::runsToString)
                        .orEmpty()
                        .trim()
                    val thumb = pickBestThumbnail(
                        renderer.optJSONObject("thumbnail")
                            ?.optJSONObject("musicThumbnailRenderer")
                            ?.optJSONObject("thumbnail")
                            ?.optJSONArray("thumbnails")
                    )

                    if (title.isNotBlank()) {
                        when (pageType) {
                            "MUSIC_PAGE_TYPE_ARTIST" -> {
                                artistsOut.putIfAbsent(
                                    title.lowercase(),
                                    SearchArtistItem(
                                        name = title,
                                        thumbnailUrl = thumb,
                                        subtitle = subtitle.ifBlank { "Artist" }
                                    )
                                )
                            }
                            "MUSIC_PAGE_TYPE_PLAYLIST", "MUSIC_PAGE_TYPE_ALBUM" -> {
                                val id = browseId.ifBlank { "pl_${title.hashCode()}" }
                                playlistsOut.putIfAbsent(
                                    id,
                                    SearchPlaylistItem(
                                        id = id,
                                        title = title,
                                        subtitle = subtitle.ifBlank { "Playlist" },
                                        thumbnailUrl = thumb,
                                        isUserPlaylist = false
                                    )
                                )
                            }
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractCategorizedEntitiesRecursive(node.opt(keys.next()), artistsOut, playlistsOut)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractCategorizedEntitiesRecursive(node.opt(i), artistsOut, playlistsOut)
                }
            }
        }
    }

    private fun findLyricsBrowseId(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("tabRenderer")?.let { tab ->
                    val title = tab.optString("title")
                    val browseId = tab.optJSONObject("endpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId")
                        .orEmpty()
                    if ((title.equals("Lyrics", ignoreCase = true) || browseId.startsWith("MPLY")) &&
                        browseId.isNotBlank()
                    ) {
                        return browseId
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findLyricsBrowseId(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findLyricsBrowseId(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun extractDescriptionShelfText(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicDescriptionShelfRenderer")?.let { shelf ->
                    val desc = runsToString(shelf.optJSONObject("description")).trim()
                    if (desc.isNotBlank()) return desc
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = extractDescriptionShelfText(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = extractDescriptionShelfText(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    data class ResolvedDirectStreams(
        val audioUrl: String,
        val videoUrl: String?,
        val userAgent: String,
        val durationMs: Long
    )

    private data class PlayerClientProfile(
        val clientName: String,
        val clientVersion: String,
        val userAgent: String,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val osName: String? = null,
        val osVersion: String? = null,
        val androidSdkVersion: Int? = null,
        val clientIdHeader: String,
        val clientScreen: String? = null,
        val thirdPartyEmbedUrl: String? = null,
        val attachWebVisitorData: Boolean = false,
        val playerEndpointUrl: String = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    )

    suspend fun resolveDirectStreams(
        videoId: String,
        streamingQuality: StreamingQuality = StreamingQuality.HIGH,
        preferredFormat: DownloadFileFormat = DownloadFileFormat.M4A,
        excludeUrls: Set<String> = emptySet(),
        allowHlsStreamingFallback: Boolean = false
    ): ResolvedDirectStreams? = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) {
            lastStreamResolutionError = "Missing YouTube video ID for track"
            return@withContext null
        }

        lastStreamResolutionError = null
        val diagnostics = mutableListOf<String>()
        val visitorData = runCatching { ensureVisitorData() }.getOrNull()
        var hlsFallbackCandidate: ResolvedDirectStreams? = null

        // 1. Direct InnerTube player clients with ranked progressive audio first (HLS held as last-resort fallback)
        for (profile in PLAYER_CLIENT_PROFILES) {
            val candidates = runCatching {
                val playerJson = postInnerTubePlayer(
                    videoId = cleanId,
                    profile = profile,
                    visitorData = if (profile.attachWebVisitorData) visitorData else null
                )
                val status = playerJson.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                if (status.isNotBlank() && status != "OK" && status != "CONTENT_CHECK_REQUIRED") {
                    val reason = playerJson.optJSONObject("playabilityStatus")?.optString("reason").orEmpty()
                    val msg = "${profile.clientName}: $status${if (reason.isNotBlank()) " ($reason)" else ""}"
                    diagnostics += msg
                    Log.w(TAG, "Player $msg for $cleanId")
                }
                parseStreamingDataCandidates(
                    playerJson = playerJson,
                    userAgent = profile.userAgent,
                    streamingQuality = streamingQuality,
                    preferredFormat = preferredFormat,
                    allowHlsFallback = allowHlsStreamingFallback
                )
            }.onFailure { err ->
                val msg = "${profile.clientName}: ${err.message ?: err::class.java.simpleName}"
                diagnostics += msg
                Log.w(TAG, "Player client ${profile.clientName} failed for $cleanId: $msg")
            }.getOrDefault(emptyList())

            for (candidate in candidates.filterNot { it.audioUrl in excludeUrls }.take(4)) {
                val isHls = candidate.audioUrl.contains(".m3u8", ignoreCase = true)
                if (probeStreamReachable(candidate.audioUrl, candidate.userAgent, allowHls = allowHlsStreamingFallback)) {
                    if (!isHls) {
                        lastStreamResolutionError = null
                        return@withContext candidate
                    } else if (hlsFallbackCandidate == null) {
                        hlsFallbackCandidate = candidate
                    }
                } else {
                    diagnostics += "${profile.clientName}: stream URL unreachable/blocked"
                }
            }
        }

        // 2. YouTube watch page ytInitialPlayerResponse fallback
        val watchCandidates = runCatching {
            resolveFromYouTubeWatchHtml(cleanId, streamingQuality, preferredFormat, allowHlsStreamingFallback)
        }.onFailure { err ->
            diagnostics += "WatchPage: ${err.message ?: err::class.java.simpleName}"
        }.getOrDefault(emptyList())
        for (candidate in watchCandidates.filterNot { it.audioUrl in excludeUrls }.take(3)) {
            val isHls = candidate.audioUrl.contains(".m3u8", ignoreCase = true)
            if (probeStreamReachable(candidate.audioUrl, candidate.userAgent, allowHls = allowHlsStreamingFallback)) {
                if (!isHls) {
                    lastStreamResolutionError = null
                    return@withContext candidate
                } else if (hlsFallbackCandidate == null) {
                    hlsFallbackCandidate = candidate
                }
            }
        }

        // 3. Piped public extractor fallback (handles ciphered / IP-challenged tracks)
        resolveFromPiped(cleanId, streamingQuality, preferredFormat, excludeUrls, allowHlsStreamingFallback)?.let { cand ->
            if (!cand.audioUrl.contains(".m3u8", ignoreCase = true)) {
                lastStreamResolutionError = null
                return@withContext cand
            } else if (hlsFallbackCandidate == null) {
                hlsFallbackCandidate = cand
            }
        }

        // 4. Invidious public extractor fallback
        resolveFromInvidious(cleanId, streamingQuality, preferredFormat, excludeUrls)?.let {
            lastStreamResolutionError = null
            return@withContext it
        }

        if (allowHlsStreamingFallback && hlsFallbackCandidate != null) {
            lastStreamResolutionError = null
            hlsFallbackCandidate
        } else {
            val summary = diagnostics
                .distinct()
                .take(2)
                .joinToString("; ")
                .ifBlank {
                    if (!allowHlsStreamingFallback && hlsFallbackCandidate != null) {
                        "Only HLS (.m3u8) stream returned; no direct downloadable file URL"
                    } else {
                        "All InnerTube/Piped/Invidious extractors returned no playable audio stream"
                    }
                }
            lastStreamResolutionError = summary
            null
        }
    }

    private fun ensureVisitorData(): String? {
        cachedVisitorData?.takeIf { it.isNotBlank() }?.let { return it }
        runCatching {
            val body = JSONObject().put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "WEB_REMIX")
                        .put("clientVersion", "1.20241127.01.00")
                        .put("hl", "en")
                        .put("gl", "IN")
                )
            )
            val req = Request.Builder()
                .url("${INNERTUBE_BASE_URL}visitor_id?prettyPrint=false")
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", DESKTOP_CHROME_UA)
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .build()
            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (res.isSuccessful && raw.isNotBlank()) {
                    val json = JSONObject(raw)
                    val visitor = json.optJSONObject("responseContext")
                        ?.optString("visitorData")
                        ?.trim()
                        .orEmpty()
                        .ifBlank { json.optString("visitorData").trim() }
                    if (visitor.isNotBlank()) {
                        cachedVisitorData = visitor
                        return visitor
                    }
                }
            }
        }
        return cachedVisitorData
    }

    internal fun parseStreamingData(
        playerJson: JSONObject,
        userAgent: String = DESKTOP_CHROME_UA,
        streamingQuality: StreamingQuality = StreamingQuality.HIGH,
        preferredFormat: DownloadFileFormat = DownloadFileFormat.M4A
    ): ResolvedDirectStreams? = parseStreamingDataCandidates(
        playerJson = playerJson,
        userAgent = userAgent,
        streamingQuality = streamingQuality,
        preferredFormat = preferredFormat
    ).firstOrNull()

    private data class ScoredAudioCandidate(
        val url: String,
        val score: Int
    )

    internal fun parseStreamingDataCandidates(
        playerJson: JSONObject,
        userAgent: String = DESKTOP_CHROME_UA,
        streamingQuality: StreamingQuality = StreamingQuality.HIGH,
        preferredFormat: DownloadFileFormat = DownloadFileFormat.M4A,
        allowHlsFallback: Boolean = false
    ): List<ResolvedDirectStreams> {
        val status = playerJson.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (status.isNotBlank() && status != "OK" && status != "CONTENT_CHECK_REQUIRED") {
            return emptyList()
        }

        val streamingData = playerJson.optJSONObject("streamingData") ?: return emptyList()
        val adaptiveFormats = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()
        val muxedFormats = streamingData.optJSONArray("formats") ?: JSONArray()

        val scoredAudio = mutableListOf<ScoredAudioCandidate>()
        var bestDurationMs = 0L

        for (i in 0 until adaptiveFormats.length()) {
            val fmt = adaptiveFormats.optJSONObject(i) ?: continue
            val url = fmt.optString("url").trim()
            if (!url.startsWith("http")) continue
            val isHls = url.contains(".m3u8", ignoreCase = true)
            if (isHls && !allowHlsFallback) continue
            val mime = fmt.optString("mimeType").lowercase()
            if (!mime.startsWith("audio/")) continue

            val bitrate = fmt.optInt("bitrate", 0)
            val isDefaultTrack = fmt.optJSONObject("audioTrack")?.optBoolean("audioIsDefault", true) != false
            val approxDur = fmt.optString("approxDurationMs").toLongOrNull() ?: 0L
            if (approxDur > bestDurationMs) bestDurationMs = approxDur

            val score = if (isHls) {
                25
            } else {
                scoreAudioCandidate(
                    mime = mime,
                    bitrate = bitrate,
                    isDefaultTrack = isDefaultTrack,
                    streamingQuality = streamingQuality,
                    preferredFormat = preferredFormat
                )
            }
            scoredAudio += ScoredAudioCandidate(url = url, score = score)
        }

        for (i in 0 until muxedFormats.length()) {
            val fmt = muxedFormats.optJSONObject(i) ?: continue
            val url = fmt.optString("url").trim()
            if (!url.startsWith("http")) continue
            val isHls = url.contains(".m3u8", ignoreCase = true)
            if (isHls && !allowHlsFallback) continue
            val bitrate = fmt.optInt("bitrate", 96_000)
            scoredAudio += ScoredAudioCandidate(
                url = url,
                score = if (isHls) 20 else 100 + (bitrate / 1000).coerceAtMost(200)
            )
        }

        if (allowHlsFallback) {
            val hlsManifest = streamingData.optString("hlsManifestUrl").trim()
            if (hlsManifest.startsWith("http")) {
                scoredAudio += ScoredAudioCandidate(url = hlsManifest, score = 15)
            }
        }

        if (scoredAudio.isEmpty()) return emptyList()

        var bestVideoUrl: String? = null
        var bestVideoHeight = if (streamingQuality == StreamingQuality.LOW) Int.MAX_VALUE else -1
        for (i in 0 until muxedFormats.length()) {
            val fmt = muxedFormats.optJSONObject(i) ?: continue
            val url = fmt.optString("url").trim()
            if (!url.startsWith("http") || url.contains(".m3u8", ignoreCase = true)) continue
            val mime = fmt.optString("mimeType").lowercase()
            if (!mime.startsWith("video/mp4")) continue
            val height = fmt.optInt("height", 360)
            if (streamingQuality == StreamingQuality.LOW) {
                if (height in 144..360 && height < bestVideoHeight) {
                    bestVideoHeight = height
                    bestVideoUrl = url
                } else if (bestVideoUrl == null) {
                    bestVideoUrl = url
                }
            } else {
                if (height in 1..720 && height > bestVideoHeight) {
                    bestVideoHeight = height
                    bestVideoUrl = url
                } else if (bestVideoUrl == null) {
                    bestVideoUrl = url
                }
            }
        }

        if (bestDurationMs <= 0L) {
            val lenSec = playerJson.optJSONObject("videoDetails")
                ?.optString("lengthSeconds")
                ?.toLongOrNull() ?: 0L
            if (lenSec > 0L) bestDurationMs = lenSec * 1000L
        }

        return scoredAudio
            .sortedByDescending { it.score }
            .distinctBy { it.url }
            .map { cand ->
                ResolvedDirectStreams(
                    audioUrl = cand.url,
                    videoUrl = bestVideoUrl,
                    userAgent = userAgent,
                    durationMs = bestDurationMs
                )
            }
    }

    private fun scoreAudioCandidate(
        mime: String,
        bitrate: Int,
        isDefaultTrack: Boolean,
        streamingQuality: StreamingQuality,
        preferredFormat: DownloadFileFormat
    ): Int {
        val containerScore = when (preferredFormat) {
            DownloadFileFormat.OPUS_OGG -> when {
                mime.startsWith("audio/webm") || mime.startsWith("audio/ogg") -> 2500
                mime.startsWith("audio/mp4") -> 1000
                else -> 500
            }
            DownloadFileFormat.M4A -> when {
                mime.startsWith("audio/mp4") -> 2500
                mime.startsWith("audio/webm") || mime.startsWith("audio/ogg") -> 1000
                else -> 500
            }
        }
        val defaultScore = if (isDefaultTrack) 500 else 0
        val kbps = bitrate / 1000
        val bitrateScore = when (streamingQuality) {
            StreamingQuality.LOW -> -kotlin.math.abs(kbps - 72)
            StreamingQuality.HIGH -> kbps.coerceAtMost(320)
        }
        return containerScore + defaultScore + bitrateScore
    }

    internal fun parsePipedStreamsJson(
        pipedJson: JSONObject,
        userAgent: String = DESKTOP_CHROME_UA,
        streamingQuality: StreamingQuality = StreamingQuality.HIGH,
        preferredFormat: DownloadFileFormat = DownloadFileFormat.M4A,
        allowHlsFallback: Boolean = false
    ): List<ResolvedDirectStreams> {
        val audioStreams = pipedJson.optJSONArray("audioStreams") ?: return emptyList()
        val durationSec = pipedJson.optLong("duration", 0L)
        val durationMs = if (durationSec > 0L) durationSec * 1000L else 0L

        val videoStreams = pipedJson.optJSONArray("videoStreams") ?: JSONArray()
        var bestVideoUrl: String? = null
        for (i in 0 until videoStreams.length()) {
            val v = videoStreams.optJSONObject(i) ?: continue
            val vUrl = v.optString("url").trim()
            val videoOnly = v.optBoolean("videoOnly", true)
            if (!videoOnly && vUrl.startsWith("http") && !vUrl.contains(".m3u8", ignoreCase = true)) {
                bestVideoUrl = vUrl
                break
            }
        }

        val candidates = mutableListOf<ScoredAudioCandidate>()
        for (i in 0 until audioStreams.length()) {
            val stream = audioStreams.optJSONObject(i) ?: continue
            val url = stream.optString("url").trim()
            if (!url.startsWith("http")) continue
            val isHls = url.contains(".m3u8", ignoreCase = true)
            if (isHls && !allowHlsFallback) continue
            val mime = stream.optString("mimeType").lowercase()
            val bitrate = stream.optInt("bitrate", 128_000)
            candidates += ScoredAudioCandidate(
                url = url,
                score = if (isHls) {
                    20
                } else {
                    scoreAudioCandidate(
                        mime = mime.ifBlank { "audio/mp4" },
                        bitrate = bitrate,
                        isDefaultTrack = true,
                        streamingQuality = streamingQuality,
                        preferredFormat = preferredFormat
                    )
                }
            )
        }
        if (allowHlsFallback) {
            val hls = pipedJson.optString("hls").trim()
            if (hls.startsWith("http")) {
                candidates += ScoredAudioCandidate(url = hls, score = 15)
            }
        }

        return candidates
            .sortedByDescending { it.score }
            .distinctBy { it.url }
            .map { cand ->
                ResolvedDirectStreams(
                    audioUrl = cand.url,
                    videoUrl = bestVideoUrl,
                    userAgent = userAgent,
                    durationMs = durationMs
                )
            }
    }

    internal fun parseInvidiousVideoJson(
        invidiousJson: JSONObject,
        userAgent: String = DESKTOP_CHROME_UA,
        streamingQuality: StreamingQuality = StreamingQuality.HIGH,
        preferredFormat: DownloadFileFormat = DownloadFileFormat.M4A
    ): List<ResolvedDirectStreams> {
        val adaptive = invidiousJson.optJSONArray("adaptiveFormats") ?: JSONArray()
        val formatStreams = invidiousJson.optJSONArray("formatStreams") ?: JSONArray()
        val durationSec = invidiousJson.optLong("lengthSeconds", 0L)
        val durationMs = if (durationSec > 0L) durationSec * 1000L else 0L

        var bestVideoUrl: String? = null
        for (i in 0 until formatStreams.length()) {
            val f = formatStreams.optJSONObject(i) ?: continue
            val vUrl = f.optString("url").trim()
            if (vUrl.startsWith("http") && !vUrl.contains(".m3u8", ignoreCase = true)) {
                bestVideoUrl = vUrl
                break
            }
        }

        val candidates = mutableListOf<ScoredAudioCandidate>()
        for (i in 0 until adaptive.length()) {
            val fmt = adaptive.optJSONObject(i) ?: continue
            val url = fmt.optString("url").trim()
            if (!url.startsWith("http") || url.contains(".m3u8", ignoreCase = true)) continue
            val type = fmt.optString("type").lowercase()
            if (!type.startsWith("audio/")) continue
            val bitrate = fmt.optString("bitrate").toIntOrNull() ?: fmt.optInt("bitrate", 128_000)
            candidates += ScoredAudioCandidate(
                url = url,
                score = scoreAudioCandidate(
                    mime = type,
                    bitrate = bitrate,
                    isDefaultTrack = true,
                    streamingQuality = streamingQuality,
                    preferredFormat = preferredFormat
                )
            )
        }
        if (candidates.isEmpty() && bestVideoUrl != null) {
            candidates += ScoredAudioCandidate(url = bestVideoUrl, score = 100)
        }

        return candidates
            .sortedByDescending { it.score }
            .distinctBy { it.url }
            .map { cand ->
                ResolvedDirectStreams(
                    audioUrl = cand.url,
                    videoUrl = bestVideoUrl,
                    userAgent = userAgent,
                    durationMs = durationMs
                )
            }
    }

    private fun resolveFromYouTubeWatchHtml(
        videoId: String,
        streamingQuality: StreamingQuality,
        preferredFormat: DownloadFileFormat,
        allowHlsFallback: Boolean = false
    ): List<ResolvedDirectStreams> {
        val req = Request.Builder()
            .url("https://www.youtube.com/watch?v=$videoId&bpctr=9999999999&has_verified=1")
            .header("User-Agent", DESKTOP_CHROME_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        val html = mirrorClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return emptyList()
            res.body?.string().orEmpty()
        }
        if (html.isBlank()) return emptyList()
        val jsonText = extractEmbeddedJsonObject(html, "ytInitialPlayerResponse = ") ?: return emptyList()
        val playerJson = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
        return parseStreamingDataCandidates(
            playerJson = playerJson,
            userAgent = DESKTOP_CHROME_UA,
            streamingQuality = streamingQuality,
            preferredFormat = preferredFormat,
            allowHlsFallback = allowHlsFallback
        )
    }

    private fun extractEmbeddedJsonObject(source: String, marker: String): String? {
        val markerIdx = source.indexOf(marker)
        if (markerIdx < 0) return null
        val startIdx = source.indexOf('{', markerIdx + marker.length)
        if (startIdx < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIdx until source.length) {
            val ch = source[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return source.substring(startIdx, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun resolveFromPiped(
        videoId: String,
        streamingQuality: StreamingQuality,
        preferredFormat: DownloadFileFormat,
        excludeUrls: Set<String> = emptySet(),
        allowHlsFallback: Boolean = false
    ): ResolvedDirectStreams? {
        for (baseUrl in PIPED_INSTANCES) {
            val candidates = runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/streams/$videoId")
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("Accept", "application/json")
                    .build()
                mirrorClient.newCall(req).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    if (!res.isSuccessful || raw.isBlank()) return@use emptyList()
                    val json = JSONObject(raw)
                    parsePipedStreamsJson(
                        pipedJson = json,
                        userAgent = DESKTOP_CHROME_UA,
                        streamingQuality = streamingQuality,
                        preferredFormat = preferredFormat,
                        allowHlsFallback = allowHlsFallback
                    )
                }
            }.getOrDefault(emptyList())

            for (cand in candidates.filterNot { it.audioUrl in excludeUrls }.take(2)) {
                if (probeStreamReachable(cand.audioUrl, cand.userAgent, allowHls = allowHlsFallback)) {
                    return cand
                }
            }
        }
        return null
    }

    private fun resolveFromInvidious(
        videoId: String,
        streamingQuality: StreamingQuality,
        preferredFormat: DownloadFileFormat,
        excludeUrls: Set<String> = emptySet()
    ): ResolvedDirectStreams? {
        for (baseUrl in INVIDIOUS_INSTANCES) {
            val candidates = runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/api/v1/videos/$videoId")
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("Accept", "application/json")
                    .build()
                mirrorClient.newCall(req).execute().use { res ->
                    val raw = res.body?.string().orEmpty()
                    if (!res.isSuccessful || raw.isBlank()) return@use emptyList()
                    val json = JSONObject(raw)
                    parseInvidiousVideoJson(
                        invidiousJson = json,
                        userAgent = DESKTOP_CHROME_UA,
                        streamingQuality = streamingQuality,
                        preferredFormat = preferredFormat
                    )
                }
            }.getOrDefault(emptyList())

            for (cand in candidates.filterNot { it.audioUrl in excludeUrls }.take(2)) {
                if (probeStreamReachable(cand.audioUrl, cand.userAgent)) {
                    return cand
                }
            }
        }
        return null
    }

    private fun postInnerTubePlayer(
        videoId: String,
        profile: PlayerClientProfile,
        visitorData: String?
    ): JSONObject {
        val clientObj = JSONObject()
            .put("clientName", profile.clientName)
            .put("clientVersion", profile.clientVersion)
            .put("hl", "en")
            .put("gl", "IN")
        visitorData?.takeIf { it.isNotBlank() }?.let { clientObj.put("visitorData", it) }
        profile.deviceMake?.let { clientObj.put("deviceMake", it) }
        profile.deviceModel?.let { clientObj.put("deviceModel", it) }
        profile.osName?.let { clientObj.put("osName", it) }
        profile.osVersion?.let { clientObj.put("osVersion", it) }
        profile.androidSdkVersion?.let { clientObj.put("androidSdkVersion", it) }
        profile.clientScreen?.let { clientObj.put("clientScreen", it) }

        val contextObj = JSONObject()
            .put("client", clientObj)
            .put("user", JSONObject().put("lockedSafetyMode", false))
        profile.thirdPartyEmbedUrl?.let { embedUrl ->
            contextObj.put("thirdParty", JSONObject().put("embedUrl", embedUrl))
        }

        val payload = JSONObject()
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .put("context", contextObj)

        val requestBuilder = Request.Builder()
            .url(profile.playerEndpointUrl)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", profile.clientIdHeader)
            .header("X-YouTube-Client-Version", profile.clientVersion)
            .header("Accept-Language", "en-US,en;q=0.9")
        if (profile.playerEndpointUrl.contains("music.youtube.com")) {
            requestBuilder
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
        } else if (profile.thirdPartyEmbedUrl != null) {
            requestBuilder
                .header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
        }
        visitorData?.takeIf { it.isNotBlank() }?.let {
            requestBuilder.header("X-Goog-Visitor-Id", it)
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful || raw.isBlank()) {
                throw IllegalStateException("Player HTTP ${response.code}")
            }
            return JSONObject(raw)
        }
    }

    private fun probeStreamReachable(
        url: String,
        userAgent: String,
        allowHls: Boolean = false
    ): Boolean {
        val isHls = url.contains(".m3u8", ignoreCase = true)
        if (isHls) {
            if (!allowHls) return false
            return runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", userAgent)
                    .build()
                mirrorClient.newCall(req).execute().use { res ->
                    val ct = res.header("Content-Type").orEmpty().lowercase()
                    res.isSuccessful && !ct.contains("text/html") && !ct.contains("application/json")
                }
            }.getOrDefault(false)
        }
        val rangeResult = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=0-1023")
                .header("Accept-Encoding", "identity")
                .build()
            mirrorClient.newCall(req).execute().use { res ->
                val ct = res.header("Content-Type").orEmpty().lowercase()
                when {
                    res.isSuccessful -> !ct.contains("text/html") &&
                        !ct.contains("application/json") &&
                        !ct.contains("mpegurl")
                    res.code == 400 || res.code == 403 || res.code == 416 -> null
                    else -> false
                }
            }
        }.getOrNull()
        if (rangeResult != null) return rangeResult

        if (url.contains("googlevideo.com", ignoreCase = true) && !url.contains("range=", ignoreCase = true)) {
            val separator = if (url.contains("?")) "&" else "?"
            val queryRangeResult = runCatching {
                val req = Request.Builder()
                    .url("${url}${separator}range=0-1023")
                    .header("User-Agent", userAgent)
                    .header("Accept-Encoding", "identity")
                    .build()
                mirrorClient.newCall(req).execute().use { res ->
                    val ct = res.header("Content-Type").orEmpty().lowercase()
                    when {
                        res.isSuccessful -> !ct.contains("text/html") &&
                            !ct.contains("application/json") &&
                            !ct.contains("mpegurl")
                        res.code == 400 || res.code == 416 -> null
                        else -> false
                    }
                }
            }.getOrNull()
            if (queryRangeResult != null) return queryRangeResult
        }

        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept-Encoding", "identity")
                .build()
            mirrorClient.newCall(req).execute().use { res ->
                val ct = res.header("Content-Type").orEmpty().lowercase()
                res.isSuccessful &&
                    !ct.contains("text/html") &&
                    !ct.contains("application/json") &&
                    !ct.contains("mpegurl")
            }
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "YtMusicNativeClient"
        private const val INNERTUBE_BASE_URL = "https://music.youtube.com/youtubei/v1/"
        private const val SEARCH_PARAMS_SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="
        private const val SEARCH_PARAMS_VIDEOS = "EgWKAQIQAWoKEAkQBRAKEAMQBA=="
        private const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val DURATION_REGEX = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")

        private val PIPED_INSTANCES = listOf(
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
            "https://api.piped.private.coffee",
            "https://pipedapi.tokhmi.xyz"
        )

        private val INVIDIOUS_INSTANCES = listOf(
            "https://inv.nadeko.net",
            "https://yewtu.be",
            "https://invidious.nerdvpn.de",
            "https://invidious.privacyredirect.com"
        )

        private val PLAYER_CLIENT_PROFILES = listOf(
            PlayerClientProfile(
                clientName = "ANDROID_VR",
                clientVersion = "1.62.27",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; Quest 3 Build/SQ3A.220605.009.A1) gzip",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                osName = "Android",
                osVersion = "12L",
                androidSdkVersion = 32,
                clientIdHeader = "28"
            ),
            PlayerClientProfile(
                clientName = "ANDROID_VR",
                clientVersion = "1.60.19",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; Quest 3 Build/SQ3A.220605.009.A1) gzip",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                osName = "Android",
                osVersion = "12L",
                androidSdkVersion = 32,
                clientIdHeader = "28"
            ),
            PlayerClientProfile(
                clientName = "ANDROID_CREATOR",
                clientVersion = "24.30.100",
                userAgent = "com.google.android.apps.youtube.creator/24.30.100 (Linux; U; Android 14) gzip",
                androidSdkVersion = 34,
                clientIdHeader = "14"
            ),
            PlayerClientProfile(
                clientName = "IOS",
                clientVersion = "20.10.4",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                clientIdHeader = "5"
            ),
            PlayerClientProfile(
                clientName = "WEB_EMBEDDED_PLAYER",
                clientVersion = "1.20250310.01.00",
                userAgent = DESKTOP_CHROME_UA,
                clientIdHeader = "56",
                clientScreen = "EMBED",
                thirdPartyEmbedUrl = "https://www.youtube.com/",
                attachWebVisitorData = true
            ),
            PlayerClientProfile(
                clientName = "ANDROID_MUSIC",
                clientVersion = "8.05.51",
                userAgent = "com.google.android.apps.youtube.music/8.05.51 (Linux; U; Android 14) gzip",
                androidSdkVersion = 34,
                clientIdHeader = "21",
                playerEndpointUrl = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false"
            ),
            PlayerClientProfile(
                clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                clientVersion = "2.0",
                userAgent = DESKTOP_CHROME_UA,
                clientIdHeader = "85",
                clientScreen = "EMBED",
                thirdPartyEmbedUrl = "https://www.youtube.com/",
                attachWebVisitorData = true
            ),
            PlayerClientProfile(
                clientName = "ANDROID",
                clientVersion = "20.10.38",
                userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
                androidSdkVersion = 34,
                clientIdHeader = "3"
            )
        )
    }
}
