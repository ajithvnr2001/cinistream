package com.example.ui.player

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.player.YouTubeUrlParser
import com.example.ui.components.PosterImageThumbnail
import com.example.ui.components.SubtitlePillBadge
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.StreamCyan
import java.net.URLEncoder
import java.util.Locale

/**
 * Imperative controller bridged to the active official YouTube IFrame Player inside WebView.
 * Lets PlayerScreen's existing transport buttons, seekbar, D-pad keys, and speed menu control
 * YouTube / YouTube Music playback identically to direct streams.
 */
class YouTubePlayerController {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var webViewRef: WebView? = null
    @Volatile
    private var isPlayerReady: Boolean = false
    @Volatile
    private var isCurrentlyPlaying: Boolean = false
    @Volatile
    private var lastKnownPositionMs: Long = 0L
    @Volatile
    private var lastKnownDurationMs: Long = 0L

    internal fun attach(webView: WebView) {
        webViewRef = webView
    }

    internal fun detach(webView: WebView) {
        if (webViewRef === webView) {
            webViewRef = null
            isPlayerReady = false
            isCurrentlyPlaying = false
        }
    }

    internal fun markReady(ready: Boolean) {
        isPlayerReady = ready
    }

    internal fun updateRuntimeState(isPlaying: Boolean, positionMs: Long, durationMs: Long) {
        isCurrentlyPlaying = isPlaying
        if (positionMs >= 0L) lastKnownPositionMs = positionMs
        if (durationMs >= 0L) lastKnownDurationMs = durationMs
    }

    fun play() {
        evalJs("window.cineYtPlay && window.cineYtPlay();")
    }

    fun pause() {
        evalJs("window.cineYtPause && window.cineYtPause();")
    }

    fun togglePlayPause() {
        if (isCurrentlyPlaying) pause() else play()
    }

    fun seekTo(positionMs: Long) {
        val targetSec = (positionMs.coerceAtLeast(0L) / 1000.0)
        lastKnownPositionMs = positionMs.coerceAtLeast(0L)
        evalJs("window.cineYtSeekTo && window.cineYtSeekTo($targetSec);")
    }

    fun seekBy(deltaMs: Long) {
        val maxPos = if (lastKnownDurationMs > 0L) lastKnownDurationMs else Long.MAX_VALUE
        val targetMs = (lastKnownPositionMs + deltaMs).coerceIn(0L, maxPos)
        seekTo(targetMs)
    }

    fun setPlaybackRate(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 2.0f)
        evalJs("window.cineYtSetRate && window.cineYtSetRate($clamped);")
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        evalJs("window.cineYtSetVolume && window.cineYtSetVolume($clamped);")
    }

    fun loadVideo(videoId: String, startSeconds: Long) {
        if (!YouTubeUrlParser.isValidVideoId(videoId)) return
        val safeStart = startSeconds.coerceAtLeast(0L)
        evalJs("window.cineYtLoadVideo && window.cineYtLoadVideo('$videoId', $safeStart);")
    }

    private fun evalJs(script: String) {
        mainHandler.post {
            val wv = webViewRef ?: return@post
            if (!isPlayerReady && !script.contains("cineYtLoadVideo")) return@post
            runCatching { wv.evaluateJavascript(script, null) }
        }
    }
}

