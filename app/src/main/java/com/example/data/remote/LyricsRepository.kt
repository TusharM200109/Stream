package com.example.data.remote

import android.util.Log
import android.util.LruCache
import com.example.model.LyricLine
import com.example.model.MediaTrack
import com.example.model.TrackLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object LrcParser {

    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

    fun parseLrc(rawLrc: String): List<LyricLine> {
        if (rawLrc.isBlank()) return emptyList()
        val parsed = mutableListOf<LyricLine>()
        for (rawLine in rawLrc.lines()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            val matches = TIMESTAMP_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue
            val lyricText = line.replace(TIMESTAMP_REGEX, "").trim()
            if (lyricText.isBlank()) continue

            for (m in matches) {
                val mins = m.groupValues[1].toLongOrNull() ?: continue
                val secs = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues.getOrNull(3).orEmpty()
                val millis = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val timestampMs = (mins * 60_000L) + (secs * 1_000L) + millis
                parsed += LyricLine(timestampMs = timestampMs, text = lyricText)
            }
        }
        return parsed.sortedBy { it.timestampMs ?: 0L }
    }

    fun parsePlainLyrics(rawPlain: String): List<LyricLine> {
        if (rawPlain.isBlank()) return emptyList()
        return rawPlain.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map { LyricLine(timestampMs = null, text = it) }
    }

    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var active = -1
        for (i in lines.indices) {
            val ts = lines[i].timestampMs ?: continue
            if (ts <= positionMs + 150L) {
                active = i
            } else {
                break
            }
        }
        return active
    }
}

