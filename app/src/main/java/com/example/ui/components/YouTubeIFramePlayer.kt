package com.example.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.StreamingQuality
import com.example.player.YouTubePlayerCommand
import com.example.util.LanguageCatalog
import kotlinx.coroutines.flow.SharedFlow

@Keep
private class YouTubeJsBridge(
    private val mainHandler: Handler,
    private val onReady: () -> Unit,
    private val onStateChanged: (Int) -> Unit,
    private val onProgress: (Double, Double) -> Unit,
    private val onError: (Int) -> Unit
) {
    @JavascriptInterface
    fun notifyReady() {
        mainHandler.post { onReady() }
    }

    @JavascriptInterface
    fun notifyStateChange(state: Int) {
        mainHandler.post { onStateChanged(state) }
    }

    @JavascriptInterface
    fun notifyProgress(currentSec: Double, durationSec: Double) {
        mainHandler.post { onProgress(currentSec, durationSec) }
    }

    @JavascriptInterface
    fun notifyError(code: Int) {
        mainHandler.post { onError(code) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeIFramePlayer(
    videoId: String,
    commands: SharedFlow<YouTubePlayerCommand>,
    errorText: String?,
    streamingQuality: StreamingQuality = StreamingQuality.HIGH,
    languageTag: String = "",
    onReady: () -> Unit,
    onStateChanged: (isPlaying: Boolean, isBuffering: Boolean, ended: Boolean) -> Unit,
    onProgress: (positionMs: Long, durationMs: Long) -> Unit,
    onError: (code: Int, message: String) -> Unit,
    onSkipNext: () -> Unit,
    onDetached: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appOrigin = remember(context) { "https://${context.packageName}" }
    val safeVideoId = remember(videoId) {
        videoId.replace(Regex("[^a-zA-Z0-9_-]"), "")
    }
    val hlCode = remember(languageTag) { LanguageCatalog.resolveApiLanguageCode(languageTag) }
    val qualityValue = remember(streamingQuality) {
        if (streamingQuality == StreamingQuality.LOW) "small" else "hd720"
    }

    val latestOnReady by rememberUpdatedState(onReady)
    val latestOnStateChanged by rememberUpdatedState(onStateChanged)
    val latestOnProgress by rememberUpdatedState(onProgress)
    val latestOnError by rememberUpdatedState(onError)
    val latestOnDetached by rememberUpdatedState(onDetached)

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isPlayerReady by remember { mutableStateOf(false) }
    var loadedVideoId by remember { mutableStateOf("") }
    var retriedNoCookieForId by remember { mutableStateOf("") }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bridge = remember {
        YouTubeJsBridge(
            mainHandler = mainHandler,
            onReady = {
                isPlayerReady = true
                latestOnReady()
            },
            onStateChanged = { state ->
                when (state) {
                    1 -> latestOnStateChanged(true, false, false)   // PLAYING
                    2 -> latestOnStateChanged(false, false, false)  // PAUSED
                    3 -> latestOnStateChanged(false, true, false)   // BUFFERING
                    0 -> latestOnStateChanged(false, false, true)   // ENDED
                    else -> latestOnStateChanged(false, false, false)
                }
            },
            onProgress = { curSec, durSec ->
                val posMs = (curSec * 1000.0).toLong().coerceAtLeast(0L)
                val durMs = (durSec * 1000.0).toLong().coerceAtLeast(0L)
                latestOnProgress(posMs, durMs)
            },
            onError = { code ->
                val activeVid = loadedVideoId
                if ((code == 152 || code == 153) && activeVid.isNotBlank() && retriedNoCookieForId != activeVid) {
                    retriedNoCookieForId = activeVid
                    isPlayerReady = false
                    webViewRef?.loadDataWithBaseURL(
                        appOrigin,
                        buildYouTubeEmbedHtml(
                            initialVideoId = activeVid,
                            appOrigin = appOrigin,
                            embedHost = "https://www.youtube-nocookie.com",
                            hlCode = hlCode,
                            qualityValue = qualityValue
                        ),
                        "text/html",
                        "utf-8",
                        null
                    )
                    return@YouTubeJsBridge
                }
                val msg = when (code) {
                    101, 150 -> "Track owner restricted embedded playback (Error $code)."
                    152, 153 -> "Embed verification restricted for this video (Error $code)."
                    2 -> "Invalid track ID."
                    5 -> "HTML5 player playback error."
                    else -> "Playback error ($code)."
                }
                latestOnError(code, msg)
            }
        )
    }

    LaunchedEffect(safeVideoId, isPlayerReady) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (safeVideoId.isNotBlank() && loadedVideoId != safeVideoId) {
            loadedVideoId = safeVideoId
            retriedNoCookieForId = ""
            if (isPlayerReady) {
                wv.evaluateJavascript("window.pulseLoadVideo('$safeVideoId', '$qualityValue');", null)
            } else {
                wv.loadDataWithBaseURL(
                    appOrigin,
                    buildYouTubeEmbedHtml(
                        initialVideoId = safeVideoId,
                        appOrigin = appOrigin,
                        hlCode = hlCode,
                        qualityValue = qualityValue
                    ),
                    "text/html",
                    "utf-8",
                    null
                )
            }
        }
    }

    LaunchedEffect(qualityValue, isPlayerReady) {
        if (isPlayerReady) {
            webViewRef?.evaluateJavascript("window.pulseSetQuality('$qualityValue');", null)
        }
    }

    LaunchedEffect(commands) {
        commands.collect { cmd ->
            val wv = webViewRef ?: return@collect
            when (cmd) {
                YouTubePlayerCommand.Play -> wv.evaluateJavascript("window.pulsePlay();", null)
                YouTubePlayerCommand.Pause -> wv.evaluateJavascript("window.pulsePause();", null)
                is YouTubePlayerCommand.SeekTo -> wv.evaluateJavascript("window.pulseSeekTo(${cmd.seconds});", null)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    val webView = this
                    setBackgroundColor(AndroidColor.BLACK)
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(webView, true)
                    }
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        loadsImagesAutomatically = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        userAgentString = CHROME_MOBILE_UA
                    }

                    addJavascriptInterface(bridge, "AndroidBridge")

                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val host = request?.url?.host.orEmpty()
                            // Keep embed scripts & iframe navigation internal; block leaving the in-app player
                            return !(host.endsWith("youtube.com") ||
                                host.endsWith("youtube-nocookie.com") ||
                                host.endsWith("ytimg.com") ||
                                host.endsWith("googlevideo.com") ||
                                host.endsWith("google.com"))
                        }
                    }

                    loadedVideoId = safeVideoId
                    val html = buildYouTubeEmbedHtml(
                        initialVideoId = safeVideoId,
                        appOrigin = appOrigin,
                        hlCode = hlCode,
                        qualityValue = qualityValue
                    )
                    loadDataWithBaseURL(appOrigin, html, "text/html", "utf-8", null)
                    webViewRef = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (!errorText.isNullOrBlank()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f))
                    .padding(20.dp)
            ) {
                Surface(
                    color = Color(0xFF1E1E24),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Text(
                            text = "Track Unavailable",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = errorText,
                            color = Color.White.copy(alpha = 0.85f),
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    isPlayerReady = false
                                    retriedNoCookieForId = ""
                                    loadedVideoId = safeVideoId
                                    webViewRef?.loadDataWithBaseURL(
                                        appOrigin,
                                        buildYouTubeEmbedHtml(
                                            initialVideoId = safeVideoId,
                                            appOrigin = appOrigin,
                                            hlCode = hlCode,
                                            qualityValue = qualityValue
                                        ),
                                        "text/html",
                                        "utf-8",
                                        null
                                    )
                                }
                            ) {
                                Text("Retry")
                            }
                            OutlinedButton(onClick = onSkipNext) {
                                Text("Skip Next", color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            latestOnDetached()
            webViewRef?.apply {
                stopLoading()
                removeJavascriptInterface("AndroidBridge")
                destroy()
            }
            webViewRef = null
        }
    }
}

