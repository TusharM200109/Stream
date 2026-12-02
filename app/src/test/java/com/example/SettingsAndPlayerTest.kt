package com.example

import android.content.Context
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CachedTrackEntity
import com.example.data.local.HttpStatusIOException
import com.example.data.local.WidgetPreferencesStore
import com.example.model.AppSettings
import com.example.model.DownloadStatus
import com.example.model.PlayerMode
import com.example.model.ThemeMode
import com.example.player.PlaybackUiState
import com.example.player.PlayerController
import com.example.util.LanguageCatalog
import com.example.util.ThumbnailColorExtractor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])

class SettingsAndPlayerTest {

    @Test
    fun thumbnailColorExtractor_extractsWarmRedHueAndDarkGradient() {
        val warmCrimson = (0xFF shl 24) or (210 shl 16) or (34 shl 8) or 52
        val pixels = IntArray(64) { warmCrimson }

        val palette = ThumbnailColorExtractor.extractPaletteFromPixels(
            sourceUrl = "https://example.com/crimson.jpg",
            pixels = pixels
        )

        assertNotNull(palette)
        val p = palette!!
        assertTrue(
            "Expected warm red dominant hue, got ${p.dominantHue}",
            p.dominantHue < 25f || p.dominantHue > 335f
        )
        assertNotEquals(p.backdropTopDark, p.backdropBottomDark)
        assertNotEquals(p.accentColor, p.backdropBottomDark)
    }

    @Test
    fun thumbnailColorExtractor_extractsTealSlateHueFromCoverArt() {
        // Teal-slate tones similar to dark atmospheric cover art
        val tealSlate = (0xFF shl 24) or (54 shl 16) or (118 shl 8) or 124
        val pixels = IntArray(64) { tealSlate }

        val palette = ThumbnailColorExtractor.extractPaletteFromPixels(
            sourceUrl = "https://example.com/teal.jpg",
            pixels = pixels
        )

        assertNotNull(palette)
        val p = palette!!
        assertTrue(
            "Expected teal hue between 160..210, got ${p.dominantHue}",
            p.dominantHue in 160f..210f
        )
    }

    @Test
    fun thumbnailColorExtractor_ignoresTransparentAndEmptyInputs() {
        assertNull(ThumbnailColorExtractor.extractPaletteFromPixels("empty", IntArray(0)))
        val transparentPixels = IntArray(16) { 0x00FF0000 }
        assertNull(ThumbnailColorExtractor.extractPaletteFromPixels("transparent", transparentPixels))
    }

    @Test
    fun repeatModeCycle_cyclesOffToOneToAllToOff() {
        val afterOff = PlayerController.nextRepeatModeValue(Player.REPEAT_MODE_OFF)
        assertEquals(Player.REPEAT_MODE_ONE, afterOff)

        val afterOne = PlayerController.nextRepeatModeValue(afterOff)
        assertEquals(Player.REPEAT_MODE_ALL, afterOne)

        val afterAll = PlayerController.nextRepeatModeValue(afterOne)
        assertEquals(Player.REPEAT_MODE_OFF, afterAll)
    }

    @Test
    fun languageCatalog_includesWorldLanguagesAndResolvesApiCodes() {
        val langs = LanguageCatalog.allWorldLanguages
        assertTrue("Expected > 100 world languages, got ${langs.size}", langs.size > 100)
        assertEquals("", langs.first().code)
        assertTrue(langs.any { it.englishName.equals("Hindi", ignoreCase = true) })
        assertTrue(langs.any { it.englishName.equals("Spanish", ignoreCase = true) })
        assertTrue(langs.any { it.englishName.equals("Japanese", ignoreCase = true) })
        assertTrue(langs.any { it.englishName.equals("Arabic", ignoreCase = true) })

        assertEquals("hi", LanguageCatalog.resolveApiLanguageCode("hi-IN"))
        assertEquals("en", LanguageCatalog.resolveApiLanguageCode("en-US"))
    }

    @Test
    fun defaultPlaybackAndSettings_useSongModeDynamicThemeAndIndiaRegion() {
        val settings = AppSettings()
        assertEquals(ThemeMode.DYNAMIC, settings.themeMode)
        assertEquals("IN", settings.discoverRegionCode)
        val indiaOption = LanguageCatalog.allRegions.firstOrNull { it.code == "IN" }
        assertNotNull(indiaOption)
        assertEquals("India", indiaOption?.displayName)

        val state = PlaybackUiState()
        assertEquals(PlayerMode.SONG, state.playerMode)
        assertEquals(Player.REPEAT_MODE_OFF, state.repeatMode)
    }