/**
 * Sandboxed official YouTube IFrame Player API host inside Jetpack Compose.
 *
 * Security & Compliance:
 * - Uses official `https://www.youtube.com/iframe_api` with package-based HTTPS origin and
 *   `strict-origin-when-cross-origin` referrer policy to satisfy YouTube API Client Identity
 *   requirements (prevents Error 152 / 153 in Android WebView).
 * - Automatically retries once on `https://www.youtube-nocookie.com` if Error 152/153 occurs.
 * - Strictly validates `videoId` (`^[A-Za-z0-9_-]{11}$`) before HTML/JS interpolation.
 * - Disables file/content access and blocks top-level navigation away from the player host.
 * - Never performs unauthorized media extraction, downloading, or DRM bypass.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun YouTubePlayerSurfaceHost(
    videoId: String,
    title: String,
    channelOrArtist: String?,
    posterUrl: String?,
    isYouTubeMusic: Boolean,
    startPositionMs: Long,
    sessionGeneration: Long,
    controller: YouTubePlayerController,
    onPlaybackUpdate: (isPlaying: Boolean, isBuffering: Boolean, positionMs: Long, durationMs: Long) -> Unit,
    onPlaybackEnded: (videoId: String, generation: Long) -> Unit,
    onPlaybackError: (videoId: String, errorCode: Int, message: String, isUnplayableOrRestricted: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val appOrigin = remember(context) { buildYouTubeAppOrigin(context.packageName) }
    val appOriginHost = remember(appOrigin) { appOrigin.removePrefix("https://") }
    val safeVideoId = remember(videoId) {
        videoId.trim().takeIf { YouTubeUrlParser.isValidVideoId(it) }
    }
    val latestOnUpdate = rememberUpdatedState(onPlaybackUpdate)
    val latestOnEnded = rememberUpdatedState(onPlaybackEnded)
    val latestOnError = rememberUpdatedState(onPlaybackError)
    val latestVideoId = rememberUpdatedState(safeVideoId.orEmpty())
    val latestGeneration = rememberUpdatedState(sessionGeneration)
    val latestStartPositionMs = rememberUpdatedState(startPositionMs)

    var isReady by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var startedGeneration by remember { mutableLongStateOf(-1L) }
    var failedGeneration by remember { mutableLongStateOf(-1L) }
    var activeLoadedVideoId by remember { mutableStateOf<String?>(null) }
    var activeLoadedGeneration by remember { mutableLongStateOf(-1L) }
    var activeEmbedHost by remember { mutableStateOf(YOUTUBE_EMBED_HOST) }
    var retriedFallbackKey by remember { mutableStateOf<String?>(null) }
    var createdWebView by remember { mutableStateOf<WebView?>(null) }

    // Some sign-in challenges leave the official player at UNSTARTED with metadata and
    // a duration, without ever sending onError. Don't infer a provider-specific cause.
    LaunchedEffect(safeVideoId, sessionGeneration) {
        val vid = safeVideoId ?: return@LaunchedEffect
        kotlinx.coroutines.delay(15_000L)
        if (startedGeneration != sessionGeneration && failedGeneration != sessionGeneration) {
            isBuffering = false
            failedGeneration = sessionGeneration
            latestOnError.value(vid, 0, "YouTube hasn’t started playback. Try again or open the video in YouTube.", false)
        }
    }

    LaunchedEffect(safeVideoId, sessionGeneration, isReady) {
        val vid = safeVideoId
        if (vid == null) {
            latestOnError.value(
                videoId,
                2,
                "Invalid YouTube video ID.",
                true
            )
            return@LaunchedEffect
        }
        val needsLoad = activeLoadedVideoId != vid || activeLoadedGeneration != sessionGeneration
        if (!needsLoad) return@LaunchedEffect

        val startSec = (latestStartPositionMs.value / 1000L).coerceAtLeast(0L)
        if (isReady) {
            activeLoadedVideoId = vid
            activeLoadedGeneration = sessionGeneration
            isBuffering = true
            controller.loadVideo(vid, startSec)
        } else {
            val wv = createdWebView
            if (wv != null) {
                activeLoadedVideoId = vid
                activeLoadedGeneration = sessionGeneration
                isBuffering = true
                val reloadHtml = buildYouTubeIframeHtml(
                    initialVideoId = vid,
                    initialStartSeconds = startSec,
                    appOrigin = appOrigin,
                    embedHost = activeEmbedHost
                )
                wv.loadDataWithBaseURL(
                    "$appOrigin/",
                    reloadHtml,
                    "text/html",
                    "UTF-8",
                    null
                )
            }
        }
    }

    val initialHtml = remember(appOrigin) {
        buildYouTubeIframeHtml(
            initialVideoId = safeVideoId.orEmpty(),
            initialStartSeconds = (startPositionMs / 1000L).coerceAtLeast(0L),
            appOrigin = appOrigin,
            embedHost = YOUTUBE_EMBED_HOST
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("youtube_player_surface_host")
    ) {
        if (safeVideoId != null) {
            val mainHandler = remember { Handler(Looper.getMainLooper()) }

            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("youtube_iframe_webview"),
                onRelease = { webView ->
                    createdWebView = null
                    mainHandler.removeCallbacksAndMessages(null)
                    controller.detach(webView)
                    webView.removeJavascriptInterface(JS_BRIDGE_NAME)
                    webView.stopLoading()
                    webView.destroy()
                },
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(AndroidColor.BLACK)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false

                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            @Suppress("DEPRECATION")
                            databaseEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            allowFileAccess = false
                            allowContentAccess = false
                            @Suppress("DEPRECATION")
                            allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            allowUniversalAccessFromFileURLs = false
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                            cacheMode = WebSettings.LOAD_DEFAULT
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            sanitizeWebViewUserAgent(userAgentString)?.let { cleanUa ->
                                userAgentString = cleanUa
                            }
                        }

                        runCatching {
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)
                        }

                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val targetUri = request?.url ?: return true
                                val scheme = targetUri.scheme?.lowercase(Locale.ROOT).orEmpty()
                                val host = targetUri.host?.lowercase(Locale.ROOT).orEmpty()
                                if (scheme != "https") return true
                                // Block top-level navigation away from our embedded player host
                                if (request.isForMainFrame) {
                                    return host != appOriginHost
                                }
                                // Allow official YouTube & Google embed subframes
                                val allowedSubframe = host in ALLOWED_EMBED_HOSTS ||
                                    host == appOriginHost ||
                                    host.endsWith(".youtube.com") ||
                                    host.endsWith(".youtube-nocookie.com") ||
                                    host.endsWith(".google.com")
                                return !allowedSubframe
                            }
                        }

                        // Ignore callbacks queued by a previous attempt, including metadata
                        // arriving after the iframe has already reported a terminal error.
                        val hostView = this
                        fun postIfActive(action: () -> Unit) {
                            mainHandler.post {
                                if (createdWebView === hostView && failedGeneration != latestGeneration.value) action()
                            }
                        }
                        val bridge = object {
                            @JavascriptInterface
                            fun onReady() {
                                postIfActive {
                                    isReady = true
                                    controller.markReady(true)
                                    val vid = latestVideoId.value
                                    val gen = latestGeneration.value
                                    if (activeLoadedVideoId != vid || activeLoadedGeneration != gen) {
                                        activeLoadedVideoId = vid
                                        activeLoadedGeneration = gen
                                        controller.loadVideo(
                                            vid,
                                            (latestStartPositionMs.value / 1000L).coerceAtLeast(0L)
                                        )
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onStateChange(stateCode: Int) {
                                postIfActive {
                                    when (stateCode) {
                                        YT_STATE_BUFFERING -> {
                                            isBuffering = true
                                            latestOnUpdate.value(false, true, -1L, -1L)
                                        }
                                        YT_STATE_PLAYING -> {
                                            startedGeneration = latestGeneration.value
                                            failedGeneration = -1L
                                            isBuffering = false
                                            controller.updateRuntimeState(true, -1L, -1L)
                                            latestOnUpdate.value(true, false, -1L, -1L)
                                        }
                                        YT_STATE_PAUSED -> {
                                            isBuffering = false
                                            controller.updateRuntimeState(false, -1L, -1L)
                                            latestOnUpdate.value(false, false, -1L, -1L)
                                        }
                                        YT_STATE_ENDED -> {
                                            isBuffering = false
                                            controller.updateRuntimeState(false, -1L, -1L)
                                            latestOnUpdate.value(false, false, -1L, -1L)
                                            latestOnEnded.value(latestVideoId.value, latestGeneration.value)
                                        }
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onProgress(currentSec: Double, durationSec: Double, playing: Boolean) {
                                postIfActive {
                                    val posMs = if (currentSec.isFinite() && currentSec >= 0.0) {
                                        (currentSec * 1000.0).toLong()
                                    } else {
                                        0L
                                    }
                                    val durMs = if (durationSec.isFinite() && durationSec > 0.0) {
                                        (durationSec * 1000.0).toLong()
                                    } else {
                                        0L
                                    }
                                    controller.updateRuntimeState(playing, posMs, durMs)
                                    latestOnUpdate.value(playing, isBuffering, posMs, durMs)
                                }
                            }

                            @JavascriptInterface
                            fun onError(errorCode: Int) {
                                postIfActive {
                                    val vid = latestVideoId.value
                                    val gen = latestGeneration.value
                                    val attemptKey = "$vid:$gen"
                                    val shouldTryAlternateHost =
                                        (errorCode == 152 || errorCode == 153) &&
                                            retriedFallbackKey != attemptKey &&
                                            YouTubeUrlParser.isValidVideoId(vid)

                                    if (shouldTryAlternateHost) {
                                        retriedFallbackKey = attemptKey
                                        val alternateHost = if (activeEmbedHost == YOUTUBE_EMBED_HOST) {
                                            YOUTUBE_NOCOOKIE_EMBED_HOST
                                        } else {
                                            YOUTUBE_EMBED_HOST
                                        }
                                        activeEmbedHost = alternateHost
                                        isReady = false
                                        isBuffering = true
                                        controller.markReady(false)
                                        activeLoadedVideoId = vid
                                        activeLoadedGeneration = gen
                                        val fallbackHtml = buildYouTubeIframeHtml(
                                            initialVideoId = vid,
                                            initialStartSeconds = (latestStartPositionMs.value / 1000L).coerceAtLeast(0L),
                                            appOrigin = appOrigin,
                                            embedHost = alternateHost
                                        )
                                        loadDataWithBaseURL(
                                            "$appOrigin/",
                                            fallbackHtml,
                                            "text/html",
                                            "UTF-8",
                                            null
                                        )
                                        return@postIfActive
                                    }

                                    isBuffering = false
                                    controller.updateRuntimeState(false, -1L, -1L)
                                    failedGeneration = latestGeneration.value
                                    val (message, unplayable) = mapYouTubeIframeError(errorCode)
                                    latestOnError.value(
                                        vid,
                                        errorCode,
                                        message,
                                        unplayable
                                    )
                                }
                            }
                        }

                        addJavascriptInterface(bridge, JS_BRIDGE_NAME)
                        controller.attach(this)
                        createdWebView = this
                        activeLoadedVideoId = safeVideoId
                        activeLoadedGeneration = sessionGeneration
                        loadDataWithBaseURL(
                            "$appOrigin/",
                            initialHtml,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    }
                }
            )
        }

        // Subtle YouTube Music artwork + track context strip (never hides the IFrame player)
        if (isYouTubeMusic) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 74.dp, end = 16.dp)
                    .testTag("youtube_music_track_pill"),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xCC0D0F14),
                border = BorderStroke(0.75.dp, ObsidianOutline.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PosterImageThumbnail(
                        imageUrl = posterUrl,
                        contentDescription = "$title artwork",
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        SubtitlePillBadge(text = "YT MUSIC", accent = StreamCyan)
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!channelOrArtist.isNullOrBlank()) {
                            Text(
                                text = channelOrArtist,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (isBuffering && safeVideoId != null) {
            CircularProgressIndicator(
                color = CinemaAmber,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(42.dp)
                    .testTag("youtube_buffering_indicator")
            )
        }
    }
}

private const val JS_BRIDGE_NAME = "CineYtBridge"
internal const val DEFAULT_YOUTUBE_APP_ORIGIN = "https://com.aistudio.cinestream.vqxkpm"
internal const val YOUTUBE_EMBED_HOST = "https://www.youtube.com"
internal const val YOUTUBE_NOCOOKIE_EMBED_HOST = "https://www.youtube-nocookie.com"
private const val YT_STATE_ENDED = 0
private const val YT_STATE_PLAYING = 1
private const val YT_STATE_PAUSED = 2
private const val YT_STATE_BUFFERING = 3

private val SAFE_ORIGIN_REGEX = Regex("^https://[a-z0-9.-]+$")
private val VALID_PACKAGE_REGEX = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_-]+)+$")

private val ALLOWED_EMBED_HOSTS = setOf(
    "www.youtube.com",
    "youtube.com",
    "m.youtube.com",
    "www.youtube-nocookie.com",
    "youtube-nocookie.com",
    "music.youtube.com",
    "www.google.com",
    "accounts.google.com"
)

/**
 * Builds YouTube's required Android app-identity HTTPS origin (`https://<packageName>`).
 */
