package com.example.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.local.CachedTrackDao
import com.example.data.local.CachedTrackEntity
import com.example.data.local.HttpStatusIOException
import com.example.data.local.MediaCacheProvider
import com.example.data.local.WidgetPreferencesStore
import com.example.data.remote.YouTubeRepository
import com.example.model.AppSettings
import com.example.model.DownloadStatus
import com.example.model.LastPlaybackSession
import com.example.model.MediaTrack
import com.example.model.PlayerMode
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class PlaybackEngine {
    MEDIA3,
    YOUTUBE_IFRAME
}

sealed interface YouTubePlayerCommand {
    data object Play : YouTubePlayerCommand
    data object Pause : YouTubePlayerCommand
    data class SeekTo(val seconds: Float) : YouTubePlayerCommand
}

enum class SleepTimerOption(val label: String, val minutes: Int) {
    OFF("Off", 0),
    MIN_5("5 minutes", 5),
    MIN_15("15 minutes", 15),
    MIN_30("30 minutes", 30),
    MIN_45("45 minutes", 45),
    MIN_60("1 hour", 60),
    END_OF_TRACK("End of track", -1)
}

data class SleepTimerState(
    val activeOption: SleepTimerOption = SleepTimerOption.OFF,
    val remainingSeconds: Long = 0L
) {
    val isActive: Boolean get() = activeOption != SleepTimerOption.OFF
}

data class PlaybackUiState(
    val currentTrack: MediaTrack? = null,
    val queue: List<MediaTrack> = emptyList(),
    val currentIndex: Int = -1,
    val playerMode: PlayerMode = PlayerMode.SONG,
    val playbackEngine: PlaybackEngine = PlaybackEngine.MEDIA3,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val sleepTimer: SleepTimerState = SleepTimerState(),
    val playerError: String? = null
)

