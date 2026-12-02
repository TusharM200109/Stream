package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppSettings
import com.example.model.DiscoverContentMode
import com.example.model.DownloadFileFormat
import com.example.model.EqualizerPreset
import com.example.model.LastPlaybackSession
import com.example.model.MediaTrack
import com.example.model.PlayerUiStyle
import com.example.model.StreamingQuality
import com.example.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.pulseDataStore: DataStore<Preferences> by preferencesDataStore(name = "pulsestream_prefs")

enum class WidgetThemeStyle(val label: String) {
    OBSIDIAN("Obsidian Dark"),
    CRIMSON("Crimson Pulse"),
    GLASS_LIGHT("Frosted Light");

    companion object {
        fun fromRaw(raw: String?): WidgetThemeStyle =
            entries.firstOrNull { it.name == raw } ?: OBSIDIAN
    }
}

enum class WidgetLayoutMode(val label: String) {
    COMPACT("Compact"),
    EXPANDED("Favorites List");

    companion object {
        fun fromRaw(raw: String?): WidgetLayoutMode =
            entries.firstOrNull { it.name == raw } ?: EXPANDED
    }
}

@Serializable
data class WidgetFavoriteItem(
    val id: String,
    val title: String,
    val artist: String,
    val hasVideo: Boolean
)

data class WidgetSettings(
    val themeStyle: WidgetThemeStyle = WidgetThemeStyle.OBSIDIAN,
    val layoutMode: WidgetLayoutMode = WidgetLayoutMode.EXPANDED,
    val showVideoBadge: Boolean = true,
    val favorites: List<WidgetFavoriteItem> = emptyList(),
    val revision: Int = 0
)

data class BridgeSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val apiToken: String = ""
)

class WidgetPreferencesStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val OFFLINE_ONLY = booleanPreferencesKey("offline_only")
        val LANGUAGE_TAG = stringPreferencesKey("language_tag")
        val PLAYER_UI_STYLE = stringPreferencesKey("player_ui_style")
        val DISCOVER_CONTENT_MODE = stringPreferencesKey("discover_content_mode")
        val DISCOVER_REGION_CODE = stringPreferencesKey("discover_region_code")
        val HOME_CONTENT_COUNT = intPreferencesKey("home_content_count")
        val CACHE_HOME_FEED_DATA = booleanPreferencesKey("cache_home_feed_data")
        val STREAMING_QUALITY = stringPreferencesKey("streaming_quality")
        val LOUDNESS_NORMALIZATION = booleanPreferencesKey("loudness_normalization")
        val CACHE_SONGS = booleanPreferencesKey("cache_songs")
        val SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        val RESTORE_LAST_PLAYBACK_SESSION = booleanPreferencesKey("restore_last_playback_session")
        val AUTO_OPEN_PLAYER_SCREEN = booleanPreferencesKey("auto_open_player_screen")
        val EQUALIZER_ENABLED = booleanPreferencesKey("equalizer_enabled")
        val EQUALIZER_PRESET = stringPreferencesKey("equalizer_preset")
        val EQUALIZER_BANDS = stringPreferencesKey("equalizer_bands_mb")
        val STOP_MUSIC_ON_TASK_CLEAR = booleanPreferencesKey("stop_music_on_task_clear")
        val AUTO_DOWNLOAD_FAVORITES = booleanPreferencesKey("auto_download_favorites")
        val DOWNLOAD_FILE_FORMAT = stringPreferencesKey("download_file_format")
        val EXPORT_LOCATION_URI = stringPreferencesKey("export_location_uri")
        val EXPORT_LOCATION_LABEL = stringPreferencesKey("export_location_label")

        val CACHED_HOME_FEED_KEY = stringPreferencesKey("cached_home_feed_key")
        val CACHED_HOME_FEED_JSON = stringPreferencesKey("cached_home_feed_json")
        val LAST_PLAYBACK_SESSION_JSON = stringPreferencesKey("last_playback_session_json")

        val WIDGET_THEME = stringPreferencesKey("widget_theme")
        val WIDGET_LAYOUT = stringPreferencesKey("widget_layout")
        val WIDGET_VIDEO_BADGE = booleanPreferencesKey("widget_video_badge")
        val WIDGET_FAVORITES_JSON = stringPreferencesKey("widget_favorites_json")
        val WIDGET_REVISION = intPreferencesKey("widget_revision")
        val BRIDGE_ENABLED = booleanPreferencesKey("ytm_bridge_enabled")
        val BRIDGE_BASE_URL = stringPreferencesKey("ytm_bridge_base_url")
        val BRIDGE_API_TOKEN = stringPreferencesKey("ytm_bridge_api_token")
        val RECENT_SEARCHES_JSON = stringPreferencesKey("recent_searches_json")
        val RECENTLY_PLAYED_JSON = stringPreferencesKey("recently_played_json")
    }

    val themeModeFlow: Flow<ThemeMode> = context.pulseDataStore.data.map { prefs ->
        ThemeMode.fromRaw(prefs[Keys.THEME_MODE])
    }

    val offlineOnlyFlow: Flow<Boolean> = context.pulseDataStore.data.map { prefs ->
        prefs[Keys.OFFLINE_ONLY] ?: false
    }

    val appSettingsFlow: Flow<AppSettings> = context.pulseDataStore.data.map { prefs ->
        val rawBands = prefs[Keys.EQUALIZER_BANDS].orEmpty()
        val parsedBands = if (rawBands.isBlank()) {
            listOf(0, 0, 0, 0, 0)
        } else {
            rawBands.split(",").mapNotNull { it.trim().toIntOrNull() }
                .takeIf { it.size == 5 } ?: listOf(0, 0, 0, 0, 0)
        }
        AppSettings(
            themeMode = ThemeMode.fromRaw(prefs[Keys.THEME_MODE]),
            languageTag = prefs[Keys.LANGUAGE_TAG].orEmpty(),
            playerUiStyle = PlayerUiStyle.fromRaw(prefs[Keys.PLAYER_UI_STYLE]),
            discoverContentMode = DiscoverContentMode.fromRaw(prefs[Keys.DISCOVER_CONTENT_MODE]),
            discoverRegionCode = prefs[Keys.DISCOVER_REGION_CODE]?.ifBlank { "IN" } ?: "IN",
            homeContentCount = (prefs[Keys.HOME_CONTENT_COUNT] ?: 24).coerceIn(10, 50),
            cacheHomeFeedData = prefs[Keys.CACHE_HOME_FEED_DATA] ?: true,
            streamingQuality = StreamingQuality.fromRaw(prefs[Keys.STREAMING_QUALITY]),
            loudnessNormalization = prefs[Keys.LOUDNESS_NORMALIZATION] ?: false,
            cacheSongs = prefs[Keys.CACHE_SONGS] ?: true,
            skipSilence = prefs[Keys.SKIP_SILENCE] ?: false,
            restoreLastPlaybackSession = prefs[Keys.RESTORE_LAST_PLAYBACK_SESSION] ?: true,
            autoOpenPlayerScreen = prefs[Keys.AUTO_OPEN_PLAYER_SCREEN] ?: false,
            equalizerEnabled = prefs[Keys.EQUALIZER_ENABLED] ?: false,
            equalizerPreset = EqualizerPreset.fromRaw(prefs[Keys.EQUALIZER_PRESET]),
            equalizerBandsMb = parsedBands,
            stopMusicOnTaskClear = prefs[Keys.STOP_MUSIC_ON_TASK_CLEAR] ?: false,
            autoDownloadFavorites = prefs[Keys.AUTO_DOWNLOAD_FAVORITES] ?: false,
            downloadFileFormat = DownloadFileFormat.fromRaw(prefs[Keys.DOWNLOAD_FILE_FORMAT]),
            exportLocationUri = prefs[Keys.EXPORT_LOCATION_URI].orEmpty(),
            exportLocationLabel = prefs[Keys.EXPORT_LOCATION_LABEL].orEmpty()
        )
    }

    val bridgeSettingsFlow: Flow<BridgeSettings> = context.pulseDataStore.data.map { prefs ->
        BridgeSettings(
            enabled = prefs[Keys.BRIDGE_ENABLED] ?: false,
            baseUrl = prefs[Keys.BRIDGE_BASE_URL].orEmpty(),
            apiToken = prefs[Keys.BRIDGE_API_TOKEN].orEmpty()
        )
    }

    val recentSearchesFlow: Flow<List<String>> = context.pulseDataStore.data.map { prefs ->
        val raw = prefs[Keys.RECENT_SEARCHES_JSON].orEmpty()
        if (raw.isBlank()) emptyList()
        else runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    val recentlyPlayedFlow: Flow<List<MediaTrack>> = context.pulseDataStore.data.map { prefs ->
        val raw = prefs[Keys.RECENTLY_PLAYED_JSON].orEmpty()
        if (raw.isBlank()) emptyList()
        else runCatching { json.decodeFromString<List<MediaTrack>>(raw) }.getOrDefault(emptyList())
    }

    val widgetSettingsFlow: Flow<WidgetSettings> = context.pulseDataStore.data.map { prefs ->
        val favsJson = prefs[Keys.WIDGET_FAVORITES_JSON]
        val favs = if (favsJson.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<WidgetFavoriteItem>>(favsJson) }.getOrDefault(emptyList())
        }
        WidgetSettings(
            themeStyle = WidgetThemeStyle.fromRaw(prefs[Keys.WIDGET_THEME]),
            layoutMode = WidgetLayoutMode.fromRaw(prefs[Keys.WIDGET_LAYOUT]),
            showVideoBadge = prefs[Keys.WIDGET_VIDEO_BADGE] ?: true,
            favorites = favs,
            revision = prefs[Keys.WIDGET_REVISION] ?: 0
        )
    }

    suspend fun getAppSettingsSnapshot(): AppSettings = appSettingsFlow.first()

    suspend fun getWidgetSettingsSnapshot(): WidgetSettings = widgetSettingsFlow.first()

    suspend fun getBridgeSettingsSnapshot(): BridgeSettings = bridgeSettingsFlow.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.pulseDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setOfflineOnly(enabled: Boolean) {
        context.pulseDataStore.edit { it[Keys.OFFLINE_ONLY] = enabled }
    }

    suspend fun setLanguageTag(tag: String) {
        context.pulseDataStore.edit { it[Keys.LANGUAGE_TAG] = tag.trim() }
    }

    suspend fun setPlayerUiStyle(style: PlayerUiStyle) {
        context.pulseDataStore.edit { it[Keys.PLAYER_UI_STYLE] = style.name }
    }

    suspend fun setDiscoverContentMode(mode: DiscoverContentMode) {
        context.pulseDataStore.edit { it[Keys.DISCOVER_CONTENT_MODE] = mode.name }
    }

    suspend fun setDiscoverRegionCode(regionCode: String) {
        context.pulseDataStore.edit {
            it[Keys.DISCOVER_REGION_CODE] = regionCode.trim().uppercase().ifBlank { "IN" }
        }
    }

    suspend fun setHomeContentCount(count: Int) {
        context.pulseDataStore.edit { it[Keys.HOME_CONTENT_COUNT] = count.coerceIn(10, 50) }
    }

    suspend fun setCacheHomeFeedData(enabled: Boolean) {
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.CACHE_HOME_FEED_DATA] = enabled
            if (!enabled) {
                prefs.remove(Keys.CACHED_HOME_FEED_KEY)
                prefs.remove(Keys.CACHED_HOME_FEED_JSON)
            }
        }
    }

    suspend fun setStreamingQuality(quality: StreamingQuality) {
        context.pulseDataStore.edit { it[Keys.STREAMING_QUALITY] = quality.name }
    }

    suspend fun setLoudnessNormalization(enabled: Boolean) {
        context.pulseDataStore.edit { it[Keys.LOUDNESS_NORMALIZATION] = enabled }
    }

    suspend fun setCacheSongs(enabled: Boolean) {
        context.pulseDataStore.edit { it[Keys.CACHE_SONGS] = enabled }
    }

    suspend fun setSkipSilence(enabled: Boolean) {
        context.pulseDataStore.edit { it[Keys.SKIP_SILENCE] = enabled }
    }

    suspend fun setRestoreLastPlaybackSession(enabled: Boolean) {
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.RESTORE_LAST_PLAYBACK_SESSION] = enabled
            if (!enabled) {
                prefs.remove(Keys.LAST_PLAYBACK_SESSION_JSON)
            }
        }
    }

    suspend fun setAutoOpenPlayerScreen(enabled: Boolean) {
        context.pulseDataStore.edit { it[Keys.AUTO_OPEN_PLAYER_SCREEN] = enabled }
    }

    suspend fun updateEqualizer(enabled: Boolean, preset: EqualizerPreset, bandsMb: List<Int>) {
        val safeBands = bandsMb.take(5).let { list ->
            if (list.size == 5) list else listOf(0, 0, 0, 0, 0)
        }
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.EQUALIZER_ENABLED] = enabled
            prefs[Keys.EQUALIZER_PRESET] = preset.name
            prefs[Keys.EQUALIZER_BANDS] = safeBands.joinToString(",")
        }
    }

    suspend fun setStopMusicOnTaskClear(enabled: Boolean) {
        context.pulseDataStore.edit { it[Keys.STOP_MUSIC_ON_TASK_CLEAR] = enabled }
    }

    suspend fun setAutoDownloadFavorites(enabled: Boolean) {
        context.pulseDataStore.edit { it[Keys.AUTO_DOWNLOAD_FAVORITES] = enabled }
    }

    suspend fun setDownloadFileFormat(format: DownloadFileFormat) {
        context.pulseDataStore.edit { it[Keys.DOWNLOAD_FILE_FORMAT] = format.name }
    }

    suspend fun setExportLocation(uriString: String, label: String) {
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.EXPORT_LOCATION_URI] = uriString
            prefs[Keys.EXPORT_LOCATION_LABEL] = label
        }
    }

    suspend fun saveCachedHomeFeed(cacheKey: String, tracks: List<MediaTrack>) {
        if (tracks.isEmpty()) return
        val encoded = runCatching { json.encodeToString(tracks.take(50)) }.getOrNull() ?: return
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.CACHED_HOME_FEED_KEY] = cacheKey
            prefs[Keys.CACHED_HOME_FEED_JSON] = encoded
        }
    }

    suspend fun getCachedHomeFeed(cacheKey: String? = null): List<MediaTrack> {
        val prefs = context.pulseDataStore.data.first()
        if (cacheKey != null) {
            val savedKey = prefs[Keys.CACHED_HOME_FEED_KEY].orEmpty()
            if (savedKey != cacheKey) return emptyList()
        }
        val raw = prefs[Keys.CACHED_HOME_FEED_JSON].orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<MediaTrack>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun clearCachedHomeFeed() {
        context.pulseDataStore.edit { prefs ->
            prefs.remove(Keys.CACHED_HOME_FEED_KEY)
            prefs.remove(Keys.CACHED_HOME_FEED_JSON)
        }
    }

    suspend fun saveLastPlaybackSession(session: LastPlaybackSession) {
        val encoded = runCatching { json.encodeToString(session) }.getOrNull() ?: return
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.LAST_PLAYBACK_SESSION_JSON] = encoded
        }
    }

    suspend fun getLastPlaybackSession(): LastPlaybackSession? {
        val raw = context.pulseDataStore.data.first()[Keys.LAST_PLAYBACK_SESSION_JSON].orEmpty()
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<LastPlaybackSession>(raw) }.getOrNull()
    }

    suspend fun updateBridgeSettings(enabled: Boolean, baseUrl: String, apiToken: String) {
        val normalizedUrl = baseUrl.trim().trimEnd('/')
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.BRIDGE_ENABLED] = enabled
            prefs[Keys.BRIDGE_BASE_URL] = normalizedUrl
            prefs[Keys.BRIDGE_API_TOKEN] = apiToken.trim()
        }
    }

    suspend fun updateWidgetCustomization(
        themeStyle: WidgetThemeStyle? = null,
        layoutMode: WidgetLayoutMode? = null,
        showVideoBadge: Boolean? = null
    ) {
        context.pulseDataStore.edit { prefs ->
            themeStyle?.let { prefs[Keys.WIDGET_THEME] = it.name }
            layoutMode?.let { prefs[Keys.WIDGET_LAYOUT] = it.name }
            showVideoBadge?.let { prefs[Keys.WIDGET_VIDEO_BADGE] = it }
            prefs[Keys.WIDGET_REVISION] = (prefs[Keys.WIDGET_REVISION] ?: 0) + 1
        }
    }

    suspend fun updateWidgetFavorites(tracks: List<MediaTrack>) {
        val items = tracks.take(4).map {
            WidgetFavoriteItem(
                id = it.id,
                title = it.title,
                artist = it.artist,
                hasVideo = it.hasVideo
            )
        }
        val encoded = json.encodeToString(items)
        context.pulseDataStore.edit { prefs ->
            prefs[Keys.WIDGET_FAVORITES_JSON] = encoded
            prefs[Keys.WIDGET_REVISION] = (prefs[Keys.WIDGET_REVISION] ?: 0) + 1
        }
    }

    suspend fun recordRecentSearch(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        context.pulseDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_SEARCHES_JSON]
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrDefault(emptyList()) }
                .orEmpty()
            val updated = (listOf(clean) + current.filterNot { it.equals(clean, ignoreCase = true) }).take(15)
            prefs[Keys.RECENT_SEARCHES_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun removeRecentSearch(query: String) {
        context.pulseDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_SEARCHES_JSON]
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrDefault(emptyList()) }
                .orEmpty()
            val updated = current.filterNot { it.equals(query, ignoreCase = true) }
            prefs[Keys.RECENT_SEARCHES_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun clearRecentSearches() {
        context.pulseDataStore.edit { it.remove(Keys.RECENT_SEARCHES_JSON) }
    }

    suspend fun recordRecentlyPlayed(track: MediaTrack) {
        context.pulseDataStore.edit { prefs ->
            val current = prefs[Keys.RECENTLY_PLAYED_JSON]
                ?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.decodeFromString<List<MediaTrack>>(it) }.getOrDefault(emptyList()) }
                .orEmpty()
            val sanitized = track.copy(
                // Do not store ephemeral expiring CDN links as permanent stream URLs if track has a YouTube videoId
                hasDirectStream = if (!track.youtubeVideoId.isNullOrBlank() && track.streamUrl.startsWith("http")) {
                    false
                } else {
                    track.hasDirectStream
                },
                streamUrl = if (!track.youtubeVideoId.isNullOrBlank() && !track.streamUrl.startsWith("file:")) {
                    "https://www.youtube.com/watch?v=${track.youtubeVideoId}"
                } else {
                    track.streamUrl
                }
            )
            val updated = (listOf(sanitized) + current.filterNot { it.id == track.id }).take(40)
            prefs[Keys.RECENTLY_PLAYED_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun clearRecentlyPlayed() {
        context.pulseDataStore.edit { it.remove(Keys.RECENTLY_PLAYED_JSON) }
    }
}
