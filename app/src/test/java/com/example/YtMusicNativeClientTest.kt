package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CachedTrackEntity
import com.example.data.local.MediaCacheProvider
import com.example.data.remote.YtMusicNativeClient
import com.example.model.DownloadFileFormat
import com.example.model.DownloadStatus
import com.example.model.FavoriteTrackDoc
import com.example.model.MediaTrack
import com.example.model.StreamingQuality
import com.example.model.ThemeMode
import com.example.ui.components.parseTrackArtists
import com.example.util.LanguageCatalog
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YtMusicNativeClientTest {

    @Test
    fun `splits multi-artist credits into individual View Artist entries`() {
        val artists = parseTrackArtists("Aditya Rikhari, Ravator")
        assertEquals(listOf("Aditya Rikhari", "Ravator"), artists)

        val featArtists = parseTrackArtists("Artist One feat. Artist Two & Artist Three")
        assertEquals(listOf("Artist One", "Artist Two", "Artist Three"), featArtists)
    }

    @Test
    fun `parses ytmusicapi search, home carousel, and watch radio items accurately`() {
        val sampleJson = JSONObject(
            """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": {"videoId": "dQw4w9WgXcQ"},
                                  "thumbnail": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": {
                                        "thumbnails": [
                                          {"url": "https://lh3.googleusercontent.com/art=w60-h60-l90-rj"}
                                        ]
                                      }
                                    }
                                  },
                                  "flexColumns": [
                                    {
                                      "musicResponsiveListItemFlexColumnRenderer": {
                                        "text": {"runs": [{"text": "Midnight Resonance"}]}
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemFlexColumnRenderer": {
                                        "text": {
                                          "runs": [
                                            {"text": "Song"},
                                            {"text": " • "},
                                            {
                                              "text": "Nova Echo",
                                              "navigationEndpoint": {
                                                "browseEndpoint": {
                                                  "browseEndpointContextSupportedConfigs": {
                                                    "browseEndpointContextMusicConfig": {
                                                      "pageType": "MUSIC_PAGE_TYPE_ARTIST"
                                                    }
                                                  }
                                                }
                                              }
                                            },
                                            {"text": " • "},
                                            {
                                              "text": "Starlight LP",
                                              "navigationEndpoint": {
                                                "browseEndpoint": {
                                                  "browseEndpointContextSupportedConfigs": {
                                                    "browseEndpointContextMusicConfig": {
                                                      "pageType": "MUSIC_PAGE_TYPE_ALBUM"
                                                    }
                                                  }
                                                }
                                              }
                                            },
                                            {"text": " • "},
                                            {"text": "3:45"}
                                          ]
                                        }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "playlistPanelVideoRenderer": {
                                  "videoId": "abc123XYZ00",
                                  "title": {"runs": [{"text": "Radio Next Track"}]},
                                  "shortBylineText": {"runs": [{"text": "Luna Waves"}]},
                                  "lengthText": {"runs": [{"text": "4:10"}]},
                                  "thumbnail": {"thumbnails": [{"url": "//i.ytimg.com/vi/abc123XYZ00/hqdefault.jpg"}]}
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )

        val tracks = YtMusicNativeClient().parseInnerTubePayload(sampleJson, defaultCategory = "Search")
        assertEquals(2, tracks.size)

        val first = tracks[0]
        assertEquals("yt_dQw4w9WgXcQ", first.id)
        assertEquals("dQw4w9WgXcQ", first.youtubeVideoId)
        assertEquals("Midnight Resonance", first.title)
        assertEquals("Nova Echo", first.artist)
        assertEquals("Starlight LP", first.albumOrChannel)
        assertEquals(225_000L, first.durationMs)
        assertTrue(first.thumbnailUrl.contains("=w544-h544-"))

        val second = tracks[1]
        assertEquals("yt_abc123XYZ00", second.id)
        assertEquals("Radio Next Track", second.title)
        assertEquals("Luna Waves", second.artist)
        assertEquals(250_000L, second.durationMs)
        assertTrue(second.thumbnailUrl.startsWith("https://"))
    }

    @Test
    fun `extracts direct audio and video stream URLs from player streamingData`() {
        val playerJson = JSONObject(
            """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"lengthSeconds": "215"},
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "height": 360
                  }
                ],
                "adaptiveFormats": [
                  {
                    "itag": 251,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=251",
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "bitrate": 160000,
                    "approxDurationMs": "215000"
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 129000,
                    "approxDurationMs": "215400"
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val resolved = YtMusicNativeClient().parseStreamingData(playerJson, "TestUA")
        assertNotNull(resolved)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140", resolved!!.audioUrl)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=18", resolved.videoUrl)
        assertEquals("TestUA", resolved.userAgent)
        assertEquals(215400L, resolved.durationMs)
    }

    @Test
    fun `rejects unplayable player responses and marks local file offline tracks as direct stream`() {
        val errorJson = JSONObject("""{"playabilityStatus": {"status": "LOGIN_REQUIRED"}}""")
        assertNull(YtMusicNativeClient().parseStreamingData(errorJson, "TestUA"))

        val offlineEntity = CachedTrackEntity(
            trackId = "yt_dQw4w9WgXcQ",
            title = "Offline Track",
            artist = "Artist",
            albumOrChannel = "Album",
            thumbnailUrl = "",
            streamUrl = "file:///data/user/0/com.example/files/offline_media/audio_yt_dQw4w9WgXcQ.m4a",
            videoUrl = null,
            durationMs = 180_000L,
            hasVideo = false,
            cachedBytes = 4_200_000L,
            totalBytes = 4_200_000L,
            downloadStatus = DownloadStatus.COMPLETED.name
        )

        val track = offlineEntity.toMediaTrack()
        assertTrue(track.hasDirectStream)
        assertEquals("dQw4w9WgXcQ", track.youtubeVideoId)
    }

    @Test
    fun `respects download file format, streaming quality, theme modes, and world language catalog`() {
        val playerJson = JSONObject(
            """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"lengthSeconds": "215"},
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "height": 360
                  },
                  {
                    "itag": 22,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=22",
                    "mimeType": "video/mp4; codecs=\"avc1.64001F, mp4a.40.2\"",
                    "height": 720
                  }
                ],
                "adaptiveFormats": [
                  {
                    "itag": 251,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=251",
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "bitrate": 160000
                  },
                  {
                    "itag": 249,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=249",
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "bitrate": 64000
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 129000
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val opusHigh = YtMusicNativeClient().parseStreamingData(
            playerJson = playerJson,
            userAgent = "TestUA",
            streamingQuality = StreamingQuality.HIGH,
            preferredFormat = DownloadFileFormat.OPUS_OGG
        )
        assertNotNull(opusHigh)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=251", opusHigh!!.audioUrl)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=22", opusHigh.videoUrl)

        val opusLow = YtMusicNativeClient().parseStreamingData(
            playerJson = playerJson,
            userAgent = "TestUA",
            streamingQuality = StreamingQuality.LOW,
            preferredFormat = DownloadFileFormat.OPUS_OGG
        )
        assertNotNull(opusLow)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=249", opusLow!!.audioUrl)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=18", opusLow.videoUrl)

        assertEquals(ThemeMode.DYNAMIC, ThemeMode.fromRaw("DYNAMIC"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromRaw("SYSTEM"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromRaw("DARK"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromRaw("LIGHT"))

        val languages = LanguageCatalog.allWorldLanguages
        assertTrue(languages.size > 150)
        assertTrue(languages.any { it.code.startsWith("hi") })
        assertTrue(languages.any { it.code.startsWith("es") })
        assertTrue(languages.any { it.code.startsWith("ja") })
        assertTrue(languages.any { it.code.startsWith("ar") })
    }

    @Test
    fun `parses Piped and Invidious fallback streams and filters out m3u8 manifests`() {
        val client = YtMusicNativeClient()

        val pipedJson = JSONObject(
            """
            {
              "duration": 195,
              "audioStreams": [
                {"url": "https://cdn.example/master.m3u8", "mimeType": "application/vnd.apple.mpegurl", "bitrate": 320000},
                {"url": "https://cdn.example/audio_opus.webm", "mimeType": "audio/webm", "bitrate": 160000},
                {"url": "https://cdn.example/audio_aac.m4a", "mimeType": "audio/mp4", "bitrate": 129000}
              ],
              "videoStreams": [
                {"url": "https://cdn.example/video_720.mp4", "videoOnly": false}
              ]
            }
            """.trimIndent()
        )
        val pipedM4a = client.parsePipedStreamsJson(
            pipedJson = pipedJson,
            streamingQuality = StreamingQuality.HIGH,
            preferredFormat = DownloadFileFormat.M4A
        )
        assertEquals(2, pipedM4a.size)
        assertEquals("https://cdn.example/audio_aac.m4a", pipedM4a.first().audioUrl)
        assertEquals(195_000L, pipedM4a.first().durationMs)
        assertTrue(pipedM4a.none { it.audioUrl.contains(".m3u8") })

        val invidiousJson = JSONObject(
            """
            {
              "lengthSeconds": 240,
              "adaptiveFormats": [
                {"url": "https://inv.example/audio.opus", "type": "audio/webm; codecs=\"opus\"", "bitrate": "165000"},
                {"url": "https://inv.example/audio.m4a", "type": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": "128000"}
              ],
              "formatStreams": [
                {"url": "https://inv.example/muxed.mp4"}
              ]
            }
            """.trimIndent()
        )
        val invOpus = client.parseInvidiousVideoJson(
            invidiousJson = invidiousJson,
            streamingQuality = StreamingQuality.HIGH,
            preferredFormat = DownloadFileFormat.OPUS_OGG
        )
        assertEquals(2, invOpus.size)
        assertEquals("https://inv.example/audio.opus", invOpus.first().audioUrl)
        assertEquals(240_000L, invOpus.first().durationMs)

        // When allowHlsFallback = true (background streaming), Piped & InnerTube include .m3u8 AFTER progressive streams
        val pipedWithHls = client.parsePipedStreamsJson(
            pipedJson = pipedJson,
            streamingQuality = StreamingQuality.HIGH,
            preferredFormat = DownloadFileFormat.M4A,
            allowHlsFallback = true
        )
        assertEquals(3, pipedWithHls.size)
        assertEquals("https://cdn.example/audio_aac.m4a", pipedWithHls.first().audioUrl)
        assertEquals("https://cdn.example/master.m3u8", pipedWithHls.last().audioUrl)

        val hlsOnlyPlayerJson = JSONObject(
            """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"lengthSeconds": "200"},
              "streamingData": {
                "hlsManifestUrl": "https://manifest.googlevideo.com/api/manifest/hls_variant/playlist.m3u8",
                "adaptiveFormats": []
              }
            }
            """.trimIndent()
        )
        assertTrue(
            client.parseStreamingDataCandidates(hlsOnlyPlayerJson, allowHlsFallback = false).isEmpty()
        )
        val hlsCandidates = client.parseStreamingDataCandidates(hlsOnlyPlayerJson, allowHlsFallback = true)
        assertEquals(1, hlsCandidates.size)
        assertEquals(
            "https://manifest.googlevideo.com/api/manifest/hls_variant/playlist.m3u8",
            hlsCandidates.first().audioUrl
        )
    }

    @Test
    fun `sanitizes ephemeral googlevideo URLs from persisted tracks and Firestore docs`() {
        val liveTrack = MediaTrack(
            id = "yt_abc123XYZ00",
            title = "Live Track",
            artist = "Artist",
            streamUrl = "https://rr2---sn-4g5ednsd.googlevideo.com/videoplayback?expire=999999&itag=140",
            youtubeVideoId = "abc123XYZ00",
            hasDirectStream = true
        )
        val sanitized = liveTrack.withoutEphemeralDirectUrl()
        assertFalse(sanitized.hasDirectStream)
        assertEquals("https://www.youtube.com/watch?v=abc123XYZ00", sanitized.streamUrl)

        val favDoc = FavoriteTrackDoc(
            trackId = "yt_abc123XYZ00",
            title = "Saved Track",
            artist = "Artist",
            streamUrl = "https://rr2---sn-4g5ednsd.googlevideo.com/videoplayback?expire=999999"
        )
        assertFalse(favDoc.toMediaTrack().hasDirectStream)
    }

    @Test
    fun `downloads offline track via continuous GET without forcing Range chunks`() {
        val payload = ByteArray(18_000) { idx -> (idx % 251).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/audio") { exchange ->
            val rangeHeader = exchange.requestHeaders.getFirst("Range")
            if (rangeHeader != null) {
                // Simulate CDNs/proxies that reject forced Range requests with 403
                exchange.sendResponseHeaders(403, -1)
                exchange.close()
            } else {
                exchange.responseHeaders.add("Content-Type", "audio/mp4")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
        }
        server.start()

        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val cacheProvider = MediaCacheProvider(context)
            val url = "http://127.0.0.1:${server.address.port}/audio"
            val outFile = runBlocking {
                cacheProvider.downloadToOfflineFile(
                    trackId = "yt_test_continuous_get",
                    mediaKind = "audio",
                    url = url,
                    preferredFormat = DownloadFileFormat.M4A,
                    onProgress = { _, _ -> },
                    isCancelled = { false }
                )
            }
            assertTrue(outFile.exists())
            assertEquals("m4a", outFile.extension)
            assertArrayEquals(payload, outFile.readBytes())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `resumes offline download via open-ended Range 206 if initial stream truncates early`() {
        val payload = ByteArray(20_000) { idx -> ((idx * 7) % 251).toByte() }
        val splitPoint = 8_192
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/audio_resume") { exchange ->
            val rangeHeader = exchange.requestHeaders.getFirst("Range")
            if (rangeHeader == null) {
                exchange.responseHeaders.add("Content-Type", "audio/mp4")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                // Intentionally write only first half and close socket abruptly
                exchange.responseBody.use { it.write(payload, 0, splitPoint) }
            } else {
                val start = rangeHeader.removePrefix("bytes=").substringBefore("-").toIntOrNull() ?: 0
                val tail = payload.copyOfRange(start, payload.size)
                exchange.responseHeaders.add("Content-Type", "audio/mp4")
                exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                exchange.sendResponseHeaders(206, tail.size.toLong())
                exchange.responseBody.use { it.write(tail) }
            }
        }
        server.start()

        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val cacheProvider = MediaCacheProvider(context)
            val url = "http://127.0.0.1:${server.address.port}/audio_resume"
            val outFile = runBlocking {
                cacheProvider.downloadToOfflineFile(
                    trackId = "yt_test_resume_track",
                    mediaKind = "audio",
                    url = url,
                    preferredFormat = DownloadFileFormat.M4A,
                    onProgress = { _, _ -> },
                    isCancelled = { false }
                )
            }
            assertTrue(outFile.exists())
            assertEquals("m4a", outFile.extension)
            assertArrayEquals(payload, outFile.readBytes())
        } finally {
            server.stop(0)
        }
    }
}