internal fun buildYouTubeAppOrigin(packageName: String?): String {
    val normalized = packageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return if (VALID_PACKAGE_REGEX.matches(normalized)) {
        "https://${normalized.replace('_', '-')}"
    } else {
        DEFAULT_YOUTUBE_APP_ORIGIN
    }
}

/**
 * Removes Android WebView's `; wv` token from the User-Agent string so YouTube's embedded
 * HTML5 player treats the container as a standard Chromium Mobile browser.
 */
internal fun sanitizeWebViewUserAgent(rawUa: String?): String? {
    val ua = rawUa?.trim().orEmpty()
    if (ua.isEmpty()) return null
    return ua
        .replace("; wv)", ")")
        .replace("; wv;", ";")
        .replace("Version/4.0 ", "")
        .trim()
}

internal fun mapYouTubeIframeError(errorCode: Int): Pair<String, Boolean> = when (errorCode) {
    2 -> "Invalid YouTube video ID or playback parameter." to true
    5 -> "HTML5 playback error in embedded YouTube player." to false
    100 -> "This YouTube video is private, deleted, or unavailable." to true
    101, 150 -> "YouTube didn’t allow playback in this app (code $errorCode). Try opening the video in YouTube." to true
    152 -> "Embedded playback restricted for this video (code 152)." to true
    153 -> "YouTube player configuration or referrer error (code 153)." to false
    else -> "YouTube playback error (code $errorCode)." to false
}