private const val CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

private fun buildYouTubeEmbedHtml(
    initialVideoId: String,
    appOrigin: String,
    embedHost: String = "https://www.youtube.com",
    hlCode: String = "en",
    qualityValue: String = "hd720"
): String = """
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>
  html, body, #player-container, #player {
    margin: 0;
    padding: 0;
    width: 100%;
    height: 100%;
    background-color: #000000;
    overflow: hidden;
    border: 0;
  }
</style>
</head>
<body>
<div id="player-container"></div>
<script src="https://www.youtube.com/iframe_api"></script>
<script>
  var APP_ORIGIN = '$appOrigin';
  var EMBED_HOST = '$embedHost';
  var player = null;
  var isReady = false;
  var pendingVideoId = '$initialVideoId';
  var targetQuality = '$qualityValue';
  var progressTimer = null;

  function createIframe(videoId) {
    var container = document.getElementById('player-container');
    container.innerHTML = '';
    var iframe = document.createElement('iframe');
    iframe.id = 'player';
    iframe.width = '100%';
    iframe.height = '100%';
    iframe.frameBorder = '0';
    iframe.setAttribute('referrerpolicy', 'strict-origin-when-cross-origin');
    iframe.setAttribute('allow', 'autoplay; encrypted-media; picture-in-picture; fullscreen');
    iframe.allowFullscreen = true;
    iframe.src = EMBED_HOST + '/embed/' + encodeURIComponent(videoId) +
      '?enablejsapi=1' +
      '&autoplay=1' +
      '&playsinline=1' +
      '&controls=0' +
      '&rel=0' +
      '&fs=0' +
      '&iv_load_policy=3' +
      '&hl=' + encodeURIComponent('$hlCode') +
      '&vq=' + encodeURIComponent(targetQuality) +
      '&origin=' + encodeURIComponent(APP_ORIGIN) +
      '&widget_referrer=' + encodeURIComponent(APP_ORIGIN);
    container.appendChild(iframe);
    return iframe;
  }

  function onYouTubeIframeAPIReady() {
    var iframe = createIframe(pendingVideoId);
    player = new YT.Player(iframe, {
      events: {
        onReady: function(event) {
          isReady = true;
          AndroidBridge.notifyReady();
          if (event.target.setPlaybackQuality) {
            event.target.setPlaybackQuality(targetQuality);
          }
          event.target.playVideo();
          if (progressTimer) clearInterval(progressTimer);
          progressTimer = setInterval(function() {
            if (player && player.getCurrentTime && player.getDuration) {
              var cur = player.getCurrentTime() || 0;
              var dur = player.getDuration() || 0;
              AndroidBridge.notifyProgress(cur, dur);
            }
          }, 500);
        },
        onStateChange: function(event) {
          AndroidBridge.notifyStateChange(event.data);
        },
        onError: function(event) {
          AndroidBridge.notifyError(event.data);
        }
      }
    });
  }

  window.pulseLoadVideo = function(vid, quality) {
    pendingVideoId = vid;
    if (quality) targetQuality = quality;
    if (isReady && player && player.loadVideoById) {
      player.loadVideoById({ videoId: vid, suggestedQuality: targetQuality });
      if (player.playVideo) player.playVideo();
    }
  };

  window.pulseSetQuality = function(quality) {
    targetQuality = quality;
    if (isReady && player && player.setPlaybackQuality) {
      player.setPlaybackQuality(quality);
    }
  };

  window.pulsePlay = function() {
    if (player && player.playVideo) {
      player.playVideo();
    }
  };

  window.pulsePause = function() {
    if (player && player.pauseVideo) {
      player.pauseVideo();
    }
  };

  window.pulseSeekTo = function(sec) {
    if (player && player.seekTo) {
      player.seekTo(sec, true);
    }
  };
</script>
</body>
</html>
""".trimIndent()