class LyricsRepository(
    private val nativeYtMusicClient: YtMusicNativeClient = YtMusicNativeClient()
) {
    private val cache = LruCache<String, TrackLyrics>(64)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    suspend fun getLyricsForTrack(
        track: MediaTrack,
        languageCode: String = "en",
        regionCode: String = "IN"
    ): TrackLyrics? = withContext(Dispatchers.IO) {
        cache.get(track.id)?.let { return@withContext it }

        val cleanTitle = cleanTrackTitle(track.title)
        val primaryArtist = cleanArtistName(track.artist)

        // 1. Exact/best lookup on LRCLIB for timestamped [mm:ss.xx] LRC lyrics
        val lrcFromGet = runCatching {
            fetchFromLrcLibGet(cleanTitle, primaryArtist, track.durationMs)
        }.onFailure {
            Log.d(TAG, "LRCLIB /get miss for ${track.title}: ${it.localizedMessage}")
        }.getOrNull()
        if (lrcFromGet != null) {
            val mapped = lrcFromGet.copy(trackId = track.id)
            cache.put(track.id, mapped)
            return@withContext mapped
        }

        // 2. Broader LRCLIB search fallback
        val lrcFromSearch = runCatching {
            fetchFromLrcLibSearch(cleanTitle, primaryArtist, track.durationMs)
        }.onFailure {
            Log.d(TAG, "LRCLIB /search miss for ${track.title}: ${it.localizedMessage}")
        }.getOrNull()
        if (lrcFromSearch != null) {
            val mapped = lrcFromSearch.copy(trackId = track.id)
            cache.put(track.id, mapped)
            return@withContext mapped
        }

        // 3. YouTube Music native lyrics tab fallback (plain lyrics)
        val ytId = track.youtubeVideoId
        if (!ytId.isNullOrBlank()) {
            val ytPlain = runCatching {
                nativeYtMusicClient.getTrackLyrics(ytId, languageCode = languageCode, regionCode = regionCode)
            }.getOrNull()
            if (!ytPlain.isNullOrBlank()) {
                val lines = LrcParser.parsePlainLyrics(ytPlain)
                if (lines.isNotEmpty()) {
                    val res = TrackLyrics(
                        trackId = track.id,
                        lines = lines,
                        isSynced = false,
                        source = "YouTube Music"
                    )
                    cache.put(track.id, res)
                    return@withContext res
                }
            }
        }

        null
    }

    private fun fetchFromLrcLibGet(title: String, artist: String, durationMs: Long): TrackLyrics? {
        if (title.isBlank()) return null
        val encodedTitle = URLEncoder.encode(title, "UTF-8")
        val encodedArtist = URLEncoder.encode(artist, "UTF-8")
        val durationSec = (durationMs / 1000L).takeIf { it > 10L }
        val url = buildString {
            append("https://lrclib.net/api/get?track_name=")
            append(encodedTitle)
            if (encodedArtist.isNotBlank()) {
                append("&artist_name=")
                append(encodedArtist)
            }
            if (durationSec != null) {
                append("&duration=")
                append(durationSec)
            }
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "PulseStream/1.0 (Android Music Player)")
            .build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val body = res.body?.string().orEmpty()
            if (body.isBlank()) return null
            return parseLrcLibObject(JSONObject(body))
        }
    }

    private fun fetchFromLrcLibSearch(title: String, artist: String, durationMs: Long): TrackLyrics? {
        val query = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (query.isBlank()) return null
        val encodedQ = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://lrclib.net/api/search?q=$encodedQ")
            .header("User-Agent", "PulseStream/1.0 (Android Music Player)")
            .build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            val body = res.body?.string().orEmpty()
            if (body.isBlank()) return null
            val arr = JSONArray(body)
            if (arr.length() == 0) return null

            val targetSec = durationMs / 1000.0
            var bestSynced: TrackLyrics? = null
            var bestPlain: TrackLyrics? = null
            var bestDurDiff = Double.MAX_VALUE

            for (i in 0 until arr.length().coerceAtMost(8)) {
                val obj = arr.optJSONObject(i) ?: continue
                val parsed = parseLrcLibObject(obj) ?: continue
                val itemDur = obj.optDouble("duration", 0.0)
                val diff = if (targetSec > 10 && itemDur > 10) kotlin.math.abs(targetSec - itemDur) else 5.0
                if (parsed.isSynced && diff < bestDurDiff) {
                    bestSynced = parsed
                    bestDurDiff = diff
                } else if (!parsed.isSynced && bestPlain == null) {
                    bestPlain = parsed
                }
            }
            return bestSynced ?: bestPlain
        }
    }

    private fun parseLrcLibObject(obj: JSONObject): TrackLyrics? {
        val syncedRaw = obj.optString("syncedLyrics").takeIf { it != "null" && it.isNotBlank() }
        if (!syncedRaw.isNullOrBlank()) {
            val lines = LrcParser.parseLrc(syncedRaw)
            if (lines.isNotEmpty()) {
                return TrackLyrics(
                    trackId = "",
                    lines = lines,
                    isSynced = true,
                    source = "Synced LRC"
                )
            }
        }
        val plainRaw = obj.optString("plainLyrics").takeIf { it != "null" && it.isNotBlank() }
        if (!plainRaw.isNullOrBlank()) {
            val lines = LrcParser.parsePlainLyrics(plainRaw)
            if (lines.isNotEmpty()) {
                return TrackLyrics(
                    trackId = "",
                    lines = lines,
                    isSynced = false,
                    source = "Plain Lyrics"
                )
            }
        }
        return null
    }

    private fun cleanTrackTitle(title: String): String {
        return title
            .replace(Regex("""\((?:Official|Lyric|Audio|Video|Live|HD|4K|Visualizer)[^)]*\)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\[(?:Official|Lyric|Audio|Video|Live|HD|4K)[^\]]*]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+feat\.?\s+.*$""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { title.trim() }
    }

    private fun cleanArtistName(artist: String): String {
        return artist
            .split(",", "&", "•")
            .firstOrNull()
            ?.removeSuffix(" - Topic")
            ?.trim()
            .orEmpty()
    }

    companion object {
        private const val TAG = "LyricsRepository"
    }
}
