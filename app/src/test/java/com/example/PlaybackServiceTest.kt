package com.example

import android.app.Application
import android.app.Notification
import android.content.Intent
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MediaCacheProvider
import com.example.player.PlaybackService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackServiceTest {

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).declareActionUnbindable("androidx.media3.session.MediaSessionService")
        shadowOf(app).setBindServiceCallsOnServiceConnectedDirectly(false)
    }

    @Test
    fun `startForegroundForPlayback promotes PlaybackService to foreground immediately`() {
        val startIntent = Intent("com.example.player.action.START_PLAYBACK_FOREGROUND").apply {
            putExtra("extra_track_title", "Midnight City")
            putExtra("extra_track_artist", "M83")
        }
        val controller = Robolectric.buildService(PlaybackService::class.java, startIntent).create()
        try {
            controller.startCommand(0, 1)
            val service = controller.get()
            val shadowService = shadowOf(service)
            assertEquals(
                DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
                shadowService.lastForegroundNotificationId
            )
            val notification = shadowService.lastForegroundNotification
            assertNotNull(notification)
            assertEquals(Notification.VISIBILITY_PUBLIC, notification.visibility)
            assertEquals(R.drawable.ic_music_notification, notification.smallIcon.resId)
            assertTrue(PlaybackService.isForegroundRunning)
            assertFalse(shadowService.isForegroundStopped)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `onTaskRemoved stops service when idle`() {
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val service = controller.get()
            val shadowService = shadowOf(service)

            service.onTaskRemoved(Intent(Intent.ACTION_MAIN))

            assertTrue(shadowService.isStoppedBySelf)
            assertFalse(PlaybackService.isForegroundRunning)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `onTaskRemoved keeps service alive in foreground when playback is active`() {
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val service = controller.get()
            val player = service.playerForTesting()
            assertNotNull(player)
            player!!.setMediaItem(MediaItem.fromUri("https://example.com/audio.m4a"))
            player.playWhenReady = true
            player.prepare()

            val shadowService = shadowOf(service)
            service.onTaskRemoved(Intent(Intent.ACTION_MAIN))

            assertFalse(shadowService.isStoppedBySelf)
            assertTrue(PlaybackService.isForegroundRunning)
            assertNotNull(shadowService.lastForegroundNotification)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `mediaCacheProvider propagates HLS User-Agent across googlevideo subdomains`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val cacheProvider = MediaCacheProvider(app)
        val iosUa = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)"
        val manifestUrl = "https://manifest.googlevideo.com/api/manifest/hls_variant/source/youtube/playlist/index.m3u8"
        val segmentUrl = "https://rr3---sn-4g5ednsz.googlevideo.com/videoplayback?itag=234"

        cacheProvider.registerStreamUserAgent(manifestUrl, iosUa)

        assertEquals(iosUa, cacheProvider.lookupStreamUserAgent(Uri.parse(manifestUrl)))
        assertEquals(iosUa, cacheProvider.lookupStreamUserAgent(Uri.parse(segmentUrl)))
    }
}

