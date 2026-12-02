package com.example.data.local

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.example.model.DownloadFileFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class HttpStatusIOException(
    val statusCode: Int,
    message: String
) : IOException(message)

@OptIn(UnstableApi::class)
class MediaCacheProvider(context: Context) {

    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, "pulsestream_media_cache")
    private val offlineMediaDir = File(appContext.filesDir, "offline_media")
    private val databaseProvider = StandaloneDatabaseProvider(appContext)

    private val downloadHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun acquireBackgroundTransferLocks(tag: String): Closeable {
        val wakeLock = runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)?.apply {
                setReferenceCounted(false)
                acquire(5 * 60 * 1000L)
            }
        }.getOrNull()

        @Suppress("DEPRECATION")
        val wifiLockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        val wifiLock = runCatching {
            val wm = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.createWifiLock(wifiLockMode, tag)?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        return Closeable {
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock.release()
            }
            runCatching {
                if (wifiLock?.isHeld == true) wifiLock.release()
            }
        }
    }

    val simpleCache: SimpleCache by lazy {
        SimpleCache(
            cacheDir,
            LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
            databaseProvider
        )
    }

    private val streamUserAgents = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val streamHostUserAgents = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val customHttpFactories = java.util.concurrent.ConcurrentHashMap<String, DefaultHttpDataSource.Factory>()

    fun registerStreamUserAgent(url: String, userAgent: String) {
        if (url.isNotBlank() && userAgent.isNotBlank()) {
            streamUserAgents[url] = userAgent
            val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull()
            if (!host.isNullOrBlank()) {
                streamHostUserAgents[host] = userAgent
                if (host == "googlevideo.com" || host.endsWith(".googlevideo.com")) {
                    streamHostUserAgents["googlevideo.com"] = userAgent
                }
            }
        }
    }

    internal fun lookupStreamUserAgent(uri: Uri): String? {
        val rawUrl = uri.toString()
        streamUserAgents[rawUrl]?.let { return it }
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        streamHostUserAgents[host]?.let { return it }
        if (host.endsWith(".googlevideo.com")) {
            streamHostUserAgents["googlevideo.com"]?.let { return it }
        }
        return null
    }

    val httpDataSourceFactory: DefaultHttpDataSource.Factory by lazy {
        DefaultHttpDataSource.Factory()
            .setUserAgent(DEFAULT_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(35_000)
    }

    private fun upstreamFactoryForSpec(): DataSource.Factory {
        val defaultUpstream = DefaultDataSource.Factory(appContext, httpDataSourceFactory)
        return DataSource.Factory {
            val defaultDs = defaultUpstream.createDataSource()
            object : DataSource {
                private var delegate: DataSource = defaultDs
                private val listeners = mutableListOf<TransferListener>()

                override fun addTransferListener(transferListener: TransferListener) {
                    listeners += transferListener
                    defaultDs.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val customUa = lookupStreamUserAgent(dataSpec.uri)
                    delegate = if (!customUa.isNullOrBlank()) {
                        val factory = customHttpFactories.getOrPut(customUa) {
                            DefaultHttpDataSource.Factory()
                                .setUserAgent(customUa)
                                .setAllowCrossProtocolRedirects(true)
                                .setConnectTimeoutMs(20_000)
                                .setReadTimeoutMs(35_000)
                        }
                        factory.createDataSource().also { ds ->
                            listeners.forEach { ds.addTransferListener(it) }
                        }
                    } else {
                        defaultDs
                    }
                    return delegate.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    delegate.read(buffer, offset, length)

                override fun getUri(): Uri? = delegate.uri

                override fun getResponseHeaders(): Map<String, List<String>> =
                    delegate.responseHeaders

                override fun close() = delegate.close()
            }
        }
    }

    val cacheDataSourceFactory: CacheDataSource.Factory by lazy {
        CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstreamFactoryForSpec())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    @Volatile
    var cacheSongsEnabled: Boolean = true

    data class ResolvedMediaSource(
        val url: String,
        val userAgent: String
    )

    @Volatile
    var unresolvedUriResolver: ((String) -> ResolvedMediaSource?)? = null

    private fun resolveDataSpecIfNeeded(dataSpec: DataSpec): DataSpec {
        val uriStr = dataSpec.uri.toString()
        val isUnresolvedWatch = !uriStr.startsWith("file://", ignoreCase = true) &&
            (uriStr.contains("youtube.com/watch", ignoreCase = true) ||
                uriStr.contains("youtu.be/", ignoreCase = true))
        if (!isUnresolvedWatch) return dataSpec

        val resolved = runCatching { unresolvedUriResolver?.invoke(uriStr) }.getOrNull()
            ?: throw IOException("Unable to resolve live audio stream for $uriStr")
        if (resolved.url.startsWith("file://", ignoreCase = true)) {
            return dataSpec.buildUpon()
                .setUri(Uri.parse(resolved.url))
                .setKey(null)
                .build()
        }
        if (!resolved.url.startsWith("http", ignoreCase = true)) {
            throw IOException("Invalid resolved audio stream URI for $uriStr")
        }

        registerStreamUserAgent(resolved.url, resolved.userAgent)
        return dataSpec.buildUpon()
            .setUri(Uri.parse(resolved.url))
            .setKey(null)
            .build()
    }

    /**
     * Reads downloaded file:// URIs directly from disk with zero network/cache overhead,
     * routes http/https streams through SimpleCache when [cacheSongsEnabled] is true,
     * or streams directly upstream without caching when [cacheSongsEnabled] is false.
     */
    val playbackDataSourceFactory: DataSource.Factory by lazy {
        val directUpstreamFactory = upstreamFactoryForSpec()
        DataSource.Factory {
            val fileDataSource = FileDataSource()
            val cacheDataSource = cacheDataSourceFactory.createDataSource()
            val directDataSource = directUpstreamFactory.createDataSource()
            object : DataSource {
                private var activeDataSource: DataSource = cacheDataSource

                override fun addTransferListener(transferListener: TransferListener) {
                    fileDataSource.addTransferListener(transferListener)
                    cacheDataSource.addTransferListener(transferListener)
                    directDataSource.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val effectiveSpec = resolveDataSpecIfNeeded(dataSpec)
                    val effectiveUri = effectiveSpec.uri.toString()
                    activeDataSource = when {
                        effectiveSpec.uri.scheme.equals("file", ignoreCase = true) -> fileDataSource
                        effectiveUri.contains(".m3u8", ignoreCase = true) -> directDataSource
                        cacheSongsEnabled -> cacheDataSource
                        else -> directDataSource
                    }
                    return activeDataSource.open(effectiveSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    activeDataSource.read(buffer, offset, length)

                override fun getUri(): Uri? = activeDataSource.uri

                override fun getResponseHeaders(): Map<String, List<String>> =
                    activeDataSource.responseHeaders

                override fun close() = activeDataSource.close()
            }
        }
    }

    fun isLocalFileValid(uriString: String?): Boolean {
        if (uriString.isNullOrBlank() || !uriString.startsWith("file://")) return false
        val path = Uri.parse(uriString).path ?: return false
        val file = File(path)
        return file.exists() && file.length() >= MIN_VALID_MEDIA_BYTES
    }

    fun isUrlFullyCached(url: String): Boolean {
        if (url.startsWith("file://")) return isLocalFileValid(url)
        val cached = simpleCache.getCachedBytes(url, 0L, Long.MAX_VALUE)
        return cached > 0L
    }

    fun getCachedBytesForUrl(url: String): Long {
        if (url.startsWith("file://")) {
            val path = Uri.parse(url).path ?: return 0L
            return File(path).takeIf { it.exists() }?.length() ?: 0L
        }
        return simpleCache.getCachedBytes(url, 0L, Long.MAX_VALUE)
    }

    fun totalCacheBytes(): Long {
        val offlineBytes = if (offlineMediaDir.exists()) {
            offlineMediaDir.listFiles()?.sumOf { it.length() } ?: 0L
        } else {
            0L
        }
        return simpleCache.cacheSpace + offlineBytes
    }

    suspend fun downloadToOfflineFile(
        trackId: String,
        mediaKind: String,
        url: String,
        userAgent: String? = null,
        preferredFormat: DownloadFileFormat = DownloadFileFormat.M4A,
        onProgress: suspend (bytesCached: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean
    ): File = withContext(Dispatchers.IO) {
        if (!offlineMediaDir.exists()) {
            offlineMediaDir.mkdirs()
        }
        if (url.contains(".m3u8", ignoreCase = true)) {
            throw IOException("HLS playlist stream (.m3u8) cannot be downloaded directly as a single file")
        }
        if (url.contains("youtube.com/watch", ignoreCase = true) ||
            url.contains("youtu.be/", ignoreCase = true) ||
            url.contains("/embed/", ignoreCase = true) ||
            url.endsWith(".html", ignoreCase = true)
        ) {
            throw IllegalArgumentException("Cannot download HTML/watch page directly; direct audio stream URL required")
        }
        val effectiveUa = userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT
        val safeId = sanitizeId(trackId)
        val tempFile = File(offlineMediaDir, "${mediaKind}_${safeId}.part")
        var finalFile: File? = null
        removeOfflineFilesByPrefix("${mediaKind}_${safeId}")

        var totalRead = 0L
        var knownTotalBytes = 0L
        val buffer = ByteArray(32 * 1024)
        var lastProgressEmitMs = 0L

        acquireBackgroundTransferLocks("PulseStream:OfflineDownload").use {
            try {
                // Primary strategy: single continuous streaming HTTP GET (avoids HTTP Range chunk 403/416 failures on CDNs & mirrors)
                val initialReq = Request.Builder()
                    .url(url)
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity")
                    .header("User-Agent", effectiveUa)
                    .build()

                var streamError: Throwable? = null
                try {
                    downloadHttpClient.newCall(initialReq).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw HttpStatusIOException(response.code, "Download failed with HTTP ${response.code}")
                        }
                        val contentType = response.header("Content-Type").orEmpty().lowercase()
                        if (contentType.contains("text/html") ||
                            contentType.contains("application/json") ||
                            contentType.contains("mpegurl")
                        ) {
                            throw IOException("Unexpected non-media content type: $contentType")
                        }

                        val ext = resolveExtension(mediaKind, contentType, url, preferredFormat)
                        finalFile = File(offlineMediaDir, "${mediaKind}_${safeId}.$ext")

                        val contentRangeTotal = parseContentRangeTotal(response.header("Content-Range"))
                        knownTotalBytes = contentRangeTotal
                            ?: response.body?.contentLength()?.takeIf { it > 0L }
                            ?: 0L

                        val body = response.body ?: throw IOException("Empty download response")
                        body.byteStream().use { input ->
                            FileOutputStream(tempFile, false).use { output ->
                                while (true) {
                                    if (isCancelled()) throw InterruptedException("Download cancelled")
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    totalRead += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastProgressEmitMs >= 300L) {
                                        lastProgressEmitMs = now
                                        onProgress(totalRead, maxOf(knownTotalBytes, totalRead))
                                    }
                                }
                                output.flush()
                            }
                        }
                    }
                } catch (e: HttpStatusIOException) {
                    throw e
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Throwable) {
                    streamError = e
                }

                // If connection dropped mid-stream after partial bytes, try open-ended Range resume up to 2 times
                if ((streamError != null || (knownTotalBytes > 0L && totalRead < knownTotalBytes)) &&
                    totalRead > 0L &&
                    (knownTotalBytes == 0L || totalRead < knownTotalBytes)
                ) {
                    var resumeAttempts = 0
                    var resumeFailure: Throwable? = streamError
                    while (resumeAttempts < 2 && (knownTotalBytes == 0L || totalRead < knownTotalBytes)) {
                        resumeAttempts++
                        try {
                            val resumeReq = Request.Builder()
                                .url(url)
                                .header("Accept", "*/*")
                                .header("Accept-Encoding", "identity")
                                .header("User-Agent", effectiveUa)
                                .header("Range", "bytes=$totalRead-")
                                .build()
                            downloadHttpClient.newCall(resumeReq).execute().use { resumeRes ->
                                if (resumeRes.code != 206) {
                                    throw HttpStatusIOException(
                                        resumeRes.code,
                                        "Resume failed with HTTP ${resumeRes.code}"
                                    )
                                }
                                val rangeTotal = parseContentRangeTotal(resumeRes.header("Content-Range"))
                                if (rangeTotal != null && rangeTotal > knownTotalBytes) {
                                    knownTotalBytes = rangeTotal
                                }
                                val body = resumeRes.body ?: throw IOException("Empty resume body")
                                body.byteStream().use { input ->
                                    FileOutputStream(tempFile, true).use { output ->
                                        while (true) {
                                            if (isCancelled()) throw InterruptedException("Download cancelled")
                                            val read = input.read(buffer)
                                            if (read == -1) break
                                            output.write(buffer, 0, read)
                                            totalRead += read
                                            val now = System.currentTimeMillis()
                                            if (now - lastProgressEmitMs >= 300L) {
                                                lastProgressEmitMs = now
                                                onProgress(totalRead, maxOf(knownTotalBytes, totalRead))
                                            }
                                        }
                                        output.flush()
                                    }
                                }
                            }
                            resumeFailure = null
                            if (knownTotalBytes == 0L) break
                        } catch (e: InterruptedException) {
                            throw e
                        } catch (e: Throwable) {
                            resumeFailure = e
                            if (e is HttpStatusIOException &&
                                (e.statusCode == 403 || e.statusCode == 410 || e.statusCode == 404 || e.statusCode == 416)
                            ) {
                                throw e
                            }
                        }
                    }
                    if (knownTotalBytes > 0L && totalRead < knownTotalBytes) {
                        throw (resumeFailure ?: IOException("Incomplete download ($totalRead/$knownTotalBytes bytes)"))
                    }
                } else if (streamError != null) {
                    throw streamError
                }

                if (totalRead < MIN_VALID_MEDIA_BYTES) {
                    throw IOException("Downloaded media file was too small ($totalRead bytes)")
                }
                if (knownTotalBytes > 0L && totalRead < knownTotalBytes) {
                    throw IOException("Incomplete download ($totalRead/$knownTotalBytes bytes)")
                }
                onProgress(totalRead, maxOf(knownTotalBytes, totalRead))

                val destination = finalFile ?: File(
                    offlineMediaDir,
                    "${mediaKind}_${safeId}.${preferredFormat.primaryExtension}"
                )
                if (!tempFile.renameTo(destination)) {
                    tempFile.copyTo(destination, overwrite = true)
                    tempFile.delete()
                }
                destination
            } catch (t: Throwable) {
                tempFile.delete()
                finalFile?.delete()
                throw t
            }
        }
    }

    private fun parseContentRangeTotal(headerValue: String?): Long? {
        if (headerValue.isNullOrBlank()) return null
        val totalPart = headerValue.substringAfter('/', "").trim()
        if (totalPart.isBlank() || totalPart == "*") return null
        return totalPart.toLongOrNull()
    }

    fun precacheMedia(
        url: String,
        onProgress: (bytesCached: Long, totalBytes: Long) -> Unit,
        isCancelled: () -> Boolean
    ) {
        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse(url))
            .build()
        val cacheDataSource = cacheDataSourceFactory.createDataSource()
        val writer = CacheWriter(
            cacheDataSource,
            dataSpec,
            null
        ) { requestLength, bytesCached, _ ->
            if (isCancelled()) {
                throw InterruptedException("Download cancelled")
            }
            val total = if (requestLength > 0) requestLength else maxOf(bytesCached, 1L)
            onProgress(bytesCached, total)
        }
        writer.cache()
    }

    fun removeOfflineFiles(trackId: String) {
        val safeId = sanitizeId(trackId)
        removeOfflineFilesByPrefix("audio_$safeId")
        removeOfflineFilesByPrefix("video_$safeId")
    }

    private fun removeOfflineFilesByPrefix(prefix: String) {
        runCatching {
            if (!offlineMediaDir.exists()) return
            offlineMediaDir.listFiles()
                ?.filter { it.name.startsWith(prefix) }
                ?.forEach { it.delete() }
        }
    }

    fun removeUrlFromCache(url: String) {
        runCatching {
            if (url.startsWith("file://")) {
                Uri.parse(url).path?.let { File(it).delete() }
            } else {
                simpleCache.removeResource(url)
            }
        }
    }

    fun clearAllCache() {
        runCatching {
            simpleCache.keys.toList().forEach { key ->
                simpleCache.removeResource(key)
            }
        }
        runCatching {
            if (offlineMediaDir.exists()) {
                offlineMediaDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun sanitizeId(trackId: String): String =
        trackId.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun resolveExtension(
        mediaKind: String,
        contentType: String,
        url: String,
        preferredFormat: DownloadFileFormat
    ): String = when {
        contentType.contains("audio/ogg") || url.contains("mime=audio%2Fogg", true) -> "ogg"
        contentType.contains("audio/webm") || url.contains("mime=audio%2Fwebm", true) ->
            if (preferredFormat == DownloadFileFormat.OPUS_OGG) "ogg" else "webm"
        contentType.contains("audio/mp4") || url.contains("mime=audio%2Fmp4", true) -> "m4a"
        contentType.contains("audio/mpeg") || url.endsWith(".mp3", true) -> "mp3"
        contentType.contains("video/mp4") || url.contains("mime=video%2Fmp4", true) -> "mp4"
        contentType.contains("video/webm") || url.contains("mime=video%2Fwebm", true) -> "webm"
        mediaKind == "video" -> "mp4"
        preferredFormat == DownloadFileFormat.OPUS_OGG -> "ogg"
        else -> "m4a"
    }

    companion object {
        private const val DEFAULT_USER_AGENT = "PulseStream/1.0 (Android Media3)"
        private const val MAX_CACHE_BYTES = 512L * 1024L * 1024L // 512 MB LRU cache
        private const val MIN_VALID_MEDIA_BYTES = 4096L
        private const val DOWNLOAD_CHUNK_BYTES = 1024L * 1024L // 1 MB chunked Range downloads
    }
}