class PlayerController(
    private val context: Context,
    private val cachedTrackDao: CachedTrackDao,
    private val mediaCacheProvider: MediaCacheProvider,
    private val youtubeRepository: YouTubeRepository? = null,
    private val preferencesStore: WidgetPreferencesStore? = null,
    private val isAppInForegroundProvider: () -> Boolean = { true }
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    private val _youtubeCommands = MutableSharedFlow<YouTubePlayerCommand>(extraBufferCapacity = 16)
    val youtubeCommands: SharedFlow<YouTubePlayerCommand> = _youtubeCommands.asSharedFlow()

    private val _playerNotices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val playerNotices: SharedFlow<String> = _playerNotices.asSharedFlow()

    private val _mediaController = MutableStateFlow<MediaController?>(null)
    val mediaControllerFlow: StateFlow<MediaController?> = _mediaController.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var resolvePlaybackJob: Job? = null
    private var preResolveJob: Job? = null
    private var radioExtendJob: Job? = null
    private val radioExtendedSeedIds = ConcurrentHashMap.newKeySet<String>()
    private val activeDownloads = ConcurrentHashMap<String, Job>()
    private data class CachedDirectUrl(
        val audioUrl: String,
        val userAgent: String,
        val durationMs: Long,
        val cachedAtMs: Long
    )
    private val resolvedStreamCache = ConcurrentHashMap<String, CachedDirectUrl>()
    private val media3RetryCountByTrack = ConcurrentHashMap<String, Int>()
    private val failedStreamUrlsByTrack = ConcurrentHashMap<String, MutableSet<String>>()
    private val directFallbackAttemptedIds = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var completedOfflineMap: Map<String, CachedTrackEntity> = emptyMap()
    @Volatile
    private var latestSettings: AppSettings = AppSettings()
    private var consecutiveYoutubeErrors = 0
    private var consecutiveBackgroundSkips = 0
    private var lastSavedSessionTimestampMs = 0L

    private val playbackRequestCounter = AtomicLong(0L)
    @Volatile
    private var activePlaybackRequestId: Long = 0L
    @Volatile
    private var youtubeIframeRequestId: Long = 0L

    private data class PendingPlayRequest(
        val requestId: Long,
        val track: MediaTrack,
        val queue: List<MediaTrack>,
        val mode: PlayerMode
    )

    private var pendingPlayRequest: PendingPlayRequest? = null
    private var pendingRestoreSession: LastPlaybackSession? = null

    fun isPlaybackOrResolutionActive(): Boolean =
        resolvePlaybackJob?.isActive == true || _uiState.value.let { it.isPlaying || it.isBuffering }

    private fun ensurePlaybackServiceForeground(track: MediaTrack? = _uiState.value.currentTrack) {
        if (latestSettings.stopMusicOnTaskClear && !isAppInForegroundProvider()) return
        PlaybackService.startForegroundForPlayback(
            context = appContext,
            title = track?.title.orEmpty(),
            artist = track?.artist.orEmpty()
        )
    }

    fun ensureBackgroundAudioContinuityOnPause() {
        val state = _uiState.value
        val curTrack = state.currentTrack ?: return
        if (state.playbackEngine == PlaybackEngine.MEDIA3) {
            if (isPlaybackOrResolutionActive() || _mediaController.value?.playWhenReady == true) {
                ensurePlaybackServiceForeground(curTrack)
            }
            return
        }
        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME &&
            (state.isPlaying || state.isBuffering) &&
            !curTrack.youtubeVideoId.isNullOrBlank()
        ) {
            // WebView audio pauses/stops when screen turns off or activity leaves foreground;
            // promote PlaybackService and re-resolve native Media3 stream (including HLS fallback).
            ensurePlaybackServiceForeground(curTrack)
            directFallbackAttemptedIds.remove(curTrack.id)
            playTrack(
                track = curTrack.withoutEphemeralDirectUrl(),
                queue = state.queue,
                mode = PlayerMode.SONG
            )
        }
    }

    private fun isBackgroundOrScreenOff(): Boolean {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val screenInteractive = runCatching { pm?.isInteractive ?: true }.getOrDefault(true)
        return !screenInteractive || !isAppInForegroundProvider()
    }

    init {
        scope.launch(Dispatchers.IO) {
            cachedTrackDao.observeAll().collect { items ->
                completedOfflineMap = items
                    .filter {
                        it.downloadStatus == DownloadStatus.COMPLETED.name &&
                            mediaCacheProvider.isUrlFullyCached(it.streamUrl)
                    }
                    .associateBy { it.trackId }
            }
        }
        scope.launch {
            preferencesStore?.appSettingsFlow?.collect { settings ->
                latestSettings = settings
            }
        }
        scope.launch {
            restoreLastPlaybackIfEnabled()
        }
        connectToService()
    }

    private suspend fun restoreLastPlaybackIfEnabled() {
        val store = preferencesStore ?: return
        val settings = store.getAppSettingsSnapshot()
        latestSettings = settings
        if (!settings.restoreLastPlaybackSession) return
        val session = store.getLastPlaybackSession() ?: return
        if (_uiState.value.currentTrack != null || pendingPlayRequest != null) return

        val restoredTrack = preferOfflineTrack(session.track.withoutEphemeralDirectUrl())
        val restoredQueue = session.queue
            .map { preferOfflineTrack(it.withoutEphemeralDirectUrl()) }
            .ifEmpty { listOf(restoredTrack) }
        val targetIndex = restoredQueue.indexOfFirst { it.id == restoredTrack.id }.coerceAtLeast(0)
        val restoredMode = runCatching { PlayerMode.valueOf(session.playerModeName) }.getOrDefault(PlayerMode.SONG)
        val engine = if (shouldUseYouTubeIframe(restoredTrack)) PlaybackEngine.YOUTUBE_IFRAME else PlaybackEngine.MEDIA3

        pendingRestoreSession = if (engine == PlaybackEngine.MEDIA3) session else null

        _uiState.update {
            it.copy(
                currentTrack = restoredTrack,
                queue = restoredQueue,
                currentIndex = targetIndex,
                playerMode = restoredMode,
                playbackEngine = engine,
                isPlaying = false,
                isBuffering = false,
                positionMs = session.positionMs.coerceAtLeast(0L),
                durationMs = restoredTrack.durationMs,
                playerError = null
            )
        }

        val controller = _mediaController.value
        if (controller != null && engine == PlaybackEngine.MEDIA3) {
            prepareRestoredMedia3(controller, restoredTrack, restoredQueue, restoredMode, session.positionMs)
            pendingRestoreSession = null
        }
    }

    private fun prepareRestoredMedia3(
        controller: MediaController,
        track: MediaTrack,
        queue: List<MediaTrack>,
        mode: PlayerMode,
        positionMs: Long
    ) {
        val targetIndex = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val mediaItems = queue.map { item -> buildMediaItem(item, mode) }
        controller.repeatMode = _uiState.value.repeatMode
        controller.shuffleModeEnabled = _uiState.value.shuffleEnabled
        controller.setMediaItems(mediaItems, targetIndex, positionMs.coerceAtLeast(0L))
        controller.playWhenReady = false
        controller.prepare()
        controller.pause()
    }

    private fun connectToService() {
        val sessionToken = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, sessionToken)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (_mediaController.value == controller) {
                        _mediaController.value = null
                        connectToService()
                    }
                }
            })
            .buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching {
                    val controller = future.get()
                    _mediaController.value = controller
                    controller.repeatMode = _uiState.value.repeatMode
                    controller.shuffleModeEnabled = _uiState.value.shuffleEnabled
                    attachPlayerListener(controller)
                    val playReq = pendingPlayRequest
                    if (playReq != null && playReq.requestId == activePlaybackRequestId) {
                        pendingPlayRequest = null
                        pendingRestoreSession = null
                        if (!shouldUseYouTubeIframe(playReq.track)) {
                            playMedia3Internal(
                                controller = controller,
                                track = playReq.track,
                                queue = playReq.queue,
                                mode = playReq.mode,
                                startPositionMs = 0L,
                                requestId = playReq.requestId
                            )
                        }
                    } else {
                        pendingPlayRequest = null
                        pendingRestoreSession?.let { restored ->
                            pendingRestoreSession = null
                            val restoredTrack = preferOfflineTrack(restored.track.withoutEphemeralDirectUrl())
                            val restoredQueue = restored.queue
                                .map { preferOfflineTrack(it.withoutEphemeralDirectUrl()) }
                                .ifEmpty { listOf(restoredTrack) }
                            val restoredMode = PlayerMode.SONG
                            prepareRestoredMedia3(controller, restoredTrack, restoredQueue, restoredMode, restored.positionMs)
                        }
                    }
                }.onFailure { err ->
                    Log.e(TAG, "Failed to connect MediaController", err)
                }
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    private fun attachPlayerListener(controller: MediaController) {
        controller.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (_uiState.value.playbackEngine != PlaybackEngine.MEDIA3) return
                _uiState.update { it.copy(isPlaying = isPlaying) }
                if (isPlaying) startProgressPolling() else {
                    stopProgressPolling()
                    persistSessionSnapshot(force = true)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (_uiState.value.playbackEngine != PlaybackEngine.MEDIA3) return
                val buffering = playbackState == Player.STATE_BUFFERING
                val dur = controller.duration.takeIf { it > 0 } ?: _uiState.value.currentTrack?.durationMs ?: 0L
                if (playbackState == Player.STATE_READY) {
                    consecutiveBackgroundSkips = 0
                    _uiState.value.currentTrack?.id?.let { tid ->
                        media3RetryCountByTrack.remove(tid)
                        failedStreamUrlsByTrack.remove(tid)
                    }
                }
                _uiState.update {
                    it.copy(
                        isBuffering = buffering,
                        durationMs = dur,
                        playerError = if (playbackState == Player.STATE_READY) null else it.playerError
                    )
                }
                if (playbackState == Player.STATE_ENDED &&
                    _uiState.value.sleepTimer.activeOption == SleepTimerOption.END_OF_TRACK
                ) {
                    cancelSleepTimer()
                    controller.pause()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (_uiState.value.playbackEngine != PlaybackEngine.MEDIA3) return
                val idx = controller.currentMediaItemIndex
                val queue = _uiState.value.queue
                if (idx in queue.indices) {
                    val transitionedTrack = preferOfflineTrack(queue[idx])
                    val updatedQueue = if (transitionedTrack != queue[idx]) {
                        queue.toMutableList().apply { set(idx, transitionedTrack) }
                    } else {
                        queue
                    }
                    _uiState.update {
                        it.copy(
                            currentTrack = transitionedTrack,
                            queue = updatedQueue,
                            currentIndex = idx,
                            positionMs = 0L,
                            durationMs = transitionedTrack.durationMs,
                            playerError = null
                        )
                    }
                    preResolveUpcomingTracks(updatedQueue, idx)
                    maybeExtendRadioQueueIfNeeded(idx, updatedQueue)
                    persistSessionSnapshot(force = true)
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                        _uiState.value.sleepTimer.activeOption == SleepTimerOption.END_OF_TRACK
                    ) {
                        controller.pause()
                        cancelSleepTimer()
                    }
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _uiState.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                _uiState.update { it.copy(repeatMode = repeatMode) }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (_uiState.value.playbackEngine != PlaybackEngine.MEDIA3) return
                Log.e(TAG, "Playback error: ${error.errorCodeName} (${error.message})", error)
                val state = _uiState.value
                val track = state.currentTrack
                val errorRequestId = activePlaybackRequestId
                val ytId = track?.youtubeVideoId

                // Never trigger network retries for local offline file:// tracks
                if (track != null && track.streamUrl.startsWith("file://", ignoreCase = true)) {
                    _uiState.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            playerError = "Offline file playback error (${error.localizedMessage ?: error.errorCodeName})."
                        )
                    }
                    return
                }

                if (track != null && !ytId.isNullOrBlank() && youtubeRepository != null) {
                    val failedSet = failedStreamUrlsByTrack.getOrPut(track.id) { ConcurrentHashMap.newKeySet() }
                    if (track.streamUrl.startsWith("http")) {
                        failedSet.add(track.streamUrl)
                    }
                    val attempt = (media3RetryCountByTrack[track.id] ?: 0) + 1
                    if (attempt <= MAX_CONTROLLED_RETRIES) {
                        media3RetryCountByTrack[track.id] = attempt
                        resolvedStreamCache.remove(ytId)
                        val resumePos = state.positionMs.coerceAtLeast(0L)
                        val backoffMs = computeRetryBackoffMs(attempt)
                        resolvePlaybackJob?.cancel()
                        _uiState.update { it.copy(isBuffering = true, playerError = null) }
                        resolvePlaybackJob = scope.launch {
                            delay(backoffMs)
                            if (!isActive || activePlaybackRequestId != errorRequestId) return@launch
                            val refreshed = withContext(Dispatchers.IO) {
                                mediaCacheProvider.acquireBackgroundTransferLocks("PulseStream:RetryStream").use {
                                    youtubeRepository.resolveDirectStreamsForOffline(
                                        track = track.withoutEphemeralDirectUrl(),
                                        streamingQuality = latestSettings.streamingQuality,
                                        preferredFormat = latestSettings.downloadFileFormat,
                                        forceRefresh = true,
                                        excludeUrls = failedSet.toSet(),
                                        allowHlsStreamingFallback = true
                                    )
                                }
                            }
                            if (!isActive || activePlaybackRequestId != errorRequestId ||
                                _uiState.value.currentTrack?.id != track.id
                            ) {
                                return@launch
                            }
                            if (refreshed != null && refreshed.audioUrl.startsWith("http")) {
                                resolvedStreamCache[ytId] = CachedDirectUrl(
                                    audioUrl = refreshed.audioUrl,
                                    userAgent = refreshed.userAgent,
                                    durationMs = refreshed.durationMs,
                                    cachedAtMs = System.currentTimeMillis()
                                )
                                mediaCacheProvider.registerStreamUserAgent(refreshed.audioUrl, refreshed.userAgent)
                                val refreshedTrack = track.copy(
                                    streamUrl = refreshed.audioUrl,
                                    videoUrl = null,
                                    hasVideo = false,
                                    durationMs = refreshed.durationMs.takeIf { it > 0L } ?: track.durationMs,
                                    hasDirectStream = true
                                )
                                val refreshedQueue = _uiState.value.queue.map { q ->
                                    if (q.id == refreshedTrack.id) refreshedTrack else preferOfflineTrack(q)
                                }
                                val mc = _mediaController.value
                                if (mc != null) {
                                    playMedia3Internal(
                                        controller = mc,
                                        track = refreshedTrack,
                                        queue = refreshedQueue,
                                        mode = PlayerMode.SONG,
                                        startPositionMs = resumePos,
                                        requestId = errorRequestId
                                    )
                                    return@launch
                                }
                            }
                            val diag = youtubeRepository.getLastStreamResolutionDiagnostic()
                            handleUnresolvedMedia3Fallback(
                                track = track,
                                ytId = ytId,
                                errorMessage = "Playback failed (${error.localizedMessage ?: error.errorCodeName}${if (!diag.isNullOrBlank()) ": $diag" else ""}).",
                                requestId = errorRequestId
                            )
                        }
                        return
                    }
                }

                if (track != null && !ytId.isNullOrBlank()) {
                    resolvedStreamCache.remove(ytId)
                    handleUnresolvedMedia3Fallback(
                        track = track,
                        ytId = ytId,
                        errorMessage = "Playback failed (${error.localizedMessage ?: error.errorCodeName}).",
                        requestId = errorRequestId
                    )
                    return
                }
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        playerError = "Playback failed (${error.localizedMessage ?: error.errorCodeName})."
                    )
                }
            }
        })
    }

    private fun shouldUseYouTubeIframe(track: MediaTrack): Boolean =
        !track.hasDirectStream && !track.youtubeVideoId.isNullOrBlank()

    fun resolveWatchUriBlocking(rawWatchUrl: String): MediaCacheProvider.ResolvedMediaSource? {
        val ytId = extractYouTubeVideoId(rawWatchUrl) ?: return null
        val trackId = "yt_$ytId"
        val offline = completedOfflineMap[trackId] ?: runCatching {
            runBlocking(Dispatchers.IO) {
                cachedTrackDao.getById(trackId)?.takeIf {
                    it.downloadStatus == DownloadStatus.COMPLETED.name &&
                        mediaCacheProvider.isUrlFullyCached(it.streamUrl)
                }
            }
        }.getOrNull()
        if (offline != null && mediaCacheProvider.isUrlFullyCached(offline.streamUrl)) {
            return MediaCacheProvider.ResolvedMediaSource(offline.streamUrl, "PulseStream/1.0 (Android Media3)")
        }
        val cachedDirect = resolvedStreamCache[ytId]
        val ageMs = System.currentTimeMillis() - (cachedDirect?.cachedAtMs ?: 0L)
        val failedSet = failedStreamUrlsByTrack[trackId]?.toSet().orEmpty()
        if (cachedDirect != null && ageMs < DIRECT_URL_CACHE_TTL_MS && cachedDirect.audioUrl !in failedSet) {
            mediaCacheProvider.registerStreamUserAgent(cachedDirect.audioUrl, cachedDirect.userAgent)
            return MediaCacheProvider.ResolvedMediaSource(cachedDirect.audioUrl, cachedDirect.userAgent)
        }
        val repo = youtubeRepository ?: return null
        val dummyTrack = MediaTrack(
            id = trackId,
            title = "",
            artist = "",
            streamUrl = rawWatchUrl,
            youtubeVideoId = ytId,
            hasDirectStream = false
        )
        val resolved = runCatching {
            runBlocking(Dispatchers.IO) {
                mediaCacheProvider.acquireBackgroundTransferLocks("PulseStream:ResolveWatch").use {
                    repo.resolveDirectStreamsForOffline(
                        track = dummyTrack,
                        streamingQuality = latestSettings.streamingQuality,
                        preferredFormat = latestSettings.downloadFileFormat,
                        excludeUrls = failedSet,
                        allowHlsStreamingFallback = true
                    )
                }
            }
        }.getOrNull() ?: return null

        if (!resolved.audioUrl.startsWith("http", ignoreCase = true)) return null
        resolvedStreamCache[ytId] = CachedDirectUrl(
            audioUrl = resolved.audioUrl,
            userAgent = resolved.userAgent,
            durationMs = resolved.durationMs,
            cachedAtMs = System.currentTimeMillis()
        )
        mediaCacheProvider.registerStreamUserAgent(resolved.audioUrl, resolved.userAgent)
        return MediaCacheProvider.ResolvedMediaSource(resolved.audioUrl, resolved.userAgent)
    }

    private fun preResolveUpcomingTracks(queue: List<MediaTrack>, currentIndex: Int) {
        val repo = youtubeRepository ?: return
        if (queue.isEmpty() || currentIndex < 0) return
        val upcomingIndices = listOf(currentIndex + 1, currentIndex + 2)
            .filter { it in queue.indices }
        if (upcomingIndices.isEmpty()) return

        preResolveJob?.cancel()
        preResolveJob = scope.launch(Dispatchers.IO) {
            mediaCacheProvider.acquireBackgroundTransferLocks("PulseStream:PreResolve").use {
                for (idx in upcomingIndices) {
                    if (!isActive) break
                    val item = queue.getOrNull(idx) ?: continue
                    val ytId = item.youtubeVideoId ?: continue
                    if (completedOfflineMap.containsKey(item.id)) continue
                    val cached = resolvedStreamCache[ytId]
                    val fresh = cached != null && (System.currentTimeMillis() - cached.cachedAtMs) < DIRECT_URL_CACHE_TTL_MS
                    if (fresh) {
                        val cachedEntry = cached!!
                        mediaCacheProvider.registerStreamUserAgent(cachedEntry.audioUrl, cachedEntry.userAgent)
                        withContext(Dispatchers.Main.immediate) {
                            applyPreResolvedTrackToQueueAndController(
                                trackId = item.id,
                                audioUrl = cachedEntry.audioUrl,
                                durationMs = cachedEntry.durationMs
                            )
                        }
                        continue
                    }
                    val direct = runCatching {
                        repo.resolveDirectStreamsForOffline(
                            track = item,
                            streamingQuality = latestSettings.streamingQuality,
                            preferredFormat = latestSettings.downloadFileFormat,
                            allowHlsStreamingFallback = true
                        )
                    }.getOrNull() ?: continue
                    if (direct.audioUrl.startsWith("http", ignoreCase = true)) {
                        resolvedStreamCache[ytId] = CachedDirectUrl(
                            audioUrl = direct.audioUrl,
                            userAgent = direct.userAgent,
                            durationMs = direct.durationMs,
                            cachedAtMs = System.currentTimeMillis()
                        )
                        mediaCacheProvider.registerStreamUserAgent(direct.audioUrl, direct.userAgent)
                        withContext(Dispatchers.Main.immediate) {
                            applyPreResolvedTrackToQueueAndController(
                                trackId = item.id,
                                audioUrl = direct.audioUrl,
                                durationMs = direct.durationMs
                            )
                        }
                    }
                }
            }
        }
    }

    private fun applyPreResolvedTrackToQueueAndController(
        trackId: String,
        audioUrl: String,
        durationMs: Long
    ) {
        val state = _uiState.value
        val idx = state.queue.indexOfFirst { it.id == trackId }
        if (idx !in state.queue.indices) return
        val existing = state.queue[idx]
        if (existing.hasDirectStream && existing.streamUrl == audioUrl) return
        val updatedTrack = existing.copy(
            streamUrl = audioUrl,
            videoUrl = null,
            hasVideo = false,
            durationMs = durationMs.takeIf { it > 0L } ?: existing.durationMs,
            hasDirectStream = true
        )
        val updatedQueue = state.queue.toMutableList().apply { set(idx, updatedTrack) }
        _uiState.update { it.copy(queue = updatedQueue) }

        val mc = _mediaController.value ?: return
        if (_uiState.value.playbackEngine == PlaybackEngine.MEDIA3 &&
            idx in 0 until mc.mediaItemCount &&
            idx != mc.currentMediaItemIndex &&
            mc.getMediaItemAt(idx).mediaId == trackId
        ) {
            val existingUri = mc.getMediaItemAt(idx).localConfiguration?.uri?.toString().orEmpty()
            if (existingUri != audioUrl) {
                mc.replaceMediaItem(idx, buildMediaItem(updatedTrack, PlayerMode.SONG))
            }
        }
    }

    private fun maybeExtendRadioQueueIfNeeded(currentIndex: Int, queue: List<MediaTrack>) {
        val repo = youtubeRepository ?: return
        if (queue.isEmpty() || currentIndex < 0) return
        if (queue.size - 1 - currentIndex > 1) return
        val seedTrack = queue.lastOrNull() ?: return
        val seedVid = seedTrack.youtubeVideoId ?: return
        if (!radioExtendedSeedIds.add(seedTrack.id)) return

        radioExtendJob?.cancel()
        radioExtendJob = scope.launch {
            val radioTracks = withContext(Dispatchers.IO) {
                runCatching { repo.fetchRadioQueue(seedVid) }.getOrDefault(emptyList())
            }
            if (radioTracks.isEmpty()) return@launch
            val state = _uiState.value
            if (state.currentTrack == null) return@launch
            val existingIds = state.queue.map { it.id }.toSet()
            val additions = radioTracks.filter { it.id !in existingIds }.take(12)
            if (additions.isEmpty()) return@launch
            val updatedQueue = state.queue + additions
            _uiState.update { it.copy(queue = updatedQueue) }
            if (state.playbackEngine == PlaybackEngine.MEDIA3) {
                _mediaController.value?.addMediaItems(additions.map { buildMediaItem(it, PlayerMode.SONG) })
            }
            preResolveUpcomingTracks(updatedQueue, state.currentIndex)
        }
    }

    private fun findOfflineInMemory(track: MediaTrack): CachedTrackEntity? {
        val candidates = buildList {
            add(track.id)
            track.youtubeVideoId?.trim()?.takeIf { it.isNotBlank() }?.let { add("yt_$it") }
        }
        return candidates.firstNotNullOfOrNull { key ->
            completedOfflineMap[key]?.takeIf { mediaCacheProvider.isUrlFullyCached(it.streamUrl) }
        }
    }

    private suspend fun findOfflineInStorage(track: MediaTrack): CachedTrackEntity? {
        findOfflineInMemory(track)?.let { return it }
        val candidates = buildList {
            add(track.id)
            track.youtubeVideoId?.trim()?.takeIf { it.isNotBlank() }?.let { add("yt_$it") }
        }.distinct()
        return withContext(Dispatchers.IO) {
            for (key in candidates) {
                val entity = cachedTrackDao.getById(key)
                if (entity != null &&
                    entity.downloadStatus == DownloadStatus.COMPLETED.name &&
                    mediaCacheProvider.isUrlFullyCached(entity.streamUrl)
                ) {
                    return@withContext entity
                }
            }
            null
        }
    }

    private fun preferOfflineTrack(track: MediaTrack): MediaTrack {
        val cached = findOfflineInMemory(track)
        if (cached != null) {
            val offlineTrack = cached.toMediaTrack()
            return track.copy(
                streamUrl = offlineTrack.streamUrl,
                videoUrl = null,
                hasVideo = false,
                durationMs = if (offlineTrack.durationMs > 0L) offlineTrack.durationMs else track.durationMs,
                hasDirectStream = true
            )
        }
        val ytId = track.youtubeVideoId
        if (!track.hasDirectStream && !ytId.isNullOrBlank()) {
            val cachedDirect = resolvedStreamCache[ytId]
            val ageMs = System.currentTimeMillis() - (cachedDirect?.cachedAtMs ?: 0L)
            if (cachedDirect != null && ageMs < DIRECT_URL_CACHE_TTL_MS) {
                mediaCacheProvider.registerStreamUserAgent(cachedDirect.audioUrl, cachedDirect.userAgent)
                return track.copy(
                    streamUrl = cachedDirect.audioUrl,
                    videoUrl = null,
                    hasVideo = false,
                    durationMs = if (cachedDirect.durationMs > 0L) cachedDirect.durationMs else track.durationMs,
                    hasDirectStream = true
                )
            }
        }
        return track
    }

    private fun handleUnresolvedMedia3Fallback(
        track: MediaTrack,
        ytId: String,
        errorMessage: String,
        requestId: Long
    ) {
        if (activePlaybackRequestId != requestId) return
        val currentState = _uiState.value
        val watchTrack = track.copy(hasDirectStream = false, streamUrl = "https://www.youtube.com/watch?v=$ytId")
        if (isBackgroundOrScreenOff()) {
            // Never launch WebView when screen is off or app UI is backgrounded; advance queue cleanly instead
            if (currentState.queue.size > 1 && consecutiveBackgroundSkips < 4) {
                consecutiveBackgroundSkips++
                val nextIdx = resolveNextIndex(currentState, fromAutoEnd = false)
                if (nextIdx != null && nextIdx in currentState.queue.indices && nextIdx != currentState.currentIndex) {
                    _playerNotices.tryEmit("Stream unavailable — skipping to next track")
                    playTrackInternalWithoutResettingSkipCount(currentState.queue[nextIdx], currentState.queue)
                    return
                }
            }
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    playerError = errorMessage
                )
            }
            return
        }

        if (directFallbackAttemptedIds.add(track.id)) {
            startYouTubeIframeFallback(
                track = watchTrack,
                queue = currentState.queue,
                targetIndex = currentState.currentIndex.coerceAtLeast(0),
                requestId = requestId
            )
        } else {
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    playerError = errorMessage
                )
            }
        }
    }

    private fun playTrackInternalWithoutResettingSkipCount(track: MediaTrack, queue: List<MediaTrack>) {
        val prevSkips = consecutiveBackgroundSkips
        playTrack(track, queue, PlayerMode.SONG)
        consecutiveBackgroundSkips = prevSkips
    }

    fun playTrack(
        track: MediaTrack,
        queue: List<MediaTrack> = listOf(track),
        mode: PlayerMode = PlayerMode.SONG
    ) {
        val requestId = playbackRequestCounter.incrementAndGet()
        activePlaybackRequestId = requestId
        consecutiveYoutubeErrors = 0
        consecutiveBackgroundSkips = 0
        pendingRestoreSession = null
        pendingPlayRequest = null
        resolvePlaybackJob?.cancel()
        media3RetryCountByTrack.remove(track.id)
        failedStreamUrlsByTrack.remove(track.id)
        directFallbackAttemptedIds.remove(track.id)

        val resolvedTrack = preferOfflineTrack(track)
        val rawQueue = if (queue.any { it.id == resolvedTrack.id }) queue else listOf(resolvedTrack) + queue
        val effectiveQueue = rawQueue.map(::preferOfflineTrack)
        val targetIndex = effectiveQueue.indexOfFirst { it.id == resolvedTrack.id }.coerceAtLeast(0)

        if (isAppInForegroundProvider() || PlaybackService.isForegroundRunning) {
            ensurePlaybackServiceForeground(resolvedTrack)
        }

        if (!resolvedTrack.hasDirectStream && !resolvedTrack.youtubeVideoId.isNullOrBlank()) {
            // Pause previous output without clearing Media3 items so PlaybackService remains foregrounded during resolution
            stopProgressPolling()
            _youtubeCommands.tryEmit(YouTubePlayerCommand.Pause)
            _mediaController.value?.let { mc ->
                if (mc.isPlaying || mc.playWhenReady) {
                    mc.pause()
                }
            }
            _uiState.update {
                it.copy(
                    currentTrack = resolvedTrack,
                    queue = effectiveQueue,
                    currentIndex = targetIndex,
                    playerMode = PlayerMode.SONG,
                    playbackEngine = PlaybackEngine.MEDIA3,
                    isPlaying = false,
                    isBuffering = true,
                    positionMs = 0L,
                    durationMs = resolvedTrack.durationMs,
                    playerError = null
                )
            }
            persistSessionSnapshot(force = true)

            resolvePlaybackJob = scope.launch {
                // 1. Check persisted Room offline storage BEFORE touching network (prevents startup cache miss)
                val offlineEntity = findOfflineInStorage(resolvedTrack)
                if (!isActive || activePlaybackRequestId != requestId) return@launch
                if (offlineEntity != null) {
                    val offlineTrack = resolvedTrack.copy(
                        streamUrl = offlineEntity.streamUrl,
                        videoUrl = null,
                        hasVideo = false,
                        durationMs = offlineEntity.durationMs.takeIf { it > 0L } ?: resolvedTrack.durationMs,
                        hasDirectStream = true
                    )
                    val currentQueue = _uiState.value.queue.map { q ->
                        if (q.id == offlineTrack.id) offlineTrack else preferOfflineTrack(q)
                    }
                    val controller = _mediaController.value
                    if (controller == null) {
                        pendingPlayRequest = PendingPlayRequest(requestId, offlineTrack, currentQueue, PlayerMode.SONG)
                        _uiState.update {
                            it.copy(
                                currentTrack = offlineTrack,
                                queue = currentQueue,
                                playerMode = PlayerMode.SONG,
                                playbackEngine = PlaybackEngine.MEDIA3,
                                isBuffering = true,
                                playerError = null
                            )
                        }
                    } else {
                        playMedia3Internal(controller, offlineTrack, currentQueue, PlayerMode.SONG, startPositionMs = 0L, requestId = requestId)
                    }
                    return@launch
                }

                // 2. Otherwise resolve live stream URL from repository
                if (youtubeRepository != null) {
                    val direct = withContext(Dispatchers.IO) {
                        mediaCacheProvider.acquireBackgroundTransferLocks("PulseStream:ResolveTrack").use {
                            youtubeRepository.resolveDirectStreamsForOffline(
                                track = resolvedTrack,
                                streamingQuality = latestSettings.streamingQuality,
                                preferredFormat = latestSettings.downloadFileFormat,
                                allowHlsStreamingFallback = true
                            )
                        }
                    }
                    // Strictly ignore stale completions from superseded clicks
                    if (!isActive || activePlaybackRequestId != requestId ||
                        _uiState.value.currentTrack?.id != resolvedTrack.id
                    ) {
                        return@launch
                    }

                    if (direct != null && direct.audioUrl.startsWith("http")) {
                        val ytId = resolvedTrack.youtubeVideoId.orEmpty()
                        resolvedStreamCache[ytId] = CachedDirectUrl(
                            audioUrl = direct.audioUrl,
                            userAgent = direct.userAgent,
                            durationMs = direct.durationMs,
                            cachedAtMs = System.currentTimeMillis()
                        )
                        mediaCacheProvider.registerStreamUserAgent(direct.audioUrl, direct.userAgent)
                        val directTrack = resolvedTrack.copy(
                            streamUrl = direct.audioUrl,
                            videoUrl = null,
                            hasVideo = false,
                            durationMs = direct.durationMs.takeIf { it > 0L } ?: resolvedTrack.durationMs,
                            hasDirectStream = true
                        )
                        val currentQueue = _uiState.value.queue.map { q ->
                            if (q.id == directTrack.id) directTrack else preferOfflineTrack(q)
                        }
                        val controller = _mediaController.value
                        if (controller == null) {
                            pendingPlayRequest = PendingPlayRequest(requestId, directTrack, currentQueue, PlayerMode.SONG)
                            _uiState.update {
                                it.copy(
                                    currentTrack = directTrack,
                                    queue = currentQueue,
                                    playerMode = PlayerMode.SONG,
                                    playbackEngine = PlaybackEngine.MEDIA3,
                                    isBuffering = true,
                                    playerError = null
                                )
                            }
                        } else {
                            playMedia3Internal(controller, directTrack, currentQueue, PlayerMode.SONG, startPositionMs = 0L, requestId = requestId)
                        }
                    } else {
                        val diag = youtubeRepository.getLastStreamResolutionDiagnostic()
                        handleUnresolvedMedia3Fallback(
                            track = resolvedTrack,
                            ytId = resolvedTrack.youtubeVideoId.orEmpty(),
                            errorMessage = diag ?: "Audio stream unavailable. Check connection and try again.",
                            requestId = requestId
                        )
                    }
                } else {
                    startYouTubeIframeFallback(resolvedTrack, effectiveQueue, targetIndex, requestId)
                }
            }
            return
        }

        val controller = _mediaController.value
        if (controller == null) {
            pendingPlayRequest = PendingPlayRequest(requestId, resolvedTrack, effectiveQueue, PlayerMode.SONG)
            _uiState.update {
                it.copy(
                    currentTrack = resolvedTrack,
                    queue = effectiveQueue,
                    currentIndex = targetIndex,
                    playerMode = PlayerMode.SONG,
                    playbackEngine = PlaybackEngine.MEDIA3,
                    isBuffering = true,
                    playerError = null
                )
            }
            return
        }
        playMedia3Internal(controller, resolvedTrack, effectiveQueue, PlayerMode.SONG, startPositionMs = 0L, requestId = requestId)
    }

    private fun startYouTubeIframeFallback(
        track: MediaTrack,
        queue: List<MediaTrack>,
        targetIndex: Int,
        requestId: Long
    ) {
        if (activePlaybackRequestId != requestId) return
        youtubeIframeRequestId = requestId
        stopProgressPolling()
        _mediaController.value?.let { mc ->
            mc.pause()
            mc.clearMediaItems()
        }
        pendingPlayRequest = null
        _uiState.update {
            it.copy(
                currentTrack = track,
                queue = queue,
                currentIndex = targetIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0)),
                playerMode = PlayerMode.SONG,
                playbackEngine = PlaybackEngine.YOUTUBE_IFRAME,
                isPlaying = false,
                isBuffering = true,
                positionMs = 0L,
                durationMs = track.durationMs,
                playerError = null
            )
        }
        _youtubeCommands.tryEmit(YouTubePlayerCommand.Play)
        persistSessionSnapshot(force = true)
    }

    private fun playMedia3Internal(
        controller: MediaController,
        track: MediaTrack,
        queue: List<MediaTrack>,
        mode: PlayerMode,
        startPositionMs: Long,
        requestId: Long
    ) {
        if (activePlaybackRequestId != requestId) return
        val targetIndex = queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val mediaItems = queue.map { item -> buildMediaItem(item, PlayerMode.SONG) }

        controller.repeatMode = _uiState.value.repeatMode
        controller.shuffleModeEnabled = _uiState.value.shuffleEnabled
        controller.setMediaItems(mediaItems, targetIndex, startPositionMs)
        controller.prepare()
        controller.play()

        val isOfflineLocal = track.streamUrl.startsWith("file://", ignoreCase = true)
        _uiState.update {
            it.copy(
                currentTrack = track,
                queue = queue,
                currentIndex = targetIndex,
                playerMode = PlayerMode.SONG,
                playbackEngine = PlaybackEngine.MEDIA3,
                isPlaying = true,
                isBuffering = !isOfflineLocal,
                positionMs = startPositionMs,
                durationMs = track.durationMs,
                playerError = null
            )
        }
        if (!isOfflineLocal) {
            preResolveUpcomingTracks(queue, targetIndex)
        }
        maybeExtendRadioQueueIfNeeded(targetIndex, queue)
        persistSessionSnapshot(force = true)
    }

    fun switchPlayerMode(mode: PlayerMode) {
        // Video playback mode is intentionally removed; always keep Song/Thumbnail audio mode.
        _uiState.update { it.copy(playerMode = PlayerMode.SONG) }
    }

    fun togglePlayPause() {
        val state = _uiState.value
        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            if (state.isPlaying) {
                _youtubeCommands.tryEmit(YouTubePlayerCommand.Pause)
                _uiState.update { it.copy(isPlaying = false) }
            } else {
                _youtubeCommands.tryEmit(YouTubePlayerCommand.Play)
            }
            return
        }
        val controller = _mediaController.value ?: return
        if (controller.isPlaying) {
            controller.pause()
        } else {
            ensurePlaybackServiceForeground(state.currentTrack)
            if (controller.playbackState == Player.STATE_IDLE && _uiState.value.currentTrack != null) {
                controller.prepare()
            }
            controller.play()
        }
    }

    fun pauseYouTubeIfActive() {
        if (_uiState.value.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            _youtubeCommands.tryEmit(YouTubePlayerCommand.Pause)
            _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
            persistSessionSnapshot(force = true)
        }
    }

    fun pauseAllFromTaskClear() {
        persistSessionSnapshot(force = true)
        stopProgressPolling()
        _youtubeCommands.tryEmit(YouTubePlayerCommand.Pause)
        _mediaController.value?.let { mc ->
            mc.pause()
            mc.stop()
        }
        _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
    }

    fun seekTo(positionMs: Long) {
        val state = _uiState.value
        val clamped = positionMs.coerceIn(0L, state.durationMs.coerceAtLeast(positionMs))
        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            _uiState.update { it.copy(positionMs = clamped) }
            _youtubeCommands.tryEmit(YouTubePlayerCommand.SeekTo(clamped / 1000f))
            persistSessionSnapshot(force = true)
            return
        }
        val controller = _mediaController.value ?: return
        controller.seekTo(clamped)
        _uiState.update { it.copy(positionMs = clamped) }
        persistSessionSnapshot(force = true)
    }

    fun seekRelative(deltaMs: Long) {
        val state = _uiState.value
        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            val dur = state.durationMs.coerceAtLeast(1L)
            val target = (state.positionMs + deltaMs).coerceIn(0L, dur)
            _uiState.update { it.copy(positionMs = target) }
            _youtubeCommands.tryEmit(YouTubePlayerCommand.SeekTo(target / 1000f))
            return
        }
        val controller = _mediaController.value ?: return
        val dur = controller.duration.takeIf { it > 0 } ?: state.durationMs
        val target = (controller.currentPosition + deltaMs).coerceIn(0L, dur.coerceAtLeast(0L))
        controller.seekTo(target)
        _uiState.update { it.copy(positionMs = target) }
    }

    fun skipToNext(fromAutoEnd: Boolean = false) {
        val state = _uiState.value
        val queue = state.queue
        if (queue.isEmpty()) return

        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            val nextIdx = resolveNextIndex(state, fromAutoEnd)
            if (nextIdx != null && nextIdx in queue.indices) {
                playTrack(queue[nextIdx], queue, PlayerMode.SONG)
            } else {
                _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
            }
            return
        }

        val controller = _mediaController.value ?: return
        val nextIdx = resolveNextIndex(state, fromAutoEnd)
        if (nextIdx != null && nextIdx in queue.indices) {
            if (nextIdx == state.currentIndex && queue.size == 1) {
                controller.seekTo(0L)
                controller.play()
            } else {
                controller.seekToDefaultPosition(nextIdx)
                controller.play()
            }
        } else if (controller.hasNextMediaItem()) {
            controller.seekToNextMediaItem()
            controller.play()
        }
    }

    fun skipToPrevious() {
        val state = _uiState.value
        val queue = state.queue
        if (queue.isEmpty()) return

        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            if (state.positionMs > 3000L) {
                seekTo(0L)
            } else {
                val prevIdx = if (state.currentIndex > 0) state.currentIndex - 1
                else if (state.repeatMode == Player.REPEAT_MODE_ALL) queue.lastIndex
                else 0
                if (prevIdx in queue.indices) {
                    playTrack(queue[prevIdx], queue, PlayerMode.SONG)
                }
            }
            return
        }

        val controller = _mediaController.value ?: return
        if (controller.currentPosition > 3000L) {
            controller.seekTo(0L)
        } else if (controller.hasPreviousMediaItem()) {
            controller.seekToPreviousMediaItem()
            controller.play()
        } else {
            controller.seekTo(0L)
        }
    }

    fun skipToQueueIndex(index: Int) {
        val state = _uiState.value
        val queue = state.queue
        if (index !in queue.indices) return
        val target = queue[index]
        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            playTrack(target, queue, PlayerMode.SONG)
            return
        }
        val controller = _mediaController.value ?: return
        controller.seekToDefaultPosition(index)
        controller.play()
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val state = _uiState.value
        val queue = state.queue
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return

        val reordered = moveItemInList(queue, fromIndex, toIndex)
        val updatedCurrentIdx = adjustIndexAfterMove(state.currentIndex, fromIndex, toIndex)
        val updatedTrack = reordered.getOrNull(updatedCurrentIdx) ?: state.currentTrack

        _uiState.update {
            it.copy(
                queue = reordered,
                currentIndex = updatedCurrentIdx,
                currentTrack = updatedTrack
            )
        }
        if (state.playbackEngine == PlaybackEngine.MEDIA3) {
            val controller = _mediaController.value
            if (controller != null &&
                fromIndex in 0 until controller.mediaItemCount &&
                toIndex in 0 until controller.mediaItemCount
            ) {
                controller.moveMediaItem(fromIndex, toIndex)
            }
        }
        persistSessionSnapshot(force = true)
    }

    fun removeQueueItem(index: Int) {
        val state = _uiState.value
        val queue = state.queue
        if (index !in queue.indices || queue.size <= 1) return

        val removedWasCurrent = (index == state.currentIndex)
        val updatedQueue = queue.toMutableList().apply { removeAt(index) }
        val newCurrentIdx = adjustIndexAfterRemoval(state.currentIndex, index, updatedQueue.size)

        if (state.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
            if (removedWasCurrent) {
                playTrack(updatedQueue[newCurrentIdx], updatedQueue, PlayerMode.SONG)
            } else {
                _uiState.update {
                    it.copy(
                        queue = updatedQueue,
                        currentIndex = newCurrentIdx,
                        currentTrack = updatedQueue.getOrNull(newCurrentIdx)
                    )
                }
            }
            return
        }

        val controller = _mediaController.value
        if (controller != null && index in 0 until controller.mediaItemCount) {
            controller.removeMediaItem(index)
        }
        val nextTrack = updatedQueue.getOrNull(newCurrentIdx)
        _uiState.update {
            it.copy(
                queue = updatedQueue,
                currentIndex = newCurrentIdx,
                currentTrack = nextTrack
            )
        }
        persistSessionSnapshot(force = true)
    }

    fun appendRadioQueueIfCurrent(anchorTrackId: String, radioTracks: List<MediaTrack>) {
        if (radioTracks.isEmpty()) return
        val state = _uiState.value
        if (state.currentTrack?.id != anchorTrackId) return
        val existingIds = state.queue.map { it.id }.toSet()
        val additions = radioTracks.filter { it.id !in existingIds }
        if (additions.isEmpty()) return
        val updatedQueue = state.queue + additions
        _uiState.update { it.copy(queue = updatedQueue) }
        if (state.playbackEngine == PlaybackEngine.MEDIA3) {
            val controller = _mediaController.value ?: return
            controller.addMediaItems(additions.map { buildMediaItem(it, PlayerMode.SONG) })
        }
    }

    fun replaceUpcomingWithRadio(anchorTrackId: String, radioTracks: List<MediaTrack>) {
        if (radioTracks.isEmpty()) return
        val state = _uiState.value
        val cur = state.currentTrack ?: return
        if (cur.id != anchorTrackId) return
        val radioAdditions = radioTracks.filter { it.id != anchorTrackId }.distinctBy { it.id }
        if (radioAdditions.isEmpty()) return
        val updatedQueue = listOf(cur) + radioAdditions
        _uiState.update { it.copy(queue = updatedQueue, currentIndex = 0) }
        if (state.playbackEngine == PlaybackEngine.MEDIA3) {
            val controller = _mediaController.value ?: return
            if (controller.mediaItemCount > 1) {
                controller.removeMediaItems(1, controller.mediaItemCount)
            }
            controller.addMediaItems(radioAdditions.map { buildMediaItem(it, PlayerMode.SONG) })
        }
    }

    fun playNext(track: MediaTrack) {
        val resolved = preferOfflineTrack(track)
        val state = _uiState.value
        val current = state.currentTrack
        if (current == null || state.queue.isEmpty()) {
            playTrack(resolved, listOf(resolved), PlayerMode.SONG)
            return
        }
        if (current.id == resolved.id) return

        val currentIdx = state.currentIndex.coerceIn(0, state.queue.lastIndex)
        val newQueue = state.queue.toMutableList()
        val existingIdx = newQueue.indexOfFirst { it.id == resolved.id }
        var adjustedCurrentIdx = currentIdx
        if (existingIdx >= 0) {
            newQueue.removeAt(existingIdx)
            if (existingIdx < adjustedCurrentIdx) {
                adjustedCurrentIdx--
            }
        }
        val insertIdx = (adjustedCurrentIdx + 1).coerceIn(0, newQueue.size)
        newQueue.add(insertIdx, resolved)

        _uiState.update { it.copy(queue = newQueue, currentIndex = adjustedCurrentIdx) }
        if (state.playbackEngine == PlaybackEngine.MEDIA3) {
            val controller = _mediaController.value ?: return
            if (existingIdx in 0 until controller.mediaItemCount) {
                controller.removeMediaItem(existingIdx)
            }
            val safeInsert = insertIdx.coerceIn(0, controller.mediaItemCount)
            controller.addMediaItem(safeInsert, buildMediaItem(resolved, PlayerMode.SONG))
        }
    }

    fun enqueueTrack(track: MediaTrack) {
        val resolved = preferOfflineTrack(track)
        val state = _uiState.value
        if (state.currentTrack == null || state.queue.isEmpty()) {
            playTrack(resolved, listOf(resolved), PlayerMode.SONG)
            return
        }
        val newQueue = state.queue + resolved
        _uiState.update { it.copy(queue = newQueue) }
        if (state.playbackEngine == PlaybackEngine.MEDIA3) {
            val controller = _mediaController.value ?: return
            controller.addMediaItem(buildMediaItem(resolved, PlayerMode.SONG))
        }
    }

    private fun resolveNextIndex(state: PlaybackUiState, fromAutoEnd: Boolean): Int? {
        val queue = state.queue
        if (queue.isEmpty()) return null
        if (fromAutoEnd && state.repeatMode == Player.REPEAT_MODE_ONE) {
            return state.currentIndex.coerceIn(0, queue.lastIndex)
        }
        if (state.shuffleEnabled && queue.size > 1) {
            val candidates = queue.indices.filter { it != state.currentIndex }
            return candidates.random()
        }
        val next = state.currentIndex + 1
        return when {
            next < queue.size -> next
            state.repeatMode == Player.REPEAT_MODE_ALL -> 0
            state.repeatMode == Player.REPEAT_MODE_ONE -> state.currentIndex.coerceIn(0, queue.lastIndex)
            !fromAutoEnd -> 0
            else -> null
        }
    }

    fun toggleShuffle() {
        val newVal = !_uiState.value.shuffleEnabled
        _uiState.update { it.copy(shuffleEnabled = newVal) }
        _mediaController.value?.shuffleModeEnabled = newVal
    }

    fun cycleRepeatMode() {
        val nextRepeat = nextRepeatModeValue(_uiState.value.repeatMode)
        _uiState.update { it.copy(repeatMode = nextRepeat) }
        _mediaController.value?.repeatMode = nextRepeat
        val msg = when (nextRepeat) {
            Player.REPEAT_MODE_ONE -> "Loop: Current song"
            Player.REPEAT_MODE_ALL -> "Loop: Queue"
            else -> "Loop: Off"
        }
        _playerNotices.tryEmit(msg)
    }

    fun onYouTubeReady() {
        if (_uiState.value.playbackEngine != PlaybackEngine.YOUTUBE_IFRAME ||
            youtubeIframeRequestId != activePlaybackRequestId
        ) return
        _uiState.update { it.copy(isBuffering = false, playerError = null) }
        _youtubeCommands.tryEmit(YouTubePlayerCommand.Play)
    }

    fun onYouTubeStateChanged(isPlaying: Boolean, isBuffering: Boolean, ended: Boolean) {
        if (_uiState.value.playbackEngine != PlaybackEngine.YOUTUBE_IFRAME ||
            youtubeIframeRequestId != activePlaybackRequestId
        ) return
        if (isPlaying) {
            consecutiveYoutubeErrors = 0
        }
        _uiState.update {
            it.copy(
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                playerError = if (isPlaying) null else it.playerError
            )
        }
        if (!isPlaying && !isBuffering) {
            persistSessionSnapshot(force = true)
        }
        if (ended) {
            val state = _uiState.value
            when {
                state.sleepTimer.activeOption == SleepTimerOption.END_OF_TRACK -> {
                    cancelSleepTimer()
                    _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
                }
                state.repeatMode == Player.REPEAT_MODE_ONE ||
                    (state.repeatMode == Player.REPEAT_MODE_ALL && state.queue.size <= 1) -> {
                    _uiState.update { it.copy(positionMs = 0L, isPlaying = true, isBuffering = false) }
                    _youtubeCommands.tryEmit(YouTubePlayerCommand.SeekTo(0f))
                    _youtubeCommands.tryEmit(YouTubePlayerCommand.Play)
                }
                else -> skipToNext(fromAutoEnd = true)
            }
        }
    }

    fun onYouTubeProgress(positionMs: Long, durationMs: Long) {
        if (_uiState.value.playbackEngine != PlaybackEngine.YOUTUBE_IFRAME ||
            youtubeIframeRequestId != activePlaybackRequestId
        ) return
        _uiState.update { state ->
            state.copy(
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = if (durationMs > 0L) durationMs else state.durationMs
            )
        }
        persistSessionSnapshot(force = false)
    }

    fun onYouTubeError(code: Int, message: String) {
        if (_uiState.value.playbackEngine != PlaybackEngine.YOUTUBE_IFRAME ||
            youtubeIframeRequestId != activePlaybackRequestId
        ) return
        val state = _uiState.value
        val isEmbedRestriction = code == 101 || code == 150 || code == 152 || code == 153
        if (isEmbedRestriction && state.queue.size > 1 && consecutiveYoutubeErrors < 3) {
            consecutiveYoutubeErrors++
            val nextIdx = resolveNextIndex(state, fromAutoEnd = false)
            if (nextIdx != null && nextIdx in state.queue.indices && nextIdx != state.currentIndex) {
                _playerNotices.tryEmit("Track restricted by label — playing next track")
                playTrackInternalFromAutoSkip(state.queue[nextIdx], state.queue, state.playerMode)
                return
            }
        }
        _uiState.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                playerError = message
            )
        }
    }

    private fun playTrackInternalFromAutoSkip(
        track: MediaTrack,
        queue: List<MediaTrack>,
        mode: PlayerMode
    ) {
        val prevErrors = consecutiveYoutubeErrors
        playTrack(track, queue, mode)
        consecutiveYoutubeErrors = prevErrors
    }

    fun onYouTubeDetached() {
        if (_uiState.value.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME &&
            youtubeIframeRequestId == activePlaybackRequestId
        ) {
            _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
        }
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        if (option == SleepTimerOption.OFF) {
            _uiState.update { it.copy(sleepTimer = SleepTimerState()) }
            return
        }
        if (option == SleepTimerOption.END_OF_TRACK) {
            _uiState.update { it.copy(sleepTimer = SleepTimerState(option, 0L)) }
            return
        }
        val totalSeconds = option.minutes * 60L
        _uiState.update { it.copy(sleepTimer = SleepTimerState(option, totalSeconds)) }
        sleepTimerJob = scope.launch {
            var remaining = totalSeconds
            while (remaining > 0 && isActive) {
                delay(1000L)
                remaining--
                _uiState.update { it.copy(sleepTimer = SleepTimerState(option, remaining)) }
            }
            if (isActive && remaining <= 0) {
                _mediaController.value?.pause()
                if (_uiState.value.playbackEngine == PlaybackEngine.YOUTUBE_IFRAME) {
                    _youtubeCommands.tryEmit(YouTubePlayerCommand.Pause)
                }
                _uiState.update { it.copy(isPlaying = false, sleepTimer = SleepTimerState()) }
            }
        }
    }

    fun cancelSleepTimer() = setSleepTimer(SleepTimerOption.OFF)

    fun downloadTrackOffline(track: MediaTrack) {
        if (activeDownloads.containsKey(track.id)) return
        if (findOfflineInMemory(track) != null) {
            _playerNotices.tryEmit("\"${track.title}\" is already downloaded offline")
            return
        }

        val job = scope.launch(Dispatchers.IO) {
            try {
                if (findOfflineInStorage(track) != null) {
                    _playerNotices.tryEmit("\"${track.title}\" is already downloaded offline")
                    return@launch
                }

                cachedTrackDao.upsert(
                    CachedTrackEntity(
                        trackId = track.id,
                        title = track.title,
                        artist = track.artist,
                        albumOrChannel = track.albumOrChannel,
                        thumbnailUrl = track.thumbnailUrl,
                        streamUrl = track.withoutEphemeralDirectUrl().streamUrl,
                        videoUrl = track.videoUrl,
                        durationMs = track.durationMs,
                        hasVideo = track.hasVideo,
                        cachedBytes = 0L,
                        totalBytes = 100L,
                        downloadStatus = DownloadStatus.DOWNLOADING.name
                    )
                )

                val preferredFormat = latestSettings.downloadFileFormat
                val preferredQuality = latestSettings.streamingQuality
                val ytId = track.youtubeVideoId?.trim().orEmpty()

                val failedUrls = mutableSetOf<String>()
                var audioBytes = 0L
                var audioTotal = 1L
                var resolvedDuration = track.durationMs
                var userAgent: String? = null
                var candidateVideoUrl: String? = track.videoUrl
                var downloadedAudioFile: java.io.File? = null
                var lastDownloadError: Throwable? = null
                var lastResolutionDiagnostic: String? = null

                for (attempt in 1..2) {
                    if (!isActive) throw CancellationException()
                    if (attempt > 1) delay(computeRetryBackoffMs(attempt - 1))

                    val resolvedStreams = youtubeRepository?.resolveDirectStreamsForOffline(
                        track = if (attempt == 1) track else track.withoutEphemeralDirectUrl(),
                        streamingQuality = preferredQuality,
                        preferredFormat = preferredFormat,
                        forceRefresh = ytId.isNotBlank() || attempt > 1,
                        excludeUrls = failedUrls,
                        allowHlsStreamingFallback = false
                    )
                    if (resolvedStreams == null) {
                        lastResolutionDiagnostic = youtubeRepository?.getLastStreamResolutionDiagnostic()
                    }
                    val resolvedCandidate = resolvedStreams?.audioUrl?.takeIf {
                        isDirectDownloadableAudioUrl(it) && it !in failedUrls
                    }
                    val fallbackCandidate = track.streamUrl.takeIf {
                        track.hasDirectStream &&
                            isDirectDownloadableAudioUrl(it) &&
                            it !in failedUrls
                    }
                    val downloadAudioUrl = resolvedCandidate ?: fallbackCandidate
                    if (downloadAudioUrl.isNullOrBlank()) {
                        break
                    }

                    userAgent = resolvedStreams?.userAgent
                    resolvedDuration = resolvedStreams?.durationMs?.takeIf { it > 0L } ?: resolvedDuration
                    candidateVideoUrl = resolvedStreams?.videoUrl?.takeIf { isDirectDownloadableAudioUrl(it) } ?: candidateVideoUrl

                    try {
                        downloadedAudioFile = mediaCacheProvider.downloadToOfflineFile(
                            trackId = track.id,
                            mediaKind = "audio",
                            url = downloadAudioUrl,
                            userAgent = userAgent,
                            preferredFormat = preferredFormat,
                            onProgress = { cached, total ->
                                audioBytes = cached
                                audioTotal = total
                                runCatching {
                                    cachedTrackDao.updateProgress(
                                        trackId = track.id,
                                        cachedBytes = cached,
                                        totalBytes = maxOf(total, cached),
                                        status = DownloadStatus.DOWNLOADING.name
                                    )
                                }
                            },
                            isCancelled = { !isActive }
                        )
                        lastDownloadError = null
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: InterruptedException) {
                        throw CancellationException("Download cancelled")
                    } catch (e: HttpStatusIOException) {
                        Log.e(TAG, "Download HTTP ${e.statusCode} for ${track.title}: ${e.message}", e)
                        lastDownloadError = e
                        failedUrls.add(downloadAudioUrl)
                        mediaCacheProvider.removeOfflineFiles(track.id)
                        if (ytId.isNotBlank()) resolvedStreamCache.remove(ytId)
                    } catch (e: IOException) {
                        Log.e(TAG, "Download IO error for ${track.title}: ${e.message}", e)
                        lastDownloadError = e
                        failedUrls.add(downloadAudioUrl)
                        mediaCacheProvider.removeOfflineFiles(track.id)
                        if (ytId.isNotBlank()) resolvedStreamCache.remove(ytId)
                    } catch (e: IllegalArgumentException) {
                        Log.e(TAG, "Invalid download URL for ${track.title}: ${e.message}", e)
                        lastDownloadError = e
                        failedUrls.add(downloadAudioUrl)
                    }
                }

                val audioFile = downloadedAudioFile
                if (audioFile == null) {
                    val failureDetail = formatDownloadFailureMessage(
                        error = lastDownloadError,
                        resolutionDiagnostic = lastResolutionDiagnostic ?: youtubeRepository?.getLastStreamResolutionDiagnostic()
                    )
                    Log.e(TAG, "Offline download failed for ${track.title}: $failureDetail", lastDownloadError)
                    cachedTrackDao.updateProgress(
                        trackId = track.id,
                        cachedBytes = 0L,
                        totalBytes = 0L,
                        status = DownloadStatus.FAILED.name
                    )
                    _playerNotices.tryEmit("Download failed for \"${track.title}\": $failureDetail")
                    return@launch
                }

                var videoFileUri: String? = null
                var videoBytes = 0L
                var videoTotal = 0L
                if (!candidateVideoUrl.isNullOrBlank() && isDirectDownloadableAudioUrl(candidateVideoUrl)) {
                    val vFile = runCatching {
                        mediaCacheProvider.downloadToOfflineFile(
                            trackId = track.id,
                            mediaKind = "video",
                            url = candidateVideoUrl,
                            userAgent = userAgent,
                            onProgress = { cached, total ->
                                videoBytes = cached
                                videoTotal = total
                            },
                            isCancelled = { !isActive }
                        )
                    }.getOrNull()
                    if (vFile != null && vFile.exists() && vFile.length() > 0L) {
                        videoFileUri = Uri.fromFile(vFile).toString()
                    }
                }

                val localAudioUri = Uri.fromFile(audioFile).toString()
                val finalCached = maxOf(audioBytes + videoBytes, audioFile.length())
                val finalTotal = maxOf(audioTotal + videoTotal, finalCached)

                val completedEntity = CachedTrackEntity(
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                    albumOrChannel = track.albumOrChannel,
                    thumbnailUrl = track.thumbnailUrl,
                    streamUrl = localAudioUri,
                    videoUrl = videoFileUri,
                    durationMs = resolvedDuration,
                    hasVideo = videoFileUri != null,
                    cachedBytes = finalCached,
                    totalBytes = finalTotal,
                    downloadStatus = DownloadStatus.COMPLETED.name
                )
                cachedTrackDao.upsert(completedEntity)
                completedOfflineMap = completedOfflineMap + (track.id to completedEntity)
                _playerNotices.tryEmit("\"${track.title}\" saved offline")
            } catch (e: CancellationException) {
                mediaCacheProvider.removeOfflineFiles(track.id)
                cachedTrackDao.deleteById(track.id)
                throw e
            } catch (e: Exception) {
                val failureDetail = formatDownloadFailureMessage(
                    error = e,
                    resolutionDiagnostic = youtubeRepository?.getLastStreamResolutionDiagnostic()
                )
                Log.e(TAG, "Offline download failed for ${track.title}: $failureDetail", e)
                mediaCacheProvider.removeOfflineFiles(track.id)
                cachedTrackDao.updateProgress(
                    trackId = track.id,
                    cachedBytes = 0L,
                    totalBytes = 0L,
                    status = DownloadStatus.FAILED.name
                )
                _playerNotices.tryEmit("Download failed for \"${track.title}\": $failureDetail")
            } finally {
                activeDownloads.remove(track.id)
            }
        }
        activeDownloads[track.id] = job
    }

    fun removeOfflineDownload(track: MediaTrack) {
        activeDownloads.remove(track.id)?.cancel()
        scope.launch(Dispatchers.IO) {
            val existing = cachedTrackDao.getById(track.id)
            existing?.streamUrl?.let { mediaCacheProvider.removeUrlFromCache(it) }
            existing?.videoUrl?.let { mediaCacheProvider.removeUrlFromCache(it) }
            mediaCacheProvider.removeOfflineFiles(track.id)
            mediaCacheProvider.removeUrlFromCache(track.streamUrl)
            track.videoUrl?.let { mediaCacheProvider.removeUrlFromCache(it) }
            cachedTrackDao.deleteById(track.id)
        }
    }

    fun clearAllCache() {
        activeDownloads.values.forEach { it.cancel() }
        activeDownloads.clear()
        scope.launch(Dispatchers.IO) {
            mediaCacheProvider.clearAllCache()
            cachedTrackDao.clearAll()
        }
    }

    private fun persistSessionSnapshot(force: Boolean = false) {
        val store = preferencesStore ?: return
        if (!latestSettings.restoreLastPlaybackSession) return
        val state = _uiState.value
        val track = state.currentTrack ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastSavedSessionTimestampMs < 4000L) return
        lastSavedSessionTimestampMs = now
        val snapshot = LastPlaybackSession(
            track = track.withoutEphemeralDirectUrl(),
            queue = state.queue.take(25).map { it.withoutEphemeralDirectUrl() },
            positionMs = state.positionMs.coerceAtLeast(0L),
            playerModeName = state.playerMode.name
        )
        scope.launch(Dispatchers.IO) {
            store.saveLastPlaybackSession(snapshot)
        }
    }

    private fun startProgressPolling() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val controller = _mediaController.value
                if (controller != null && _uiState.value.playbackEngine == PlaybackEngine.MEDIA3) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.takeIf { it > 0 } ?: _uiState.value.durationMs
                    _uiState.update { it.copy(positionMs = pos, durationMs = dur) }
                    persistSessionSnapshot(force = false)
                }
                delay(500L)
            }
        }
    }

    private fun stopProgressPolling() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun buildMediaItem(track: MediaTrack, mode: PlayerMode): MediaItem {
        val uri = if (mode == PlayerMode.VIDEO && !track.videoUrl.isNullOrBlank()) {
            track.videoUrl
        } else {
            track.streamUrl
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.albumOrChannel.ifBlank { "PulseStream" })
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsPlayable(true)
            .apply {
                if (track.thumbnailUrl.isNotBlank()) {
                    setArtworkUri(Uri.parse(track.thumbnailUrl))
                }
            }
            .build()

        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(uri)
            .setMediaMetadata(metadata)
            .apply {
                if (uri.contains(".m3u8", ignoreCase = true)) {
                    setMimeType(MimeTypes.APPLICATION_M3U8)
                }
            }
            .build()
    }

    fun release() {
        resolvePlaybackJob?.cancel()
        preResolveJob?.cancel()
        radioExtendJob?.cancel()
        progressJob?.cancel()
        sleepTimerJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        scope.cancel()
    }

    companion object {
        private const val TAG = "PlayerController"
        private const val DIRECT_URL_CACHE_TTL_MS = 2L * 60L * 60L * 1000L
        internal const val MAX_CONTROLLED_RETRIES = 1

        internal fun computeRetryBackoffMs(attempt: Int): Long {
            val exp = (attempt - 1).coerceIn(0, 4)
            return 1000L * (1L shl exp)
        }

        internal fun isDirectDownloadableAudioUrl(url: String): Boolean {
            val trimmed = url.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return false
            }
            val lower = trimmed.lowercase()
            return !lower.contains("youtube.com/watch") &&
                !lower.contains("youtu.be/") &&
                !lower.contains("/embed/") &&
                !lower.endsWith(".html") &&
                !lower.endsWith(".htm") &&
                !lower.contains(".m3u8")
        }

        internal fun formatDownloadFailureMessage(
            error: Throwable?,
            resolutionDiagnostic: String?
        ): String {
            return when (error) {
                is HttpStatusIOException -> {
                    val base = "HTTP ${error.statusCode}: ${error.message ?: "server rejected request"}"
                    if (!resolutionDiagnostic.isNullOrBlank()) "$base ($resolutionDiagnostic)" else base
                }
                else -> {
                    val errText = error?.message?.takeIf { it.isNotBlank() }
                        ?: error?.let { it::class.java.simpleName }
                    val diag = resolutionDiagnostic?.takeIf { it.isNotBlank() }
                    when {
                        errText != null && diag != null && !errText.contains(diag) -> "$errText ($diag)"
                        errText != null -> errText
                        diag != null -> diag
                        else -> "Unable to resolve downloadable audio stream"
                    }
                }
            }
        }

        internal fun nextRepeatModeValue(currentRepeatMode: Int): Int = when (currentRepeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }

        internal fun extractYouTubeVideoId(rawUrl: String): String? {
            if (rawUrl.isBlank()) return null
            val uri = runCatching { Uri.parse(rawUrl) }.getOrNull()
            val vParam = uri?.getQueryParameter("v")?.trim()
            if (!vParam.isNullOrBlank()) return vParam
            val match = Regex("""(?:youtube\.com/watch\?v=|youtu\.be/)([A-Za-z0-9_-]{6,})""").find(rawUrl)
            return match?.groupValues?.getOrNull(1)
        }

        internal fun <T> moveItemInList(list: List<T>, fromIndex: Int, toIndex: Int): List<T> {
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return list
            return list.toMutableList().apply {
                val moved = removeAt(fromIndex)
                add(toIndex, moved)
            }
        }

        internal fun adjustIndexAfterMove(currentIndex: Int, fromIndex: Int, toIndex: Int): Int = when {
            currentIndex == fromIndex -> toIndex
            fromIndex < currentIndex && toIndex >= currentIndex -> currentIndex - 1
            fromIndex > currentIndex && toIndex <= currentIndex -> currentIndex + 1
            else -> currentIndex
        }

        internal fun adjustIndexAfterRemoval(currentIndex: Int, removedIndex: Int, newSize: Int): Int {
            if (newSize <= 0) return -1
            return when {
                removedIndex < currentIndex -> (currentIndex - 1).coerceIn(0, newSize - 1)
                removedIndex == currentIndex -> currentIndex.coerceIn(0, newSize - 1)
                else -> currentIndex.coerceIn(0, newSize - 1)
            }
        }
    }
}