    @Test
    fun widgetPreferencesStore_defaultsDiscoverRegionToIndia() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetPreferencesStore(context)
        val snapshot = store.getAppSettingsSnapshot()
        assertEquals("IN", snapshot.discoverRegionCode)
    }

    @Test
    fun lrcParser_parsesSyncedTimestampsAndFindsActiveLine() {
        val raw = """
            [ti:Test Song]
            [00:12.50] First synced line
            [00:05.00] Intro line
            [01:02.300] Chorus climax
            [00:20.00][00:45.00] Repeated hook
        """.trimIndent()

        val lines = com.example.data.remote.LrcParser.parseLrc(raw)
        assertEquals(5, lines.size)
        assertEquals(5_000L, lines[0].timestampMs)
        assertEquals("Intro line", lines[0].text)
        assertEquals(12_500L, lines[1].timestampMs)
        assertEquals(20_000L, lines[2].timestampMs)
        assertEquals("Repeated hook", lines[2].text)
        assertEquals(45_000L, lines[3].timestampMs)
        assertEquals(62_300L, lines[4].timestampMs)

        assertEquals(-1, com.example.data.remote.LrcParser.findActiveLineIndex(lines, 1_000L))
        assertEquals(0, com.example.data.remote.LrcParser.findActiveLineIndex(lines, 5_100L))
        assertEquals(2, com.example.data.remote.LrcParser.findActiveLineIndex(lines, 25_000L))
        assertEquals(4, com.example.data.remote.LrcParser.findActiveLineIndex(lines, 70_000L))
    }

    @Test
    fun lrcParser_parsesPlainLyricsWithoutTimestamps() {
        val plain = "Line one\n\n  Line two  \nLine three"
        val parsed = com.example.data.remote.LrcParser.parsePlainLyrics(plain)
        assertEquals(3, parsed.size)
        assertNull(parsed[0].timestampMs)
        assertEquals("Line two", parsed[1].text)
    }

    @Test
    fun queueReorderingAndRemoval_preserveActiveTrackIndex() {
        val items = listOf("A", "B", "C", "D")
        val moved = PlayerController.moveItemInList(items, fromIndex = 1, toIndex = 3)
        assertEquals(listOf("A", "C", "D", "B"), moved)

        // If "B" (index 1) was playing and moved to index 3, active becomes 3
        assertEquals(3, PlayerController.adjustIndexAfterMove(currentIndex = 1, fromIndex = 1, toIndex = 3))
        // If "C" (index 2) was playing and "B" moved past it (1 -> 3), active shifts down to 1
        assertEquals(1, PlayerController.adjustIndexAfterMove(currentIndex = 2, fromIndex = 1, toIndex = 3))
        // Removing an earlier item decrements current index
        assertEquals(1, PlayerController.adjustIndexAfterRemoval(currentIndex = 2, removedIndex = 0, newSize = 3))
        // Removing the last item when active clamps safely
        assertEquals(2, PlayerController.adjustIndexAfterRemoval(currentIndex = 3, removedIndex = 3, newSize = 3))
    }

    @Test
    fun extractYouTubeVideoId_handlesWatchAndShortUrls() {
        assertEquals("dQw4w9WgXcQ", PlayerController.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("abc123XYZ", PlayerController.extractYouTubeVideoId("https://youtu.be/abc123XYZ"))
        assertNull(PlayerController.extractYouTubeVideoId("https://example.com/song.mp3"))
    }

    @Test
    fun playbackRetryPolicy_isCappedToSingleControlledExponentialBackoff() {
        assertEquals(1, PlayerController.MAX_CONTROLLED_RETRIES)
        assertEquals(1000L, PlayerController.computeRetryBackoffMs(1))
        assertEquals(2000L, PlayerController.computeRetryBackoffMs(2))
    }

    @Test
    fun downloadUrlGuard_rejectsHtmlWatchEmbedAndHlsUrls() {
        assertFalse(PlayerController.isDirectDownloadableAudioUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(PlayerController.isDirectDownloadableAudioUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertFalse(PlayerController.isDirectDownloadableAudioUrl("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertFalse(PlayerController.isDirectDownloadableAudioUrl("https://example.com/player.html"))
        assertFalse(PlayerController.isDirectDownloadableAudioUrl("https://manifest.googlevideo.com/playlist/index.m3u8"))
        assertFalse(PlayerController.isDirectDownloadableAudioUrl("file:///data/user/0/app/files/audio.m4a"))

        assertTrue(PlayerController.isDirectDownloadableAudioUrl("https://rr3---sn-4g5ednsz.googlevideo.com/videoplayback?mime=audio%2Fmp4"))
        assertTrue(PlayerController.isDirectDownloadableAudioUrl("https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3"))
    }

    @Test
    fun downloadFailureDiagnostics_surfaceExactHttpStatusAndExtractorReason() {
        val httpMsg = PlayerController.formatDownloadFailureMessage(
            error = HttpStatusIOException(403, "Download failed with HTTP 403"),
            resolutionDiagnostic = "ANDROID_VR: LOGIN_REQUIRED"
        )
        assertTrue(httpMsg.contains("HTTP 403"))
        assertTrue(httpMsg.contains("LOGIN_REQUIRED"))

        val extractorOnlyMsg = PlayerController.formatDownloadFailureMessage(
            error = null,
            resolutionDiagnostic = "Only HLS (.m3u8) stream returned; no direct downloadable file URL"
        )
        assertTrue(extractorOnlyMsg.contains("HLS (.m3u8)"))
    }

    @Test
    fun cachedTrackEntity_offlineFileUriMapsAsDirectPlayableStream() {
        val entity = CachedTrackEntity(
            trackId = "yt_abc123",
            title = "Offline Song",
            artist = "Artist",
            albumOrChannel = "Album",
            thumbnailUrl = "https://example.com/art.jpg",
            streamUrl = "file:///data/user/0/com.example/files/offline_media/audio_yt_abc123.m4a",
            videoUrl = null,
            durationMs = 215_000L,
            hasVideo = false,
            downloadStatus = DownloadStatus.COMPLETED.name
        )
        val track = entity.toMediaTrack()
        assertTrue(track.hasDirectStream)
        assertTrue(track.streamUrl.startsWith("file://"))
        assertEquals("abc123", track.youtubeVideoId)
    }
}