/**
 * Generates minimal, self-contained HTML loading the official YouTube IFrame Player API
 * with compliant app-origin HTTPS Referer (`strict-origin-when-cross-origin`), `origin`,
 * and `widget_referrer` parameters required to avoid YouTube Error 152 / 153 in WebView.
 * `initialVideoId` is strictly validated against `^[A-Za-z0-9_-]{11}$`.
 */
internal fun buildYouTubeIframeHtml(
    initialVideoId: String,
    initialStartSeconds: Long,
    appOrigin: String = DEFAULT_YOUTUBE_APP_ORIGIN,
    embedHost: String = YOUTUBE_EMBED_HOST
): String {
    val safeId = if (YouTubeUrlParser.isValidVideoId(initialVideoId)) initialVideoId else ""
    val safeStart = initialStartSeconds.coerceAtLeast(0L)
    val safeOrigin = appOrigin.trim().lowercase(Locale.ROOT).takeIf { SAFE_ORIGIN_REGEX.matches(it) }
        ?: DEFAULT_YOUTUBE_APP_ORIGIN
    val safeEmbedHost = when (embedHost.trim().lowercase(Locale.ROOT)) {
        YOUTUBE_NOCOOKIE_EMBED_HOST -> YOUTUBE_NOCOOKIE_EMBED_HOST
        else -> YOUTUBE_EMBED_HOST
    }
    val encodedOrigin = URLEncoder.encode(safeOrigin, "UTF-8")

    val playerElement = if (safeId.isNotEmpty()) {
        val iframeSrc = "$safeEmbedHost/embed/$safeId" +
            "?enablejsapi=1&autoplay=1&playsinline=1&controls=1&rel=0" +
            "&modestbranding=1&fs=0&iv_load_policy=3&start=$safeStart" +
            "&origin=$encodedOrigin&widget_referrer=$encodedOrigin"
        """
  <iframe
    id="player"
    src="$iframeSrc"
    referrerpolicy="strict-origin-when-cross-origin"
    allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
    allowfullscreen>
  </iframe>
        """.trimIndent()
    } else {
        """  <div id="player"></div>"""
    }

    val playerInitBlock = if (safeId.isNotEmpty()) {
        """
      player = new YT.Player('player', {
        host: '$safeEmbedHost',
        events: {
          onReady: handlePlayerReady,
          onStateChange: handleStateChange,
          onError: handlePlayerError
        }
      });
        """.trimIndent()
    } else {
        """
      player = new YT.Player('player', {
        host: '$safeEmbedHost',
        width: '100%',
        height: '100%',
        videoId: pendingVideo,
        playerVars: {
          enablejsapi: 1,
          autoplay: 1,
          controls: 1,
          playsinline: 1,
          rel: 0,
          modestbranding: 1,
          fs: 0,
          iv_load_policy: 3,
          start: pendingStart,
          origin: '$safeOrigin',
          widget_referrer: '$safeOrigin'
        },
        events: {
          onReady: handlePlayerReady,
          onStateChange: handleStateChange,
          onError: handlePlayerError
        }
      });
        """.trimIndent()
    }

    return """
<!DOCTYPE html>
<html>
<head>
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
  <meta name="referrer" content="strict-origin-when-cross-origin">
  <style>
    html, body {
      margin: 0;
      padding: 0;
      width: 100%;
      height: 100%;
      background-color: #000000;
      overflow: hidden;
    }
    #player {
      position: fixed;
      inset: 0;
      width: 100%;
      height: 100%;
      border: 0;
    }
  </style>
</head>
<body>
$playerElement
  <script>
    var player = null;
    var pendingVideo = '$safeId';
    var pendingStart = $safeStart;
    var progressTimer = null;

    var tag = document.createElement('script');
    tag.src = 'https://www.youtube.com/iframe_api';
    tag.referrerPolicy = 'strict-origin-when-cross-origin';
    var firstScriptTag = document.getElementsByTagName('script')[0];
    firstScriptTag.parentNode.insertBefore(tag, firstScriptTag);

    function startProgressLoop() {
      if (progressTimer) clearInterval(progressTimer);
      progressTimer = setInterval(function() {
        try {
          if (player && typeof player.getCurrentTime === 'function') {
            var cur = player.getCurrentTime() || 0;
            var dur = player.getDuration() || 0;
            var st = typeof player.getPlayerState === 'function' ? player.getPlayerState() : -1;
            $JS_BRIDGE_NAME.onProgress(cur, dur, st === 1);
          }
        } catch (e) {}
      }, 500);
    }

    function handlePlayerReady(event) {
      try {
        $JS_BRIDGE_NAME.onReady();
        startProgressLoop();
        if (pendingVideo && typeof event.target.playVideo === 'function') {
          event.target.playVideo();
        }
      } catch (e) {}
    }

    function handleStateChange(event) {
      try {
        $JS_BRIDGE_NAME.onStateChange(event.data);
      } catch (e) {}
    }

    function handlePlayerError(event) {
      try {
        $JS_BRIDGE_NAME.onError(event.data);
      } catch (e) {}
    }

    function onYouTubeIframeAPIReady() {
$playerInitBlock
    }

    window.cineYtLoadVideo = function(videoId, startSec) {
      pendingVideo = videoId;
      pendingStart = startSec || 0;
      if (player && typeof player.loadVideoById === 'function') {
        try {
          player.loadVideoById({ videoId: videoId, startSeconds: pendingStart });
        } catch (e) {}
      }
    };
    window.cineYtPlay = function() {
      if (player && typeof player.playVideo === 'function') player.playVideo();
    };
    window.cineYtPause = function() {
      if (player && typeof player.pauseVideo === 'function') player.pauseVideo();
    };
    window.cineYtSeekTo = function(sec) {
      if (player && typeof player.seekTo === 'function') player.seekTo(sec, true);
    };
    window.cineYtSetRate = function(rate) {
      if (player && typeof player.setPlaybackRate === 'function') player.setPlaybackRate(rate);
    };
    window.cineYtSetVolume = function(vol) {
      if (player && typeof player.setVolume === 'function') player.setVolume(vol);
    };
  </script>
</body>
</html>
    """.trimIndent()
}
