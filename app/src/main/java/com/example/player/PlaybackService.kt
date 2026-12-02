package com.example.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import com.example.MainActivity
import com.example.PulseStreamApp
import com.example.R
import com.example.model.AppSettings
import com.example.model.DownloadStatus
import com.example.model.StreamingQuality
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaSession? = null
    private var exoPlayer: ExoPlayer? = null

    private var attachedAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null

    private var playbackWakeLock: PowerManager.WakeLock? = null
    private var playbackWifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var latestSettings: AppSettings = AppSettings()

    override fun onCreate() {
        super.onCreate()
        val app = application as PulseStreamApp
        // Ensure PlayerController and unresolvedUriResolver are wired even if OS restarts PlaybackService independently
        app.playerController
        val cacheDataSourceFactory = app.mediaCacheProvider.playbackDataSourceFactory

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this).setDataSourceFactory(cacheDataSourceFactory)
            )
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setPauseAtEndOfMediaItems(false)
            .build()

        exoPlayer = player
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyAudioEffects(audioSessionId, latestSettings)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncPlaybackLocks(app)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncPlaybackLocks(app)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncPlaybackLocks(app)
            }
        })

        val sessionActivityPendingIntent = buildContentPendingIntent()

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>
                ) = Futures.immediateFuture(mediaItems)

                override fun onPlaybackResumption(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                    val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                    serviceScope.launch(Dispatchers.IO) {
                        val session = runCatching {
                            app.widgetPreferencesStore.getLastPlaybackSession()
                        }.getOrNull()
                        if (session == null) {
                            future.setException(UnsupportedOperationException("No saved playback session"))
                            return@launch
                        }
                        val queueTracks = session.queue.ifEmpty { listOf(session.track) }
                        val items = queueTracks.map { item ->
                            val cached = runCatching { app.database.cachedTrackDao().getById(item.id) }.getOrNull()
                            val offlineUri = cached?.takeIf {
                                it.downloadStatus == DownloadStatus.COMPLETED.name &&
                                    app.mediaCacheProvider.isUrlFullyCached(it.streamUrl)
                            }?.streamUrl
                            val effectiveItem = item.withoutEphemeralDirectUrl()
                            val uri = offlineUri ?: effectiveItem.streamUrl
                            val metadata = MediaMetadata.Builder()
                                .setTitle(effectiveItem.title)
                                .setArtist(effectiveItem.artist)
                                .setAlbumTitle(effectiveItem.albumOrChannel.ifBlank { "PulseStream" })
                                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                                .setIsPlayable(true)
                                .apply {
                                    if (effectiveItem.thumbnailUrl.isNotBlank()) {
                                        setArtworkUri(Uri.parse(effectiveItem.thumbnailUrl))
                                    }
                                }
                                .build()
                            MediaItem.Builder()
                                .setMediaId(effectiveItem.id)
                                .setUri(uri)
                                .setMediaMetadata(metadata)
                                .apply {
                                    if (uri.contains(".m3u8", ignoreCase = true)) {
                                        setMimeType(MimeTypes.APPLICATION_M3U8)
                                    }
                                }
                                .build()
                        }
                        val startIdx = queueTracks.indexOfFirst { it.id == session.track.id }.coerceAtLeast(0)
                        future.set(
                            MediaSession.MediaItemsWithStartPosition(
                                items,
                                startIdx,
                                session.positionMs.coerceAtLeast(0L)
                            )
                        )
                    }
                    return future
                }
            })
            .build()

        ensureNotificationChannel()
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setNotificationId(MEDIA_NOTIFICATION_ID)
            .setChannelId(MEDIA_NOTIFICATION_CHANNEL_ID)
            .setChannelName(R.string.app_name)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_music_notification)
            }
        setMediaNotificationProvider(notificationProvider)
        mediaSession?.let { addSession(it) }

        serviceScope.launch {
            app.widgetPreferencesStore.appSettingsFlow.collect { settings ->
                latestSettings = settings
                app.mediaCacheProvider.cacheSongsEnabled = settings.cacheSongs
                applyPlayerSettings(player, settings)
            }
        }

        serviceScope.launch {
            app.playerController.uiState
                .combine(app.playerController.mediaControllerFlow) { ui, _ ->
                    ui.isPlaying || ui.isBuffering || app.playerController.isPlaybackOrResolutionActive()
                }
                .collect {
                    syncPlaybackLocks(app)
                }
        }
    }

    private fun buildContentPendingIntent(): PendingIntent {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildForegroundPlaceholderNotification(title: String, artist: String): Notification {
        ensureNotificationChannel()
        val currentMeta = exoPlayer?.currentMediaItem?.mediaMetadata
        val resolvedTitle = currentMeta?.title?.toString()?.takeIf { it.isNotBlank() }
            ?: title.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)
        val resolvedArtist = currentMeta?.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: artist.takeIf { it.isNotBlank() }
            ?: "Playing audio in background"

        return NotificationCompat.Builder(this, MEDIA_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_notification)
            .setContentTitle(resolvedTitle)
            .setContentText(resolvedArtist)
            .setContentIntent(buildContentPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                mediaSession?.let { setStyle(MediaStyleNotificationHelper.MediaStyle(it)) }
            }
            .build()
    }

    private fun promoteForegroundImmediate(title: String, artist: String, forceRefresh: Boolean = false) {
        if (isForegroundRunning && !forceRefresh) return
        val notification = buildForegroundPlaceholderNotification(title, artist)
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, MEDIA_NOTIFICATION_ID, notification, serviceType)
            isForegroundRunning = true
        }.onFailure { err ->
            Log.w(TAG, "Unable to promote PlaybackService to foreground", err)
        }
    }

    private fun shouldKeepForegroundOrLocks(app: PulseStreamApp): Boolean {
        val p = exoPlayer
        val playerActive = p != null && (
            p.isPlaying ||
                (p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.mediaItemCount > 0) ||
                p.playbackState == Player.STATE_BUFFERING
            )
        return playerActive || app.playerController.isPlaybackOrResolutionActive()
    }

    private fun syncPlaybackLocks(app: PulseStreamApp) {
        if (shouldKeepForegroundOrLocks(app)) {
            acquirePlaybackLocks()
        } else {
            releasePlaybackLocks()
        }
    }

    private fun acquirePlaybackLocks() {
        runCatching {
            if (playbackWakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                playbackWakeLock = pm?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "PulseStream:MediaPlaybackWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            if (playbackWakeLock?.isHeld == false) {
                playbackWakeLock?.acquire(MAX_WAKE_LOCK_MS)
            }
        }

        runCatching {
            if (playbackWifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                playbackWifiLock = wm?.createWifiLock(mode, "PulseStream:MediaPlaybackWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (playbackWifiLock?.isHeld == false) {
                playbackWifiLock?.acquire()
            }
        }
    }

    private fun releasePlaybackLocks() {
        runCatching {
            if (playbackWakeLock?.isHeld == true) {
                playbackWakeLock?.release()
            }
        }
        runCatching {
            if (playbackWifiLock?.isHeld == true) {
                playbackWifiLock?.release()
            }
        }
    }

    private fun applyPlayerSettings(player: ExoPlayer, settings: AppSettings) {
        runCatching {
            player.skipSilenceEnabled = settings.skipSilence
            val paramsBuilder = player.trackSelectionParameters.buildUpon()
            if (settings.streamingQuality == StreamingQuality.LOW) {
                paramsBuilder
                    .setMaxAudioBitrate(96_000)
                    .setMaxVideoBitrate(500_000)
                    .setMaxVideoSize(640, 360)
            } else {
                paramsBuilder
                    .setMaxAudioBitrate(Int.MAX_VALUE)
                    .setMaxVideoBitrate(Int.MAX_VALUE)
                    .clearVideoSizeConstraints()
            }
            player.trackSelectionParameters = paramsBuilder.build()
        }.onFailure { err ->
            Log.w(TAG, "Unable to apply player parameters", err)
        }

        applyAudioEffects(player.audioSessionId, settings)
    }

    private fun applyAudioEffects(audioSessionId: Int, settings: AppSettings) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) return

        if (attachedAudioSessionId != audioSessionId) {
            releaseAudioEffects()
            attachedAudioSessionId = audioSessionId
        }

        runCatching {
            if (settings.loudnessNormalization || loudnessEnhancer != null) {
                val enhancer = loudnessEnhancer ?: LoudnessEnhancer(audioSessionId).also {
                    loudnessEnhancer = it
                }
                enhancer.setTargetGain(if (settings.loudnessNormalization) NORMALIZATION_GAIN_MB else 0)
                enhancer.enabled = settings.loudnessNormalization
            }
        }.onFailure { err ->
            Log.w(TAG, "LoudnessEnhancer unavailable on this device", err)
        }

        runCatching {
            if (settings.equalizerEnabled || equalizer != null) {
                val eq = equalizer ?: Equalizer(0, audioSessionId).also {
                    equalizer = it
                }
                eq.enabled = settings.equalizerEnabled
                val bands = eq.numberOfBands.toInt().coerceAtMost(5)
                val range = eq.bandLevelRange
                val minLevel = range[0].toInt()
                val maxLevel = range[1].toInt()
                for (i in 0 until bands) {
                    val requestedMb = settings.equalizerBandsMb.getOrElse(i) { 0 }
                    val clamped = requestedMb.coerceIn(minLevel, maxLevel).toShort()
                    eq.setBandLevel(i.toShort(), clamped)
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Equalizer AudioEffect unavailable on this device", err)
        }
    }

    private fun releaseAudioEffects() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        runCatching { equalizer?.release() }
        equalizer = null
        attachedAudioSessionId = C.AUDIO_SESSION_ID_UNSET
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as PulseStreamApp
        when (intent?.action) {
            ACTION_START_PLAYBACK_FOREGROUND -> {
                val title = intent.getStringExtra(EXTRA_TRACK_TITLE).orEmpty()
                val artist = intent.getStringExtra(EXTRA_TRACK_ARTIST).orEmpty()
                promoteForegroundImmediate(title, artist)
                acquirePlaybackLocks()
            }
            ACTION_STOP_PLAYBACK_FOREGROUND -> {
                exoPlayer?.playWhenReady = false
                exoPlayer?.pause()
                isForegroundRunning = false
                releasePlaybackLocks()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        syncPlaybackLocks(app)
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val app = application as PulseStreamApp
        val keepForeground = startInForegroundRequired || shouldKeepForegroundOrLocks(app)
        syncPlaybackLocks(app)
        val player = session.player
        if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE) {
            if (keepForeground) {
                val curTrack = app.playerController.uiState.value.currentTrack
                promoteForegroundImmediate(
                    title = curTrack?.title.orEmpty(),
                    artist = curTrack?.artist.orEmpty()
                )
            }
            return
        }
        if (!isSessionAdded(session)) {
            addSession(session)
        }
        runCatching {
            super.onUpdateNotification(session, keepForeground)
        }.onFailure { err ->
            Log.w(TAG, "onUpdateNotification warning: ${err.localizedMessage}")
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    internal fun playerForTesting(): Player? = exoPlayer

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val app = application as PulseStreamApp
        if (latestSettings.stopMusicOnTaskClear) {
            app.playerController.pauseAllFromTaskClear()
            player?.playWhenReady = false
            player?.stop()
            isForegroundRunning = false
            releasePlaybackLocks()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            val active = (player != null &&
                (player.playWhenReady || player.isPlaying || player.playbackState == Player.STATE_BUFFERING) &&
                player.mediaItemCount > 0) ||
                app.playerController.isPlaybackOrResolutionActive()
            if (!active) {
                isForegroundRunning = false
                releasePlaybackLocks()
                stopSelf()
            } else {
                val curMeta = player?.currentMediaItem?.mediaMetadata
                val curTrack = app.playerController.uiState.value.currentTrack
                promoteForegroundImmediate(
                    title = curMeta?.title?.toString() ?: curTrack?.title.orEmpty(),
                    artist = curMeta?.artist?.toString() ?: curTrack?.artist.orEmpty()
                )
                syncPlaybackLocks(app)
            }
        }
    }

    override fun onDestroy() {
        isForegroundRunning = false
        releasePlaybackLocks()
        releaseAudioEffects()
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
        }
        exoPlayer = null
        mediaSession = null
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(MEDIA_NOTIFICATION_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    MEDIA_NOTIFICATION_CHANNEL_ID,
                    "Now Playing & Lock Screen Controls",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows current track artwork and media playback controls"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val MEDIA_NOTIFICATION_CHANNEL_ID = "pulsestream_media_channel"
        private const val MEDIA_NOTIFICATION_ID = DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID
        private const val NORMALIZATION_GAIN_MB = 550
        private const val MAX_WAKE_LOCK_MS = 4L * 60L * 60L * 1000L // 4 hours max safety lease

        @Volatile
        var isForegroundRunning: Boolean = false
            private set

        private const val ACTION_START_PLAYBACK_FOREGROUND = "com.example.player.action.START_PLAYBACK_FOREGROUND"
        private const val ACTION_STOP_PLAYBACK_FOREGROUND = "com.example.player.action.STOP_PLAYBACK_FOREGROUND"
        private const val EXTRA_TRACK_TITLE = "extra_track_title"
        private const val EXTRA_TRACK_ARTIST = "extra_track_artist"

        fun startForegroundForPlayback(context: Context, title: String = "", artist: String = "") {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, PlaybackService::class.java).apply {
                action = ACTION_START_PLAYBACK_FOREGROUND
                putExtra(EXTRA_TRACK_TITLE, title)
                putExtra(EXTRA_TRACK_ARTIST, artist)
            }
            runCatching {
                ContextCompat.startForegroundService(appCtx, intent)
            }.onFailure { err ->
                Log.w(TAG, "startForegroundService skipped/blocked: ${err.localizedMessage}")
            }
        }
    }
}
