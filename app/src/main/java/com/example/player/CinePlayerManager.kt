package com.example.player

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.example.CineStreamApplication
import com.example.model.ExternalAudioTrack
import com.example.model.ExternalSubtitle
import com.example.model.StreamFormat
import com.example.model.TrackOption
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Rapidly-updating timeline position state kept isolated from [PlayerPlaybackState] so 500ms
 * progress ticks only recompose the seekbar & timestamp instead of the full PlayerScreen.
 */
data class PlaybackProgressState(
    val currentPositionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isLiveStream: Boolean = false
)

data class PlayerPlaybackState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isLiveStream: Boolean = false,
    val playbackState: Int = Player.STATE_IDLE,
    val currentPositionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val volumePercent: Int = AudioBoostMath.NORMAL_MAX_PERCENT,
    val errorMessage: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoTracks: List<TrackOption> = emptyList(),
    val audioTracks: List<TrackOption> = emptyList(),
    val subtitleTracks: List<TrackOption> = emptyList(),
    val subtitlesDisabled: Boolean = false,
    val activeCdnIndex: Int = 1,
    val totalCdnNodes: Int = 1,
    val activeCdnHost: String = "",
    val activeVideoDecoderName: String = "",
    val preferredDecoderMode: VideoDecoderMode = VideoDecoderMode.AUTO,
    val effectiveDecoderMode: VideoDecoderMode = VideoDecoderMode.AUTO,
    val preferredTransportMode: NetworkTransportMode = NetworkTransportMode.AUTO,
    val isDecoderError: Boolean = false,
    val failedDecoderName: String? = null,
    val surfaceResetToken: Int = 0,
    val forceTextureView: Boolean = false,
    val videoFreezeRecoveryCount: Int = 0,
    val ffmpegAvailable: Boolean = false,
    val audioDelayMs: Long = 0L,
    val isExternalAudioActive: Boolean = false,
    val nightModeAudioEnabled: Boolean = false,
    val temporarySpeedActive: Boolean = false
)

@OptIn(UnstableApi::class)
class CinePlayerManager(context: Context) {

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) CineStream/1.0 ExoPlayer"

        const val MIN_TARGET_BUFFER_BYTES = 12 * 1024 * 1024
        const val MAX_TARGET_BUFFER_BYTES = 40 * 1024 * 1024
        const val MIN_BUFFER_MS = 20_000
        const val MAX_BUFFER_MS = 45_000
        const val BUFFER_FOR_PLAYBACK_MS = 1_250
        const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 3_500
        const val SAFE_LARGE_HEAP_BACK_BUFFER_MS = 5_000
        const val TV_SAFE_MAX_VIDEO_WIDTH = 1920
        const val TV_SAFE_MAX_VIDEO_HEIGHT = 1080
        const val TV_SAFE_MAX_VIDEO_BITRATE = 9_500_000
        const val TV_INITIAL_WIFI_BITRATE_BPS = 6_000_000L
        const val MOBILE_INITIAL_WIFI_BITRATE_BPS = 10_000_000L
        const val ETHERNET_INITIAL_BITRATE_BPS = 12_000_000L
        private const val SPARKLINE_HISTORY_SIZE = 24

        /**
         * Caps ExoPlayer's Java-heap media buffer to 20% of JVM maxMemory, clamped to 12–40 MB.
         * - 80 MB constrained heap -> 16 MB cap
         * - 384 MB largeHeap Android 9 TV -> 40 MB cap (~37s of 8.6 Mbps 1080p, ~8.5s of 38 Mbps 4K)
         * Always enforced over time thresholds so neither 1080p nor 4K streams can ever OOM a 1 GB TV.
         */
        fun computeSafeTargetBufferBytes(maxHeapBytes: Long = Runtime.getRuntime().maxMemory()): Int {
            return (maxHeapBytes * 0.20)
                .toLong()
                .coerceIn(MIN_TARGET_BUFFER_BYTES.toLong(), MAX_TARGET_BUFFER_BYTES.toLong())
                .toInt()
        }

        /**
         * Retains a modest 5s back-buffer on >=256 MB heaps for instant micro-rewinds, and 0 ms on
         * tighter heaps so played frames are immediately freed for GC.
         */
        fun computeSafeBackBufferMs(maxHeapBytes: Long = Runtime.getRuntime().maxMemory()): Int {
            return if (maxHeapBytes >= 256L * 1024L * 1024L) SAFE_LARGE_HEAP_BACK_BUFFER_MS else 0
        }

        /**
         * Returns a sensible Wi-Fi cold-start bitrate estimate so HLS/DASH streams start sharp in
         * HD on frame 1 instead of ExoPlayer's conservative ~1 Mbps 480p default.
         */
        fun computeInitialWifiBitrateEstimate(isConstrainedOrTv: Boolean): Long {
            return if (isConstrainedOrTv) TV_INITIAL_WIFI_BITRATE_BPS else MOBILE_INITIAL_WIFI_BITRATE_BPS
        }
    }

    private val appContext: Context = context.applicationContext

    private val isTelevisionDevice: Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    private val isConstrainedDevice: Boolean = run {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        (activityManager?.isLowRamDevice == true) ||
            Runtime.getRuntime().maxMemory() <= MediaEdgeCache.CONSTRAINED_HEAP_THRESHOLD_BYTES
    }

    private val isRamDirectCacheMode: Boolean = MediaEdgeCache.isRamDirectMode(context)

    val fastDnsResolver: FastDnsResolver =
        (context.applicationContext as? CineStreamApplication)?.fastDnsResolver
            ?: FastDnsResolver()

    val socksProxyManager: DynamicSocksProxyManager =
        (context.applicationContext as? CineStreamApplication)?.socksProxyManager
            ?: DynamicSocksProxyManager(proxyDnsResolver = fastDnsResolver)

    val okHttpClient: OkHttpClient = (context.applicationContext as? CineStreamApplication)?.sharedOkHttpClient
        ?: OkHttpClient.Builder()
            .dns(fastDnsResolver)
            .proxySelector(socksProxyManager.proxySelector)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()

    // Explicit BandwidthMeter shared between HTTP/3 Cronet / HTTP/2 OkHttp and ExoPlayer.
    // Tuned initial Wi-Fi/Ethernet estimates start frame 1 cleanly in HD instead of 480p.
    private val bandwidthMeter = DefaultBandwidthMeter.Builder(context)
        .setInitialBitrateEstimate(
            C.NETWORK_TYPE_WIFI,
            computeInitialWifiBitrateEstimate(isTelevisionDevice || isConstrainedDevice)
        )
        .setInitialBitrateEstimate(C.NETWORK_TYPE_ETHERNET, ETHERNET_INITIAL_BITRATE_BPS)
        .setInitialBitrateEstimate(C.NETWORK_TYPE_4G, 5_000_000L)
        .setInitialBitrateEstimate(C.NETWORK_TYPE_5G_SA, 12_000_000L)
        .setInitialBitrateEstimate(C.NETWORK_TYPE_5G_NSA, 12_000_000L)
        .setResetOnNetworkTypeChange(true)
        .build()

    // Reuse the shared ConnectionPool, FastDnsResolver, DynamicSocksProxyManager & Dispatcher for HTTP/2
    private val streamingOkHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var preferredTransportMode: NetworkTransportMode = NetworkTransportMode.AUTO
    private val quicWatchdog = QuicThroughputWatchdog()

    // Dynamically uses Play Services Cronet (HTTP/3 QUIC + TLS 1.3 + BBR) when available,
    // with automatic QUIC-throttle watchdog & zero-crash fallback to HTTP/2 OkHttp.
    // When per-app Cloudflare 1.1.1.1 DoH or NordVPN SOCKS5 is active, routes via OkHttp HTTP/2.
    private val httpDataSourceFactory: AdaptiveHttpDataSourceFactory =
        StreamingNetworkEngine.createAdaptiveHttpDataSourceFactory(
            okHttpClient = streamingOkHttpClient,
            userAgent = DEFAULT_USER_AGENT,
            transferListener = bandwidthMeter,
            transportModeProvider = { preferredTransportMode },
            cronetDemotedProvider = { quicWatchdog.isDemoted },
            forceOkHttpProvider = {
                fastDnsResolver.privateDnsMode != PrivateDnsMode.SYSTEM ||
                    socksProxyManager.isProxyActive ||
                    hasAuthorizationHeader()
            }
        )

    // DefaultDataSource wraps AdaptiveHttpDataSourceFactory so remote HTTP/3 / HTTP/2 streams
    // AND local content:// videos/subtitles seamlessly combine inside MergingMediaSource.
    private val directDataSourceFactory = DefaultDataSource.Factory(context, httpDataSourceFactory)

    // Bounded parallel HLS (3x TV / 4x Phone) + Progressive Range (2x TV / 3x Phone) prefetcher
    // that warms cold Cloudflare/S3 edges ahead of playback while staying strictly RAM-capped.
    val parallelPrefetchManager = ParallelHlsPrefetchManager(
        config = ParallelPrefetchConfig.forDevice(isTelevisionDevice || isConstrainedDevice),
        upstreamFactory = directDataSourceFactory
    )
    private val prefetchedDataSourceFactory = parallelPrefetchManager.createDataSourceFactory()

    // Automatically bypasses on-device disk edge cache after any decode error so neither HW nor SW
    // decoders can ever be re-fed a truncated or corrupted cached segment.
    @Volatile private var bypassEdgeCacheForSession: Boolean = false

    // RAM-Direct (zero eMMC flash stall) on constrained Android TVs; 128 KB buffered 128 MB edge
    // disk cache on modern phones/tablets (always bypassing manifests, subtitles, and local files).
    private val smartEdgeDataSourceFactory = MediaEdgeCache.createSmartDataSourceFactory(
        context = context,
        directDataSourceFactory = prefetchedDataSourceFactory,
        bypassCacheProvider = { bypassEdgeCacheForSession || hasAuthorizationHeader() }
    )

    private val loadErrorHandlingPolicy = FastStreamingLoadErrorHandlingPolicy()

    // Tolerant TS flags fix FFmpeg-muxed HEVC/H.264 HLS streams with CRA/BLA non-IDR keyframes
    private val tolerantTsFlags: Int =
        DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS

    private val extractorsFactory = DefaultExtractorsFactory()
        .setConstantBitrateSeekingEnabled(true)
        .setTsExtractorFlags(tolerantTsFlags)

    private val hlsMediaSourceFactory = HlsMediaSource.Factory(smartEdgeDataSourceFactory)
        .setExtractorFactory(
            DefaultHlsExtractorFactory(tolerantTsFlags, true)
                .experimentalParseSubtitlesDuringExtraction(true)
        )
        .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        .setAllowChunklessPreparation(true)

    private val mediaSourceFactory = DefaultMediaSourceFactory(smartEdgeDataSourceFactory, extractorsFactory)
        .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)

    // Dedicated isolated lightweight prefetcher for external audio HLS playlists (4 MB RAM cap,
    // 1 worker) so external audio segments prefetch in parallel without ever colliding with the
    // primary video's ParallelPrefetchManager manifest state or competing for video RAM budget.
    val externalAudioPrefetchManager = ParallelHlsPrefetchManager(
        config = ParallelPrefetchConfig.forExternalAudio(),
        upstreamFactory = directDataSourceFactory
    )
    private val externalAudioPrefetchedDataSourceFactory =
        externalAudioPrefetchManager.createDataSourceFactory()

    private val externalAudioHlsFactory = HlsMediaSource.Factory(externalAudioPrefetchedDataSourceFactory)
        .setExtractorFactory(DefaultHlsExtractorFactory(tolerantTsFlags, true))
        .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        .setAllowChunklessPreparation(true)

    private val externalAudioGenericFactory = DefaultMediaSourceFactory(directDataSourceFactory, extractorsFactory)
        .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)

    val targetBufferBytes: Int = computeSafeTargetBufferBytes()
    val backBufferDurationMs: Int = computeSafeBackBufferMs()

    // trimOnReset = true immediately returns 64 KB buffer segments to GC when stopping or switching media
    private val allocator = DefaultAllocator(
        /* trimOnReset = */ true,
        /* individualAllocationSize = */ C.DEFAULT_BUFFER_SEGMENT_SIZE
    )

    // Strict heap-capped LoadControl: 1.25s fast Time-To-First-Frame & 3.5s post-rebuffer recovery
    // with a generous 20–45s jitter cushion while ALWAYS enforcing targetBufferBytes over time thresholds.
    private val loadControl = DefaultLoadControl.Builder()
        .setAllocator(allocator)
        .setBufferDurationsMs(
            /* minBufferMs = */ MIN_BUFFER_MS,
            /* maxBufferMs = */ MAX_BUFFER_MS,
            /* bufferForPlaybackMs = */ BUFFER_FOR_PLAYBACK_MS,
            /* bufferForPlaybackAfterRebufferMs = */ BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
        )
        .setTargetBufferBytes(targetBufferBytes)
        .setPrioritizeTimeOverSizeThresholds(false)
        .setBackBuffer(
            /* backBufferDurationMs = */ backBufferDurationMs,
            /* retainBackBufferFromKeyframe = */ false
        )
        .build()

    // TV-aware ABR & Stereo audio track selector:
    // - On Android TV / constrained RAM devices: prefers 2ch Stereo (hardware DSP, eliminating 7.1 SW AAC
    //   underruns on 32-bit Cortex-A53 CPUs), caps auto-selected video to 1080p / 9.5 Mbps (preventing
    //   18 Mbps orig streams from starving), and uses faster ABR downshifts (maxDecrease = 10s, 0.70 fraction).
    // - Always sets exceed constraints = true so 5.1/7.1-only or single-track streams still play seamlessly.

    private val adaptiveTrackSelectionFactory = if (isTelevisionDevice || isConstrainedDevice) {
        AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ 10_000,
            /* maxDurationForQualityDecreaseMs = */ 10_000,
            /* minDurationToRetainAfterDiscardMs = */ 25_000,
            /* bandwidthFraction = */ 0.70f
        )
    } else {
        AdaptiveTrackSelection.Factory()
    }

    private val trackSelector = DefaultTrackSelector(context, adaptiveTrackSelectionFactory).apply {
        val preferredLang = Locale.getDefault().language.takeIf { it.isNotBlank() } ?: "en"
        val builder = buildUponParameters()
            .setPreferredAudioLanguage(preferredLang)
            .setAllowVideoMixedMimeTypeAdaptiveness(true)
            .setAllowVideoNonSeamlessAdaptiveness(true)
            .setExceedVideoConstraintsIfNecessary(true)
            .setExceedAudioConstraintsIfNecessary(true)

        if (isTelevisionDevice || isConstrainedDevice) {
            builder
                .setMaxAudioChannelCount(2)
                .setMaxVideoSize(TV_SAFE_MAX_VIDEO_WIDTH, TV_SAFE_MAX_VIDEO_HEIGHT)
                .setMaxVideoBitrate(TV_SAFE_MAX_VIDEO_BITRATE)
        }
        parameters = builder.build()
    }

    private val volumeBooster = AudioVolumeBooster()
    private val audioDelayUs = AtomicLong(0L)
    private val subtitleDelayUs = AtomicLong(0L)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingAudioDelayRealign: Runnable? = null
    private var pendingAudioRealignAnchorMs: Long? = null
    private var pendingAudioRealignSetAtMs: Long = 0L
    private val frameDropAnalyzer = FrameDropAnalyzer()
    private val videoFreezeWatchdog = VideoFreezeWatchdog()
    private val renderedFrameCallbackCount = AtomicLong(0L)
    @Volatile private var isVideoSurfaceBackgrounded: Boolean = false

    // Thread-safe position snapshot for lock-free AudioProcessor speech-VAD timeline
    private val lastObservedPosMs = AtomicLong(0L)
    private val lastObservedPosElapsedMs = AtomicLong(0L)
    private val lastObservedIsPlaying = AtomicBoolean(false)
    @Volatile private var lastObservedSpeed: Float = 1.0f
    private val autoSyncEngine = AutoSyncEngine()
    private val _autoSyncState = MutableStateFlow(AutoSyncSnapshot())
    val autoSyncState: StateFlow<AutoSyncSnapshot> = _autoSyncState.asStateFlow()
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var mkvInspectJob: Job? = null
    private var lastAutoSyncEvalElapsedMs: Long = 0L
    @Volatile private var currentSubtitleOffsetMsForSync: Long = 0L
    @Volatile private var autoSyncEnabled: Boolean = true
    @Volatile private var lastAutoSyncMediaUrl: String = ""
    @Volatile private var lastAutoSyncMediaHeaders: Map<String, String> = emptyMap()

    private val speechVadAudioProcessor = SpeechVadAudioProcessor(
        playbackPositionMsProvider = {
            val basePos = lastObservedPosMs.get()
            if (!lastObservedIsPlaying.get()) {
                basePos
            } else {
                val dt = (SystemClock.elapsedRealtime() - lastObservedPosElapsedMs.get()).coerceIn(0L, 1_500L)
                basePos + (dt * lastObservedSpeed).toLong()
            }
        },
        onSpeechFrameEnergy = { posMs, energy ->
            if (autoSyncEnabled) {
                autoSyncEngine.recordSpeechEnergy(posMs, energy)
            }
        }
    )

    private val asyncQueueingEnabled: Boolean = MediaCodecQueueingPolicy.shouldUseAsyncQueueing(
        isConstrainedOrTv = isTelevisionDevice || isConstrainedDevice
    )

    // Dynamic HW/SW video decoder selection & failed-codec blocklist (auto-recovers from c2.qti.hevc.decoder & c2.android.hevc.decoder)
    @Volatile private var preferredDecoderMode: VideoDecoderMode = VideoDecoderMode.AUTO
    @Volatile private var effectiveDecoderMode: VideoDecoderMode = VideoDecoderMode.AUTO
    @Volatile private var activeVideoDecoderName: String = ""
    @Volatile private var lastKnownHwVideoDecoderName: String = ""
    private var pendingSurfaceRecoveryAction: Runnable? = null
    private val sessionBlockedCodecs = CopyOnWriteArraySet<String>()
    private val triedFallbackVideoTrackIds = CopyOnWriteArraySet<String>()
    private var autoSwFallbackAttempted: Boolean = false
    private var autoHwFallbackAttempted: Boolean = false

    // Native FFmpeg 10-bit HEVC/H.264/VP9/AV1 + DTS/AC3/TrueHD availability check (safe on Robolectric JVM)
    val isFfmpegExtensionAvailable: Boolean = runCatching { FfmpegLibrary.isAvailable() }.getOrDefault(false)

    private val smartMediaCodecSelector = SmartMediaCodecSelector(
        modeProvider = { effectiveDecoderMode },
        blockedCodecNamesProvider = { sessionBlockedCodecs },
        preferExternalFfmpegVideoProvider = {
            isFfmpegExtensionAvailable && effectiveDecoderMode == VideoDecoderMode.SOFTWARE
        },
        hasFfmpegFallbackProvider = { isFfmpegExtensionAvailable }
    )

    // NextRenderersFactory injects native FFmpeg software video (10-bit HEVC Main10, AV1, H.264, VP9)
    // and audio (DTS, AC-3, E-AC-3, TrueHD, FLAC) renderers right behind platform HW MediaCodec.
    // Audio & embedded subtitle sync are handled upstream at the SampleStream layer via AudioSyncMediaSource.
    private val renderersFactory = object : NextRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean
        ): AudioSink {
            return DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(speechVadAudioProcessor))
                .build()
        }
    }.apply {
        setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        setEnableDecoderFallback(true)
        if (asyncQueueingEnabled) {
            forceEnableMediaCodecAsynchronousQueueing()
        } else {
            forceDisableMediaCodecAsynchronousQueueing()
        }
        setMediaCodecSelector(smartMediaCodecSelector)
        setAllowedVideoJoiningTimeMs(5_000L)
    }

    val player: ExoPlayer = ExoPlayer.Builder(context, renderersFactory)
        .setMediaSourceFactory(mediaSourceFactory)
        .setLoadControl(loadControl)
        .setTrackSelector(trackSelector)
        .setBandwidthMeter(bandwidthMeter)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        .setHandleAudioBecomingNoisy(true)
        .build()
        .apply {
            // Snap rapidly to nearest sync keyframe for instant multi-minute scrubbing on MKV/MP4/HLS
            setSeekParameters(SeekParameters.CLOSEST_SYNC)
            // Seamless display refresh-rate matching eliminates 24fps->60Hz pulldown judder without black flashes
            videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
        }

    private val _state = MutableStateFlow(PlayerPlaybackState())
    val state: StateFlow<PlayerPlaybackState> = _state.asStateFlow()

    private val _progressState = MutableStateFlow(PlaybackProgressState())
    val progressState: StateFlow<PlaybackProgressState> = _progressState.asStateFlow()

    private val _networkStats = MutableStateFlow(PlayerNetworkStats(targetBufferBytes = targetBufferBytes))
    val networkStats: StateFlow<PlayerNetworkStats> = _networkStats.asStateFlow()

    private var currentTracks: Tracks = Tracks.EMPTY
    private var pendingAutoSelectSubtitleId: String? = null
    private var pendingAutoSelectAudioId: String? = null

    // Live telemetry & Multi-CDN failover state
    private var activeMediaUri: String? = null
    private var activeMediaFormat: StreamFormat = StreamFormat.AUTO
    private var activeMediaIsLocal: Boolean = false
    private var candidateUrls: List<String> = emptyList()
    private var activeMirrorIndex: Int = 0
    private var cdnFailoverCount: Int = 0
    @Volatile private var activeHeaders: Map<String, String> = emptyMap()

    private fun hasAuthorizationHeader(): Boolean =
        activeHeaders.keys.any { it.equals("Authorization", ignoreCase = true) }
    private var lastLoadedSubtitles: List<Pair<ExternalSubtitle, Uri>> = emptyList()
    private var lastAutoSelectSubtitleId: String? = null
    private var lastLoadedExternalAudios: List<ExternalAudioTrack> = emptyList()
    private var lastAutoSelectAudioId: String? = null
    private var lastRequestedStartPosMs: Long = 0L
    private var lastAutoPlay: Boolean = true

    var onCdnFailover: ((host: String, nodeIndex: Int, totalNodes: Int) -> Unit)? = null
    var onDecoderFallback: ((failedCodec: String?, switchedMode: VideoDecoderMode) -> Unit)? = null
    var onTrackFallback: ((trackLabel: String) -> Unit)? = null
    var onTransportAutoFallback: ((reason: String) -> Unit)? = null
    var onMediaEnded: (() -> Unit)? = null
    var onSmartVpnStallCandidate: ((estimatedBps: Long) -> Unit)? = null
    var onSmartVpnFatalNetworkError: ((reason: String) -> Boolean)? = null
    var onExternalAudioLoadFailed: ((failedAudio: ExternalAudioTrack, reason: String) -> Unit)? = null
    var onVideoFreezeRecovery: ((action: VideoFreezeRecoveryAction, message: String) -> Unit)? = null

    private val videoFrameMetadataListener = VideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
        renderedFrameCallbackCount.incrementAndGet()
        autoSyncEngine.recordLiveAvClockSkew(
            videoFramePtsUs = presentationTimeUs,
            playerPositionMs = lastObservedPosMs.get()
        )
    }
    private var isVideoFrameMetadataListenerAttached: Boolean = false

    private fun attachVideoFrameMetadataListenerIfNeeded() {
        if (isVideoFrameMetadataListenerAttached) return
        runCatching {
            player.setVideoFrameMetadataListener(videoFrameMetadataListener)
            isVideoFrameMetadataListenerAttached = true
        }
    }

    private fun detachVideoFrameMetadataListenerIfNeeded() {
        if (!isVideoFrameMetadataListenerAttached) return
        runCatching {
            player.clearVideoFrameMetadataListener(videoFrameMetadataListener)
        }
        isVideoFrameMetadataListenerAttached = false
    }

    private val windowBytesLoaded = AtomicLong(0L)
    private val sessionBytesLoaded = AtomicLong(0L)
    private val droppedFramesCount = AtomicLong(0L)
    @Volatile private var latestBandwidthEstimateBps: Long = 0L
    private var hasReachedReadyOnce: Boolean = false
    private var rebufferCount: Int = 0
    private var rebufferStartedAtElapsedMs: Long = 0L
    private var totalRebufferMs: Long = 0L
    private var lastStatsSampleElapsedMs: Long = 0L
    private val networkHistory = ArrayDeque<Float>(SPARKLINE_HISTORY_SIZE + 1)
    private val bufferHistory = ArrayDeque<Float>(SPARKLINE_HISTORY_SIZE + 1)

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val nowElapsed = SystemClock.elapsedRealtime()
            when (playbackState) {
                Player.STATE_READY -> {
                    if (rebufferStartedAtElapsedMs > 0L) {
                        totalRebufferMs += (nowElapsed - rebufferStartedAtElapsedMs).coerceAtLeast(0L)
                        rebufferStartedAtElapsedMs = 0L
                    }
                    if (pendingAudioDelayRealign == null) {
                        pendingAudioRealignAnchorMs = null
                    }
                    hasReachedReadyOnce = true
                }
                Player.STATE_BUFFERING -> {
                    if (hasReachedReadyOnce && rebufferStartedAtElapsedMs == 0L) {
                        rebufferCount++
                        rebufferStartedAtElapsedMs = nowElapsed
                        val currentBps = latestBandwidthEstimateBps.takeIf { it > 0L }
                            ?: bandwidthMeter.bitrateEstimate.takeIf { it != C.TIME_UNSET && it > 0L }
                            ?: 0L
                        // Fast self-healing: if Cronet HTTP/3 is stalling repeatedly at < 2.5 Mbps,
                        // immediately tear down the throttled UDP socket and switch to HTTP/2 TCP.
                        if (!activeMediaIsLocal &&
                            preferredTransportMode == NetworkTransportMode.AUTO &&
                            httpDataSourceFactory.isUsingCronet() &&
                            quicWatchdog.recordRebufferStall(currentBps)
                        ) {
                            triggerAutoHttp2Recovery("Slow HTTP/3 QUIC stalled → Switched to HTTP/2 TCP")
                            return
                        }
                        if (!activeMediaIsLocal) {
                            onSmartVpnStallCandidate?.invoke(currentBps)
                        }
                    }
                }
                Player.STATE_IDLE, Player.STATE_ENDED -> {
                    if (rebufferStartedAtElapsedMs > 0L) {
                        totalRebufferMs += (nowElapsed - rebufferStartedAtElapsedMs).coerceAtLeast(0L)
                        rebufferStartedAtElapsedMs = 0L
                    }
                    if (playbackState == Player.STATE_ENDED && hasReachedReadyOnce) {
                        onMediaEnded?.invoke()
                    }
                }
            }

            val dur = player.duration.takeIf { d -> d != C.TIME_UNSET && d > 0 } ?: _progressState.value.durationMs
            val isLive = player.isCurrentMediaItemLive
            _progressState.update {
                it.copy(durationMs = dur, isLiveStream = isLive)
            }
            _state.update {
                it.copy(
                    playbackState = playbackState,
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    durationMs = dur,
                    isLiveStream = isLive,
                    errorMessage = if (playbackState == Player.STATE_READY) null else it.errorMessage
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
            _state.update {
                it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height)
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            currentTracks = tracks
            refreshTrackList(tracks)

            val targetSubId = pendingAutoSelectSubtitleId
            if (targetSubId != null) {
                val match = _state.value.subtitleTracks.firstOrNull { it.id == targetSubId }
                    ?: _state.value.subtitleTracks.lastOrNull { it.isExternal }
                if (match != null) {
                    pendingAutoSelectSubtitleId = null
                    selectSubtitleTrack(match)
                }
            }

            val targetAudioId = pendingAutoSelectAudioId
            if (targetAudioId != null) {
                val match = _state.value.audioTracks.firstOrNull { it.externalAudioId == targetAudioId }
                    ?: _state.value.audioTracks.lastOrNull { it.isExternal }
                if (match != null) {
                    pendingAutoSelectAudioId = null
                    selectAudioTrack(match)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val isDecErr = DecoderFallbackHelper.isDecoderError(error)
            val failedCodec = if (isDecErr) DecoderFallbackHelper.extractFailedDecoderName(error) else null

            // 0. If an external audio URL failed during initial merge/load, detach it cleanly and
            // recover the primary video stream at the exact playback position instead of failing playback.
            if (!isDecErr && lastLoadedExternalAudios.isNotEmpty() && !hasReachedReadyOnce) {
                val failedAudio = lastLoadedExternalAudios.last()
                val remainingAudios = lastLoadedExternalAudios.dropLast(1)
                val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
                if (!targetUrl.isNullOrBlank()) {
                    lastLoadedExternalAudios = remainingAudios
                    val preservedAutoSelect = lastAutoSelectAudioId?.takeIf { id ->
                        remainingAudios.any { it.id == id }
                    }
                    lastAutoSelectAudioId = preservedAutoSelect
                    pendingAutoSelectAudioId = preservedAutoSelect
                    val reason = error.cause?.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: error.errorCodeName.replace('_', ' ').lowercase(Locale.US)
                    onExternalAudioLoadFailed?.invoke(failedAudio, reason)
                    prepareResolvedUrl(
                        targetUrl = targetUrl,
                        format = activeMediaFormat,
                        externalSubtitles = lastLoadedSubtitles,
                        externalAudios = remainingAudios,
                        startPositionMs = lastRequestedStartPosMs,
                        autoPlay = lastAutoPlay,
                        autoSelectSubtitleId = lastAutoSelectSubtitleId,
                        autoSelectAudioId = preservedAutoSelect,
                        resetSessionCounters = false
                    )
                    return
                }
            }

            // 1. Multi-Tier Automatic Video Decoder Failover (fixes both c2.qti.hevc.decoder & c2.android.hevc.decoder)
            if (isDecErr) {
                // Immediately bypass local edge disk cache so potentially truncated chunks are never re-read
                bypassEdgeCacheForSession = true
                if (!failedCodec.isNullOrBlank()) {
                    sessionBlockedCodecs.add(failedCodec)
                }

                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
                val failedIsSw = failedCodec != null && DecoderFallbackHelper.isSoftwareCodecName(failedCodec)

                // Tier 1A: Hardware failed in AUTO mode -> switch to Software (c2.android)
                val canAutoSwitchToSoftware = preferredDecoderMode == VideoDecoderMode.AUTO &&
                    effectiveDecoderMode != VideoDecoderMode.SOFTWARE &&
                    !autoSwFallbackAttempted &&
                    !failedIsSw

                if (canAutoSwitchToSoftware && !targetUrl.isNullOrBlank()) {
                    autoSwFallbackAttempted = true
                    effectiveDecoderMode = VideoDecoderMode.SOFTWARE
                    activeVideoDecoderName = ""
                    onDecoderFallback?.invoke(failedCodec, VideoDecoderMode.SOFTWARE)
                    prepareResolvedUrl(
                        targetUrl = targetUrl,
                        format = activeMediaFormat,
                        externalSubtitles = lastLoadedSubtitles,
                        startPositionMs = resumeMs,
                        autoPlay = lastAutoPlay,
                        autoSelectSubtitleId = lastAutoSelectSubtitleId,
                        resetSessionCounters = false,
                        forceResetRenderer = true
                    )
                    return
                }

                // Tier 1B: Software (c2.android.hevc.decoder, 8-bit only) failed first -> try Hardware (10-bit capable)
                val canAutoSwitchToHardware = preferredDecoderMode == VideoDecoderMode.AUTO &&
                    failedIsSw &&
                    !autoHwFallbackAttempted &&
                    !sessionBlockedCodecs.any { !DecoderFallbackHelper.isSoftwareCodecName(it) }

                if (canAutoSwitchToHardware && !targetUrl.isNullOrBlank()) {
                    autoHwFallbackAttempted = true
                    effectiveDecoderMode = VideoDecoderMode.HARDWARE
                    activeVideoDecoderName = ""
                    onDecoderFallback?.invoke(failedCodec, VideoDecoderMode.HARDWARE)
                    prepareResolvedUrl(
                        targetUrl = targetUrl,
                        format = activeMediaFormat,
                        externalSubtitles = lastLoadedSubtitles,
                        startPositionMs = resumeMs,
                        autoPlay = lastAutoPlay,
                        autoSelectSubtitleId = lastAutoSelectSubtitleId,
                        resetSessionCounters = false,
                        forceResetRenderer = true
                    )
                    return
                }

                // Tier 2: Both HW & SW failed on current HEVC track -> step down to compatible H.264 or lower-res HLS/DASH track
                val fallbackTrack = findCompatibleFallbackVideoTrack()
                if (fallbackTrack != null && !targetUrl.isNullOrBlank()) {
                    triedFallbackVideoTrackIds.add(fallbackTrack.id)
                    sessionBlockedCodecs.clear()
                    autoSwFallbackAttempted = false
                    autoHwFallbackAttempted = false
                    effectiveDecoderMode = preferredDecoderMode
                    activeVideoDecoderName = ""
                    val group = currentTracks.groups.getOrNull(fallbackTrack.groupIndex)
                    if (group != null) {
                        player.trackSelectionParameters = player.trackSelectionParameters
                            .buildUpon()
                            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(fallbackTrack.trackIndex)))
                            .build()
                        onTrackFallback?.invoke(fallbackTrack.label)
                        prepareResolvedUrl(
                            targetUrl = targetUrl,
                            format = activeMediaFormat,
                            externalSubtitles = lastLoadedSubtitles,
                            startPositionMs = resumeMs,
                            autoPlay = lastAutoPlay,
                            autoSelectSubtitleId = lastAutoSelectSubtitleId,
                            resetSessionCounters = false,
                            forceResetRenderer = true
                        )
                        return
                    }
                }
            }

            // 2A. Automatic HTTP/3 QUIC error demotion -> retry immediately over HTTP/2 TCP
            if (isRecoverableCdnError(error) &&
                httpDataSourceFactory.isUsingCronet() &&
                preferredTransportMode == NetworkTransportMode.AUTO &&
                quicWatchdog.forceDemote()
            ) {
                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
                if (!targetUrl.isNullOrBlank()) {
                    parallelPrefetchManager.clearMemoryOnly()
                    externalAudioPrefetchManager.clearMemoryOnly()
                    onTransportAutoFallback?.invoke("HTTP/3 QUIC error → Switched to HTTP/2 TCP")
                    prepareResolvedUrl(
                        targetUrl = targetUrl,
                        format = activeMediaFormat,
                        externalSubtitles = lastLoadedSubtitles,
                        startPositionMs = resumeMs,
                        autoPlay = lastAutoPlay,
                        autoSelectSubtitleId = lastAutoSelectSubtitleId,
                        resetSessionCounters = false
                    )
                    return
                }
            }

            // 2B. Automatic Multi-CDN Mirror Failover at exact playback position on upstream network/IO errors
            if (isRecoverableCdnError(error) && activeMirrorIndex + 1 < candidateUrls.size) {
                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                activeMirrorIndex++
                cdnFailoverCount++
                val nextUrl = candidateUrls[activeMirrorIndex]
                val nextFormat = CdnMirrorResolver.resolveMirrorStreamFormat(
                    targetUrl = nextUrl,
                    fallbackFormat = activeMediaFormat,
                    isFailoverSwitch = true
                )
                activeMediaFormat = nextFormat
                parallelPrefetchManager.resetSession()
                externalAudioPrefetchManager.resetSession()
                val nextHost = PlayerStatsFormatter.extractHostLabel(nextUrl, isLocal = false)
                onCdnFailover?.invoke(nextHost, activeMirrorIndex + 1, candidateUrls.size)
                prepareResolvedUrl(
                    targetUrl = nextUrl,
                    format = nextFormat,
                    externalSubtitles = lastLoadedSubtitles,
                    startPositionMs = resumeMs,
                    autoPlay = lastAutoPlay,
                    autoSelectSubtitleId = lastAutoSelectSubtitleId,
                    resetSessionCounters = false,
                    externalAudios = lastLoadedExternalAudios,
                    autoSelectAudioId = lastAutoSelectAudioId
                )
                return
            }

            // 2C. Smart Auto-VPN Failover after QUIC & mirror fallbacks are exhausted
            if (isRecoverableCdnError(error) && !activeMediaIsLocal) {
                val reason = error.errorCodeName.replace('_', ' ').lowercase(Locale.US)
                if (onSmartVpnFatalNetworkError?.invoke(reason) == true) {
                    return
                }
            }

            val bothHwAndSwFailed = isDecErr &&
                sessionBlockedCodecs.any { !DecoderFallbackHelper.isSoftwareCodecName(it) } &&
                sessionBlockedCodecs.any { DecoderFallbackHelper.isSoftwareCodecName(it) }

            val readable = buildString {
                append(
                    error.errorCodeName.replace('_', ' ').lowercase(Locale.US)
                        .replaceFirstChar { it.titlecase(Locale.US) }
                )
                error.cause?.localizedMessage?.takeIf { it.isNotBlank() }?.let { cause ->
                    append(": ")
                    append(cause)
                }
                if (isDecErr) {
                    append("\n")
                    append(
                        DecoderFallbackHelper.buildReadableDecoderErrorHint(
                            failedCodec = failedCodec,
                            effectiveMode = effectiveDecoderMode,
                            bothHwAndSwFailed = bothHwAndSwFailed,
                            ffmpegAvailable = isFfmpegExtensionAvailable
                        )
                    )
                }
            }
            _state.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = readable,
                    isDecoderError = isDecErr,
                    failedDecoderName = failedCodec
                )
            }
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onAudioSessionIdChanged(
            eventTime: AnalyticsListener.EventTime,
            audioSessionId: Int
        ) {
            volumeBooster.bindAudioSession(audioSessionId)
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long
        ) {
            if (bitrateEstimate > 0L) {
                latestBandwidthEstimateBps = bitrateEstimate
            }
            if (totalBytesLoaded > 0L) {
                windowBytesLoaded.addAndGet(totalBytesLoaded)
                sessionBytesLoaded.addAndGet(totalBytesLoaded)
            }
            // Pure socket bandwidth check (immune to 1 ms RAM prefetch hits!)
            if (!activeMediaIsLocal &&
                preferredTransportMode == NetworkTransportMode.AUTO &&
                httpDataSourceFactory.isUsingCronet() &&
                quicWatchdog.recordNetworkSample(bitrateEstimate, totalBytesLoaded)
            ) {
                triggerAutoHttp2Recovery("Slow HTTP/3 QUIC detected → Switched to HTTP/2 TCP")
            }
        }

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            // Fallback accumulator when chunks complete faster than bandwidth estimate windows
            if (loadEventInfo.bytesLoaded > 0L && latestBandwidthEstimateBps <= 0L) {
                windowBytesLoaded.addAndGet(loadEventInfo.bytesLoaded)
                sessionBytesLoaded.addAndGet(loadEventInfo.bytesLoaded)
            }
            // Secondary segment-level watchdog (sub-50 ms RAM hits are ignored inside watchdog)
            if (mediaLoadData.dataType == C.DATA_TYPE_MEDIA &&
                !activeMediaIsLocal &&
                preferredTransportMode == NetworkTransportMode.AUTO &&
                httpDataSourceFactory.isUsingCronet() &&
                quicWatchdog.recordCompletedSegment(loadEventInfo.bytesLoaded, loadEventInfo.loadDurationMs)
            ) {
                triggerAutoHttp2Recovery("Slow HTTP/3 QUIC detected → Switched to HTTP/2 TCP")
            }
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            activeVideoDecoderName = decoderName
            if (decoderName.isNotBlank() && !DecoderFallbackHelper.isSoftwareCodecName(decoderName)) {
                lastKnownHwVideoDecoderName = decoderName
            }
            _state.update {
                it.copy(
                    activeVideoDecoderName = decoderName,
                    isDecoderError = false,
                    failedDecoderName = null
                )
            }
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long
        ) {
            if (droppedFrames > 0) {
                droppedFramesCount.addAndGet(droppedFrames.toLong())
                frameDropAnalyzer.recordDroppedFrames(droppedFrames, SystemClock.elapsedRealtime())
            }
        }
    }

    init {
        player.addListener(listener)
        player.addAnalyticsListener(analyticsListener)
    }

    fun loadMedia(
        mediaUri: String,
        format: StreamFormat,
        externalSubtitles: List<Pair<ExternalSubtitle, Uri>>,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        autoSelectSubtitleId: String? = null,
        mirrors: List<String> = emptyList(),
        headers: Map<String, String> = emptyMap(),
        externalAudios: List<ExternalAudioTrack> = emptyList(),
        autoSelectAudioId: String? = null
    ) {
        candidateUrls = CdnMirrorResolver.buildCandidateUrls(
            primaryUrl = mediaUri,
            itemMirrors = mirrors
        )
        activeMirrorIndex = 0
        cdnFailoverCount = 0
        activeHeaders = headers
        lastLoadedSubtitles = externalSubtitles
        lastAutoSelectSubtitleId = autoSelectSubtitleId
        lastLoadedExternalAudios = externalAudios
        lastAutoSelectAudioId = autoSelectAudioId
        lastAutoPlay = autoPlay

        // Fresh media resets per-session prefetch queue, QUIC watchdog, failed codec blocklist & cache bypass
        cancelPendingSurfaceRecovery()
        parallelPrefetchManager.resetSession()
        externalAudioPrefetchManager.resetSession()
        quicWatchdog.reset()
        bypassEdgeCacheForSession = false
        sessionBlockedCodecs.clear()
        triedFallbackVideoTrackIds.clear()
        autoSwFallbackAttempted = false
        autoHwFallbackAttempted = false
        effectiveDecoderMode = preferredDecoderMode
        activeVideoDecoderName = ""
        lastKnownHwVideoDecoderName = ""
        renderedFrameCallbackCount.set(0L)
        attachVideoFrameMetadataListenerIfNeeded()
        videoFreezeWatchdog.resetForNewMedia(SystemClock.elapsedRealtime())
        _state.update { it.copy(videoFreezeRecoveryCount = 0, forceTextureView = false) }
        resetAutoSyncForMedia(initialUrl = candidateUrls.firstOrNull() ?: mediaUri, headers = headers, startPosMs = startPositionMs)
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .build()

        // Apply per-URL CDN headers (or clear stale headers from previous session)
        httpDataSourceFactory.setDefaultRequestProperties(headers)

        val initialUrl = candidateUrls.firstOrNull() ?: mediaUri
        prepareResolvedUrl(
            targetUrl = initialUrl,
            format = format,
            externalSubtitles = externalSubtitles,
            externalAudios = externalAudios,
            startPositionMs = startPositionMs,
            autoPlay = autoPlay,
            autoSelectSubtitleId = autoSelectSubtitleId,
            autoSelectAudioId = autoSelectAudioId,
            resetSessionCounters = true
        )
    }

    /**
     * Updates the user's preferred [VideoDecoderMode]. When a stream is active and [reloadActiveStream]
     * is true, stops/clears the renderer so [SmartMediaCodecSelector] immediately binds the new decoder
     * at the exact playback millisecond.
     */
    fun setPreferredDecoderMode(mode: VideoDecoderMode, reloadActiveStream: Boolean = true) {
        val changed = preferredDecoderMode != mode || effectiveDecoderMode != mode
        preferredDecoderMode = mode
        effectiveDecoderMode = mode
        sessionBlockedCodecs.clear()
        autoSwFallbackAttempted = mode == VideoDecoderMode.SOFTWARE
        autoHwFallbackAttempted = mode == VideoDecoderMode.HARDWARE
        _state.update {
            it.copy(
                preferredDecoderMode = mode,
                effectiveDecoderMode = mode
            )
        }
        if (changed && reloadActiveStream) {
            cancelPendingSurfaceRecovery()
            val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
            if (!targetUrl.isNullOrBlank()) {
                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                val wasPlaying = player.playWhenReady || _state.value.errorMessage != null
                activeVideoDecoderName = ""
                if (mode == VideoDecoderMode.HARDWARE || mode == VideoDecoderMode.AUTO) {
                    lastKnownHwVideoDecoderName = ""
                }
                videoFreezeWatchdog.markSeekOrTransition(SystemClock.elapsedRealtime(), resetConsecutiveBudget = true)
                prepareResolvedUrl(
                    targetUrl = targetUrl,
                    format = activeMediaFormat,
                    externalSubtitles = lastLoadedSubtitles,
                    externalAudios = lastLoadedExternalAudios,
                    startPositionMs = resumeMs,
                    autoPlay = wasPlaying,
                    autoSelectSubtitleId = lastAutoSelectSubtitleId,
                    autoSelectAudioId = lastAutoSelectAudioId,
                    resetSessionCounters = false,
                    forceResetRenderer = true
                )
            }
        }
    }

    /**
     * Marks whether the video surface is intentionally detached because the activity stopped
     * in Background Audio mode so [VideoFreezeWatchdog] never false-triggers while screen is off.
     */
    fun setVideoSurfaceBackgrounded(backgrounded: Boolean) {
        isVideoSurfaceBackgrounded = backgrounded
        if (!backgrounded) {
            videoFreezeWatchdog.markSeekOrTransition(SystemClock.elapsedRealtime(), graceMs = 2_500L)
        }
    }

    /**
     * Gives [VideoFreezeWatchdog] a short grace window when switching between SurfaceView and
     * TextureView (e.g., Resize/Zoom toggles) so decoder surface handoff never false-triggers.
     */
    fun notifyVideoSurfaceTransition() {
        videoFreezeWatchdog.markSeekOrTransition(SystemClock.elapsedRealtime(), graceMs = 2_500L)
    }

    private fun cancelPendingSurfaceRecovery() {
        pendingSurfaceRecoveryAction?.let { mainHandler.removeCallbacks(it) }
        pendingSurfaceRecoveryAction = null
    }

    /**
     * Detaches the deadlocked video surface, bumps [PlayerPlaybackState.surfaceResetToken] (and
     * optionally forces GPU-composed TextureView to bypass Android TV SurfaceView HWC overlays),
     * and waits 140 ms for Compose to bind the fresh PlayerView surface BEFORE MediaCodec
     * configures or seeks — eliminating null-surface / PlaceholderSurface recovery freezes.
     */
    private fun schedulePostSurfaceReset(
        forceTextureView: Boolean,
        stopPlayerFirst: Boolean,
        onSurfaceReady: () -> Unit
    ) {
        cancelPendingSurfaceRecovery()
        player.clearVideoSurface()
        if (stopPlayerFirst) {
            player.stop()
            player.clearMediaItems()
            allocator.trim()
        }
        _state.update {
            it.copy(
                surfaceResetToken = it.surfaceResetToken + 1,
                forceTextureView = it.forceTextureView || forceTextureView,
                ffmpegAvailable = isFfmpegExtensionAvailable
            )
        }
        val runnable = Runnable {
            pendingSurfaceRecoveryAction = null
            onSurfaceReady()
        }
        pendingSurfaceRecoveryAction = runnable
        mainHandler.postDelayed(runnable, 140L)
    }

    private fun resolveStuckHardwareCodecName(): String? {
        val current = activeVideoDecoderName.takeIf {
            it.isNotBlank() && !DecoderFallbackHelper.isSoftwareCodecName(it)
        }
        if (current != null) return current
        return lastKnownHwVideoDecoderName.takeIf {
            it.isNotBlank() && !DecoderFallbackHelper.isSoftwareCodecName(it)
        }
    }

    /**
     * Manual "Unfreeze Video" recovery triggered by the user from More Options or Stats for Nerds.
     * Switches onto TextureView, waits for the fresh surface to attach, hops cleanly past the stuck
     * keyframe, and automatically escalates to Software FFmpeg if the hardware decoder was already stuck.
     */
    fun manualUnfreezeVideo() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val preSnapshot = videoFreezeWatchdog.snapshot(nowElapsed)
        videoFreezeWatchdog.markManualRecovery(nowElapsed)
        frameDropAnalyzer.markSeekOrTransition(nowElapsed)
        bypassEdgeCacheForSession = true
        val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
        val currentPos = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
        val durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val isLive = player.isCurrentMediaItemLive
        val resumeMs = VideoFreezeWatchdog.computeRecoveryResumePositionMs(
            currentPositionMs = currentPos,
            durationMs = durationMs,
            isLiveStream = isLive,
            forwardNudgeMs = 1_000L
        )
        val wasPlaying = player.playWhenReady || _state.value.isPlaying || _state.value.errorMessage != null
        val snapshot = videoFreezeWatchdog.snapshot(nowElapsed)
        _state.update { it.copy(videoFreezeRecoveryCount = snapshot.totalRecoveries) }

        val canSwitchToSw = preferredDecoderMode != VideoDecoderMode.HARDWARE &&
            effectiveDecoderMode != VideoDecoderMode.SOFTWARE
        val shouldEscalateToSw = canSwitchToSw &&
            (preSnapshot.hardwareRecoveryAttempts >= 1 || preSnapshot.isFreezeDetected)

        if (shouldEscalateToSw) {
            resolveStuckHardwareCodecName()?.let { sessionBlockedCodecs.add(it) }
            autoSwFallbackAttempted = true
            effectiveDecoderMode = VideoDecoderMode.SOFTWARE
        }

        if (!targetUrl.isNullOrBlank()) {
            activeVideoDecoderName = ""
            schedulePostSurfaceReset(forceTextureView = true, stopPlayerFirst = true) {
                prepareResolvedUrl(
                    targetUrl = targetUrl,
                    format = activeMediaFormat,
                    externalSubtitles = lastLoadedSubtitles,
                    externalAudios = lastLoadedExternalAudios,
                    startPositionMs = resumeMs,
                    autoPlay = wasPlaying,
                    autoSelectSubtitleId = lastAutoSelectSubtitleId,
                    autoSelectAudioId = lastAutoSelectAudioId,
                    resetSessionCounters = false,
                    forceResetRenderer = false
                )
            }
        } else {
            schedulePostSurfaceReset(forceTextureView = true, stopPlayerFirst = false) {
                player.setSeekParameters(SeekParameters.NEXT_SYNC)
                player.seekTo(resumeMs)
                player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            }
        }
        val msg = if (shouldEscalateToSw) {
            val swLabel = if (isFfmpegExtensionAvailable) "Software FFmpeg" else "Software Decoder"
            "Switched to $swLabel & refreshed surface…"
        } else {
            "Resetting video surface & decoder…"
        }
        onVideoFreezeRecovery?.invoke(
            if (shouldEscalateToSw) VideoFreezeRecoveryAction.FALLBACK_TO_SOFTWARE else VideoFreezeRecoveryAction.HARD_HARDWARE_RESET,
            msg
        )
    }

    private fun executeAutoVideoFreezeRecovery(action: VideoFreezeRecoveryAction) {
        val nowElapsed = SystemClock.elapsedRealtime()
        frameDropAnalyzer.markSeekOrTransition(nowElapsed)
        val currentPos = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
        val durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val isLive = player.isCurrentMediaItemLive
        val wasPlaying = player.playWhenReady || _state.value.isPlaying
        val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
        val snapshot = videoFreezeWatchdog.snapshot(nowElapsed)
        _state.update { it.copy(videoFreezeRecoveryCount = snapshot.totalRecoveries) }

        when (action) {
            VideoFreezeRecoveryAction.NONE -> Unit

            VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC -> {
                // Tier 1: Detach/re-attach surface, wait for fresh surface binding, then jump cleanly
                // to the NEXT IDR keyframe (+500ms / NEXT_SYNC) instead of snapping backwards into the same bad GOP.
                val resumeMs = VideoFreezeWatchdog.computeRecoveryResumePositionMs(
                    currentPositionMs = currentPos,
                    durationMs = durationMs,
                    isLiveStream = isLive,
                    forwardNudgeMs = 500L
                )
                schedulePostSurfaceReset(forceTextureView = false, stopPlayerFirst = false) {
                    player.setSeekParameters(SeekParameters.NEXT_SYNC)
                    player.seekTo(resumeMs)
                    player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    if (wasPlaying) {
                        player.playWhenReady = true
                    }
                }
                onVideoFreezeRecovery?.invoke(action, "Video frozen — resyncing frame…")
            }

            VideoFreezeRecoveryAction.HARD_HARDWARE_RESET,
            VideoFreezeRecoveryAction.SOFTWARE_HARD_RESET -> {
                // Tier 2 (or Software hard reset): Switch onto GPU-composed TextureView (breaks Android TV
                // SurfaceView HWC deadlocks), full renderer teardown, wait for fresh surface, and hop past
                // the corrupt GOP (+1.0s on HW, +2.0s on SW).
                bypassEdgeCacheForSession = true
                val nudgeMs = if (action == VideoFreezeRecoveryAction.SOFTWARE_HARD_RESET) 2_000L else 1_000L
                val resumeMs = VideoFreezeWatchdog.computeRecoveryResumePositionMs(
                    currentPositionMs = currentPos,
                    durationMs = durationMs,
                    isLiveStream = isLive,
                    forwardNudgeMs = nudgeMs
                )
                if (!targetUrl.isNullOrBlank()) {
                    activeVideoDecoderName = ""
                    schedulePostSurfaceReset(forceTextureView = true, stopPlayerFirst = true) {
                        prepareResolvedUrl(
                            targetUrl = targetUrl,
                            format = activeMediaFormat,
                            externalSubtitles = lastLoadedSubtitles,
                            externalAudios = lastLoadedExternalAudios,
                            startPositionMs = resumeMs,
                            autoPlay = wasPlaying,
                            autoSelectSubtitleId = lastAutoSelectSubtitleId,
                            autoSelectAudioId = lastAutoSelectAudioId,
                            resetSessionCounters = false,
                            forceResetRenderer = false
                        )
                    }
                } else {
                    schedulePostSurfaceReset(forceTextureView = true, stopPlayerFirst = false) {
                        player.setSeekParameters(SeekParameters.NEXT_SYNC)
                        player.seekTo(resumeMs)
                        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    }
                }
                onVideoFreezeRecovery?.invoke(action, "Video decoder reset — resuming…")
            }

            VideoFreezeRecoveryAction.FALLBACK_TO_SOFTWARE -> {
                // Tier 3 (after 2 HW retries): Blocklist the last known hung HW decoder (even if Tier 2
                // cleared activeVideoDecoderName!), force TextureView, wait for fresh surface, and switch
                // seamlessly to Software / NextLib FFmpeg just ahead of the stuck frame.
                bypassEdgeCacheForSession = true
                resolveStuckHardwareCodecName()?.let { sessionBlockedCodecs.add(it) }
                autoSwFallbackAttempted = true
                effectiveDecoderMode = VideoDecoderMode.SOFTWARE
                activeVideoDecoderName = ""
                val resumeMs = VideoFreezeWatchdog.computeRecoveryResumePositionMs(
                    currentPositionMs = currentPos,
                    durationMs = durationMs,
                    isLiveStream = isLive,
                    forwardNudgeMs = 1_000L
                )
                if (!targetUrl.isNullOrBlank()) {
                    schedulePostSurfaceReset(forceTextureView = true, stopPlayerFirst = true) {
                        prepareResolvedUrl(
                            targetUrl = targetUrl,
                            format = activeMediaFormat,
                            externalSubtitles = lastLoadedSubtitles,
                            externalAudios = lastLoadedExternalAudios,
                            startPositionMs = resumeMs,
                            autoPlay = wasPlaying,
                            autoSelectSubtitleId = lastAutoSelectSubtitleId,
                            autoSelectAudioId = lastAutoSelectAudioId,
                            resetSessionCounters = false,
                            forceResetRenderer = false
                        )
                    }
                }
                val swLabel = if (isFfmpegExtensionAvailable) "Software FFmpeg" else "Software Decoder"
                onVideoFreezeRecovery?.invoke(action, "Hardware video stuck — switched to $swLabel")
            }
        }
    }

    private fun triggerAutoHttp2Recovery(reason: String) {
        parallelPrefetchManager.clearMemoryOnly()
        externalAudioPrefetchManager.clearMemoryOnly()
        onTransportAutoFallback?.invoke(reason)
        val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
        // If playback is actively stalled/buffering on a stuck QUIC socket, immediately reconnect
        // over HTTP/2 IPv4 TCP at the exact playback millisecond instead of waiting for timeout.
        if (!targetUrl.isNullOrBlank() && player.playbackState == Player.STATE_BUFFERING) {
            val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
            val wasPlaying = player.playWhenReady
            prepareResolvedUrl(
                targetUrl = targetUrl,
                format = activeMediaFormat,
                externalSubtitles = lastLoadedSubtitles,
                startPositionMs = resumeMs,
                autoPlay = wasPlaying,
                autoSelectSubtitleId = lastAutoSelectSubtitleId,
                resetSessionCounters = false
            )
        }
    }

    /**
     * Updates the preferred [NetworkTransportMode] (Auto HTTP/3->HTTP/2, HTTP/2 TCP, or HTTP/3 QUIC).
     * Clears in-flight prefetch buffers and optionally reloads the active stream at the exact millisecond.
     */
    fun setPreferredTransportMode(mode: NetworkTransportMode, reloadActiveStream: Boolean = true) {
        val changed = preferredTransportMode != mode || quicWatchdog.isDemoted
        preferredTransportMode = mode
        quicWatchdog.reset()
        parallelPrefetchManager.clearMemoryOnly()
        externalAudioPrefetchManager.clearMemoryOnly()
        _state.update { it.copy(preferredTransportMode = mode) }
        if (changed && reloadActiveStream) {
            reloadActiveStreamAtCurrentPosition()
        }
    }

    @Volatile
    private var nordLynxTunnelActive: Boolean = false

    @Volatile
    private var nordLynxEndpointHost: String = ""

    /**
     * Applies updated Cloudflare 1.1.1.1 / Google 8.8.8.8 Private DNS and NordVPN (NordLynx or
     * SOCKS5) routing live across all streaming sockets, evicts stale pooled connections, and
     * seamlessly reloads any currently playing stream at the exact playback millisecond.
     */
    fun applyNetworkPrivacyConfig(
        dnsMode: PrivateDnsMode,
        nordConfig: DynamicSocksProxyManager.ActiveConfig,
        nordLynxActive: Boolean = false,
        nordLynxHost: String = "",
        reloadActiveStream: Boolean = true
    ) {
        val changed = fastDnsResolver.privateDnsMode != dnsMode ||
            socksProxyManager.config != nordConfig ||
            nordLynxTunnelActive != nordLynxActive ||
            !nordLynxEndpointHost.equals(nordLynxHost, ignoreCase = true)
        fastDnsResolver.setPrivateDnsMode(dnsMode)
        socksProxyManager.updateConfig(nordConfig)
        nordLynxTunnelActive = nordLynxActive
        nordLynxEndpointHost = nordLynxHost
        if (changed) {
            runCatching { okHttpClient.connectionPool.evictAll() }
            runCatching { streamingOkHttpClient.connectionPool.evictAll() }
            parallelPrefetchManager.clearMemoryOnly()
            externalAudioPrefetchManager.clearMemoryOnly()
            if (reloadActiveStream) {
                reloadActiveStreamAtCurrentPosition()
            }
        }
    }

    fun reloadActiveStreamAtCurrentPosition() {
        val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
        if (!targetUrl.isNullOrBlank()) {
            val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
            val wasPlaying = player.playWhenReady || _state.value.errorMessage != null
            prepareResolvedUrl(
                targetUrl = targetUrl,
                format = activeMediaFormat,
                externalSubtitles = lastLoadedSubtitles,
                startPositionMs = resumeMs,
                autoPlay = wasPlaying,
                autoSelectSubtitleId = lastAutoSelectSubtitleId,
                resetSessionCounters = false
            )
        }
    }

    /**
     * Immediately retries the current stream using [mode] (e.g. from the PlayerErrorCard "Try Software Decoder" button)
     * without permanently overriding the user's saved AUTO preference.
     */
    fun retryWithDecoderMode(mode: VideoDecoderMode) {
        val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri ?: return
        val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
        bypassEdgeCacheForSession = true
        effectiveDecoderMode = mode
        if (mode == VideoDecoderMode.HARDWARE) {
            sessionBlockedCodecs.removeIf { !DecoderFallbackHelper.isSoftwareCodecName(it) }
        } else if (mode == VideoDecoderMode.SOFTWARE) {
            sessionBlockedCodecs.removeIf { DecoderFallbackHelper.isSoftwareCodecName(it) }
        }
        autoSwFallbackAttempted = mode == VideoDecoderMode.SOFTWARE
        autoHwFallbackAttempted = mode == VideoDecoderMode.HARDWARE
        activeVideoDecoderName = ""
        prepareResolvedUrl(
            targetUrl = targetUrl,
            format = activeMediaFormat,
            externalSubtitles = lastLoadedSubtitles,
            startPositionMs = resumeMs,
            autoPlay = true,
            autoSelectSubtitleId = lastAutoSelectSubtitleId,
            resetSessionCounters = false,
            forceResetRenderer = true
        )
    }

    /**
     * Jumps past a single corrupted frame/GOP/HLS segment (+5s) with Edge Disk Cache bypassed
     * and decoder state freshly reset.
     */
    fun skipBadSegmentAndRetry(deltaMs: Long = 5_000L) {
        val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri ?: return
        val currentMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
        val durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
        val nextPos = (currentMs + deltaMs).let { candidate ->
            if (durationMs != null) candidate.coerceAtMost((durationMs - 1_000L).coerceAtLeast(0L)) else candidate
        }
        bypassEdgeCacheForSession = true
        sessionBlockedCodecs.clear()
        autoSwFallbackAttempted = false
        autoHwFallbackAttempted = false
        effectiveDecoderMode = preferredDecoderMode
        activeVideoDecoderName = ""
        prepareResolvedUrl(
            targetUrl = targetUrl,
            format = activeMediaFormat,
            externalSubtitles = lastLoadedSubtitles,
            startPositionMs = nextPos,
            autoPlay = true,
            autoSelectSubtitleId = lastAutoSelectSubtitleId,
            resetSessionCounters = false,
            forceResetRenderer = true
        )
    }

    private fun findCompatibleFallbackVideoTrack(): DecoderFallbackHelper.VideoTrackCandidate? {
        val candidates = mutableListOf<DecoderFallbackHelper.VideoTrackCandidate>()
        currentTracks.groups.forEachIndexed { groupIdx, group ->
            if (group.type != C.TRACK_TYPE_VIDEO) return@forEachIndexed
            for (trackIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(trackIdx)
                val height = fmt.height.takeIf { it > 0 } ?: 0
                val codecShort = fmt.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US).orEmpty()
                val label = buildString {
                    if (height > 0) append("${height}p") else append("Track ${trackIdx + 1}")
                    if (codecShort.isNotBlank()) append(" $codecShort")
                }
                candidates.add(
                    DecoderFallbackHelper.VideoTrackCandidate(
                        id = fmt.id ?: "v_${groupIdx}_$trackIdx",
                        groupIndex = groupIdx,
                        trackIndex = trackIdx,
                        mimeType = fmt.sampleMimeType,
                        height = height,
                        bitrate = fmt.bitrate.takeIf { it > 0 } ?: 0,
                        isSelected = group.isTrackSelected(trackIdx),
                        label = label
                    )
                )
            }
        }
        return DecoderFallbackHelper.pickCompatibleFallbackTrack(
            candidates = candidates,
            triedTrackIds = triedFallbackVideoTrackIds
        )
    }

    /**
     * Returns the currently active resolved CDN mirror URL (or primary media URI) so offline
     * downloads can start on the proven working node first.
     */
    fun getActiveResolvedUrl(): String? = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri

    /**
     * Returns the full deduplicated list of CDN candidate URLs for the current session.
     */
    fun getActiveCandidateUrls(): List<String> = candidateUrls.toList()

    /**
     * Manually hops to the next available CDN mirror node while preserving the exact playback timestamp.
     * Returns the new mirror host label if switched, or null if only one URL exists.
     */
    fun switchToNextCdnMirror(): String? {
        if (candidateUrls.size <= 1) return null
        val resumeMs = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.playWhenReady
        activeMirrorIndex = (activeMirrorIndex + 1) % candidateUrls.size
        val nextUrl = candidateUrls[activeMirrorIndex]
        val nextFormat = CdnMirrorResolver.resolveMirrorStreamFormat(
            targetUrl = nextUrl,
            fallbackFormat = activeMediaFormat,
            isFailoverSwitch = true
        )
        activeMediaFormat = nextFormat
        parallelPrefetchManager.resetSession()
        externalAudioPrefetchManager.resetSession()
        prepareResolvedUrl(
            targetUrl = nextUrl,
            format = nextFormat,
            externalSubtitles = lastLoadedSubtitles,
            startPositionMs = resumeMs,
            autoPlay = wasPlaying,
            autoSelectSubtitleId = lastAutoSelectSubtitleId,
            resetSessionCounters = false,
            externalAudios = lastLoadedExternalAudios,
            autoSelectAudioId = lastAutoSelectAudioId
        )
        return PlayerStatsFormatter.extractHostLabel(nextUrl, activeMediaIsLocal)
    }

    private fun prepareResolvedUrl(
        targetUrl: String,
        format: StreamFormat,
        externalSubtitles: List<Pair<ExternalSubtitle, Uri>>,
        startPositionMs: Long,
        autoPlay: Boolean,
        autoSelectSubtitleId: String?,
        resetSessionCounters: Boolean,
        forceResetRenderer: Boolean = false,
        externalAudios: List<ExternalAudioTrack> = lastLoadedExternalAudios,
        autoSelectAudioId: String? = lastAutoSelectAudioId
    ) {
        pendingAutoSelectSubtitleId = autoSelectSubtitleId
        pendingAutoSelectAudioId = autoSelectAudioId
        lastRequestedStartPosMs = startPositionMs.coerceAtLeast(0L)
        if (resetSessionCounters) {
            resetStatsSession(targetUrl, format)
        } else {
            activeMediaUri = targetUrl
            activeMediaFormat = format
            activeMediaIsLocal = targetUrl.startsWith("content://") || targetUrl.startsWith("file://")
            frameDropAnalyzer.markSeekOrTransition(SystemClock.elapsedRealtime())
        }

        val mimeType = MediaFormatDetector.resolveExoPlayerMimeType(format)

        val subtitleConfigs = externalSubtitles.mapIndexed { index, (sub, playableUri) ->
            val isTarget = sub.id == autoSelectSubtitleId ||
                (autoSelectSubtitleId == null && index == externalSubtitles.lastIndex)
            MediaItem.SubtitleConfiguration.Builder(playableUri)
                .setId(sub.id)
                .setMimeType(sub.mimeType)
                .setLabel("${sub.label} [${sub.formatBadge}]")
                .setLanguage("und")
                .setSelectionFlags(if (isTarget) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

        val safeStart = startPositionMs.coerceAtLeast(0L)
        val totalNodes = candidateUrls.size.coerceAtLeast(1)
        val currentHost = PlayerStatsFormatter.extractHostLabel(targetUrl, activeMediaIsLocal)

        _progressState.value = PlaybackProgressState(
            currentPositionMs = safeStart,
            bufferedPositionMs = safeStart,
            durationMs = _progressState.value.durationMs.takeIf { !resetSessionCounters } ?: 0L,
            isLiveStream = false
        )
        _state.update {
            it.copy(
                errorMessage = null,
                isDecoderError = false,
                failedDecoderName = null,
                isBuffering = true,
                subtitlesDisabled = false,
                currentPositionMs = safeStart,
                bufferedPositionMs = safeStart,
                activeCdnIndex = activeMirrorIndex + 1,
                totalCdnNodes = totalNodes,
                activeCdnHost = currentHost,
                activeVideoDecoderName = activeVideoDecoderName,
                preferredDecoderMode = preferredDecoderMode,
                effectiveDecoderMode = effectiveDecoderMode,
                preferredTransportMode = preferredTransportMode
            )
        }

        if (subtitleConfigs.isNotEmpty()) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }

        if (forceResetRenderer) {
            // Detach surface BEFORE stopping so GPU MediaCodec or FFmpeg CPU ANativeWindow
            // releases its BufferQueue lock cleanly (prevents MediaCodec.configure() conflicts),
            // then stop/clear media items and trim 64 KB Java-heap segments immediately.
            player.clearVideoSurface()
            player.stop()
            player.clearMediaItems()
            allocator.trim()
            _state.update {
                it.copy(
                    surfaceResetToken = it.surfaceResetToken + 1,
                    ffmpegAvailable = isFfmpegExtensionAvailable
                )
            }
        } else {
            _state.update { it.copy(ffmpegAvailable = isFfmpegExtensionAvailable) }
        }

        val isHlsSource = mimeType == MimeTypes.APPLICATION_M3U8 ||
            format == StreamFormat.HLS ||
            format == StreamFormat.M3U8 ||
            targetUrl.contains(".m3u8", ignoreCase = true)

        val needsExplicitMerge = externalAudios.isNotEmpty() || (isHlsSource && subtitleConfigs.isNotEmpty())

        val rawPrimarySource: MediaSource = if (isHlsSource) {
            val baseItem = MediaItem.Builder()
                .setUri(Uri.parse(targetUrl))
                .setMimeType(MimeTypes.APPLICATION_M3U8)
                .build()
            hlsMediaSourceFactory.createMediaSource(baseItem)
        } else {
            val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(targetUrl))
            if (!needsExplicitMerge) {
                mediaItemBuilder.setSubtitleConfigurations(subtitleConfigs)
            }
            if (mimeType != null) {
                mediaItemBuilder.setMimeType(mimeType)
            }
            mediaSourceFactory.createMediaSource(mediaItemBuilder.build())
        }

        // Wrap ONLY the primary source in AudioSyncMediaSource so embedded audio & embedded subtitles
        // shift cleanly without ever double-shifting external audio or external subtitle tracks.
        val syncedPrimarySource: MediaSource = AudioSyncMediaSource(
            mediaSource = rawPrimarySource,
            audioDelayUsProvider = { audioDelayUs.get() },
            subtitleDelayUsProvider = { subtitleDelayUs.get() },
            onFirstTrackPts = { trackType, rawPtsUs ->
                autoSyncEngine.recordFirstTrackPts(trackType, rawPtsUs)
            }
        )

        val finalMediaSource: MediaSource = if (!needsExplicitMerge) {
            syncedPrimarySource
        } else {
            val mergedChildren = ArrayList<MediaSource>(1 + externalAudios.size + subtitleConfigs.size)
            mergedChildren.add(syncedPrimarySource)
            externalAudios.forEach { extAudio ->
                mergedChildren.add(buildSyncedExternalAudioSource(extAudio))
            }
            subtitleConfigs.forEach { subConfig ->
                mergedChildren.add(
                    SubtitleMediaSourceBuilder.buildMediaSource(
                        subConfig = subConfig,
                        dataSourceFactory = directDataSourceFactory,
                        loadErrorHandlingPolicy = loadErrorHandlingPolicy
                    )
                )
            }
            MergingMediaSource(
                /* adjustPeriodTimeOffsets = */ true,
                /* clipDurations = */ true,
                *mergedChildren.toTypedArray()
            )
        }

        val expectExternalAudioActive = autoSelectAudioId != null ||
            (externalAudios.isNotEmpty() && _state.value.isExternalAudioActive)
        val effectiveStartMs = AudioDelayMath.computeRealignSeekPositionMs(
            currentPositionMs = safeStart,
            audioDelayMs = _state.value.audioDelayMs,
            isExternalAudioActive = expectExternalAudioActive
        )
        // Resume-aware HLS prefetching: start warming from the exact Continue Watching / seek target
        // instead of wasting bandwidth on segments 0..2 when resuming deep into a film or episode.
        parallelPrefetchManager.setTargetStartPositionMs(effectiveStartMs)
        externalAudioPrefetchManager.setTargetStartPositionMs(effectiveStartMs)
        if (!activeMediaIsLocal) {
            StreamingNetworkEngine.prewarmOrigin(targetUrl, streamingOkHttpClient)
        }
        externalAudios.forEach { extAudio ->
            if (!extAudio.url.startsWith("content://") && !extAudio.url.startsWith("file://")) {
                StreamingNetworkEngine.prewarmMediaManifest(
                    mediaUrl = extAudio.url,
                    okHttpClient = streamingOkHttpClient,
                    headers = activeHeaders
                )
            }
        }
        cancelPendingAudioDelayRealign()
        player.setMediaSource(finalMediaSource, effectiveStartMs)
        player.prepare()
        setVolumePercent(_state.value.volumePercent)
        player.playWhenReady = autoPlay
    }

    private fun buildSyncedExternalAudioSource(extAudio: ExternalAudioTrack): MediaSource {
        val itemBuilder = MediaItem.Builder().setUri(Uri.parse(extAudio.url))
        val rawSource: MediaSource = when {
            extAudio.isHls -> {
                itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
                externalAudioHlsFactory.createMediaSource(itemBuilder.build())
            }
            extAudio.isDash -> {
                itemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
                externalAudioGenericFactory.createMediaSource(itemBuilder.build())
            }
            else -> externalAudioGenericFactory.createMediaSource(itemBuilder.build())
        }
        val audioOnly = AudioOnlyFilteringMediaSource(rawSource, extAudio)
        return ExternalAudioSyncMediaSource(
            mediaSource = audioOnly,
            audioDelayUsProvider = { audioDelayUs.get() }
        )
    }

    private fun isRecoverableCdnError(error: PlaybackException): Boolean {
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> true
            else -> false
        }
    }

    private fun resetStatsSession(mediaUri: String, format: StreamFormat) {
        activeMediaUri = mediaUri
        activeMediaFormat = format
        activeMediaIsLocal = mediaUri.startsWith("content://") || mediaUri.startsWith("file://")
        windowBytesLoaded.set(0L)
        sessionBytesLoaded.set(0L)
        droppedFramesCount.set(0L)
        frameDropAnalyzer.reset(SystemClock.elapsedRealtime())
        renderedFrameCallbackCount.set(0L)
        videoFreezeWatchdog.resetForNewMedia(SystemClock.elapsedRealtime())
        hasReachedReadyOnce = false
        rebufferCount = 0
        rebufferStartedAtElapsedMs = 0L
        totalRebufferMs = 0L
        lastStatsSampleElapsedMs = SystemClock.elapsedRealtime()
        networkHistory.clear()
        bufferHistory.clear()
        val prefetchSnapshot = parallelPrefetchManager.snapshotStats()
        _networkStats.value = PlayerNetworkStats(
            streamHost = PlayerStatsFormatter.extractHostLabel(mediaUri, activeMediaIsLocal),
            streamFormatLabel = format.label,
            isLocalSource = activeMediaIsLocal,
            playbackStateLabel = "BUFFERING",
            targetBufferBytes = targetBufferBytes,
            asyncQueueingActive = asyncQueueingEnabled,
            activeCdnIndex = activeMirrorIndex + 1,
            totalCdnNodes = candidateUrls.size.coerceAtLeast(1),
            cdnFailoverCount = cdnFailoverCount,
            diskCacheUsedBytes = MediaEdgeCache.usedBytes(),
            diskCacheMaxBytes = MediaEdgeCache.maxBytes(),
            networkTransportLabel = httpDataSourceFactory.activeTransportLabel(),
            isRamDirectCacheMode = isRamDirectCacheMode,
            prefetchDepth = prefetchSnapshot.activeDepth,
            prefetchHitRatePercent = prefetchSnapshot.hitRatePercent,
            prefetchHits = prefetchSnapshot.cacheHits,
            privateDnsMode = fastDnsResolver.privateDnsMode,
            nordVpnActive = nordLynxTunnelActive || socksProxyManager.isProxyActive,
            nordVpnServerHost = nordLynxEndpointHost.ifBlank { socksProxyManager.config.host },
            systemVpnActive = SystemVpnMonitor.isSystemVpnActive(appContext)
        )
    }

    /**
     * Syncs live position into the isolated [progressState] flow without triggering full-screen
     * recompositions of [state] subscribers.
     */
    fun syncPlaybackProgress() {
        val pos = player.currentPosition.coerceAtLeast(0L)
        val buffered = player.bufferedPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val isLive = player.isCurrentMediaItemLive
        val bufferAheadMs = (buffered - pos).coerceAtLeast(0L)
        parallelPrefetchManager.setLowBufferMode(bufferAheadMs < 8_000L)
        val nowElapsed = SystemClock.elapsedRealtime()
        val isSwDec = DecoderFallbackHelper.isSoftwareCodecName(activeVideoDecoderName) ||
            effectiveDecoderMode == VideoDecoderMode.SOFTWARE
        val fdSnap = frameDropAnalyzer.snapshot(nowElapsed, isSoftwareDecoder = isSwDec)
        parallelPrefetchManager.setCpuThrottleMode(fdSnap.shouldThrottlePrefetch)

        val isPlayingNow = player.isPlaying
        lastObservedPosMs.set(pos)
        lastObservedPosElapsedMs.set(nowElapsed)
        lastObservedIsPlaying.set(isPlayingNow)
        lastObservedSpeed = player.playbackParameters.speed.coerceAtLeast(0.25f)

        // Evaluate Silent Video Freeze Watchdog + Auto-Sync Engine on ticks while media is loaded.
        if (hasLoadedMedia()) {
            val hasActiveVideoTrack = player.videoFormat != null ||
                (_state.value.videoWidth > 0 && _state.value.videoHeight > 0) ||
                _state.value.videoTracks.any { it.isSelected }
            val counters = player.videoDecoderCounters?.also { it.ensureUpdated() }
            val decoderRendered = counters?.renderedOutputBufferCount?.toLong() ?: 0L
            val decoderDropped = maxOf(
                (counters?.droppedBufferCount?.toLong() ?: 0L) +
                    (counters?.droppedToKeyframeCount?.toLong() ?: 0L),
                droppedFramesCount.get()
            )
            val callbackFrames = renderedFrameCallbackCount.get()
            val canFallbackToSoftware = preferredDecoderMode != VideoDecoderMode.HARDWARE &&
                effectiveDecoderMode != VideoDecoderMode.SOFTWARE
            val freezeEval = videoFreezeWatchdog.evaluate(
                nowElapsedMs = nowElapsed,
                isPlaying = isPlayingNow,
                isPlaybackReady = player.playbackState == Player.STATE_READY,
                hasActiveVideoTrack = hasActiveVideoTrack,
                isBackgroundAudioActive = isVideoSurfaceBackgrounded,
                playbackPositionMs = pos,
                playbackSpeed = player.playbackParameters.speed,
                decoderRenderedCount = decoderRendered,
                callbackFrameCount = callbackFrames,
                isSoftwareDecoder = isSwDec,
                canFallbackToSoftware = canFallbackToSoftware,
                droppedFrameCount = decoderDropped,
                playWhenReady = player.playWhenReady,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                bufferAheadMs = bufferAheadMs
            )
            if (freezeEval.action != VideoFreezeRecoveryAction.NONE) {
                executeAutoVideoFreezeRecovery(freezeEval.action)
            }

            if (autoSyncEnabled && nowElapsed - lastAutoSyncEvalElapsedMs >= 3_000L) {
                lastAutoSyncEvalElapsedMs = nowElapsed
                evaluateAutoSyncTick(currentPositionMs = pos, nowElapsedMs = nowElapsed)
            }
        }

        val cur = _progressState.value
        val loopStart = activeAbLoopStartMs
        val loopEnd = activeAbLoopEndMs
        if (loopStart != null && loopEnd != null && loopEnd > loopStart + 500L && pos >= loopEnd) {
            seekTo(loopStart)
            return
        }
        if (pos == cur.currentPositionMs &&
            buffered == cur.bufferedPositionMs &&
            dur == cur.durationMs &&
            isLive == cur.isLiveStream
        ) {
            return
        }
        _progressState.value = PlaybackProgressState(
            currentPositionMs = pos,
            bufferedPositionMs = buffered,
            durationMs = dur,
            isLiveStream = isLive
        )
    }

    /**
     * Snapshots live network speed, byte throughput, buffer health, allocator memory, JVM heap,
     * and video/audio codecs for the YouTube-style Stats for Nerds overlay.
     * Called only when the stats overlay is enabled so overhead is zero when hidden.
     */
    fun syncNetworkStats() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val elapsedSec = ((nowElapsed - lastStatsSampleElapsedMs).coerceAtLeast(250L)) / 1000.0
        lastStatsSampleElapsedMs = nowElapsed

        val bytesInWindow = windowBytesLoaded.getAndSet(0L)
        val activityBytesPerSec = (bytesInWindow / elapsedSec).toLong().coerceAtLeast(0L)

        val meterBps = bandwidthMeter.bitrateEstimate.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val connectionBps = when {
            latestBandwidthEstimateBps > 0L -> latestBandwidthEstimateBps
            meterBps > 0L -> meterBps
            activityBytesPerSec > 0L -> activityBytesPerSec * 8L
            else -> 0L
        }

        val currentPos = player.currentPosition.coerceAtLeast(0L)
        val bufferedPos = player.bufferedPosition.coerceAtLeast(0L)
        val bufferAheadMs = (bufferedPos - currentPos).coerceAtLeast(0L)
        val allocatedBytes = allocator.totalBytesAllocated.toLong().coerceAtLeast(0L)

        val runtime = Runtime.getRuntime()
        val jvmUsedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val jvmMaxBytes = runtime.maxMemory().coerceAtLeast(1L)

        val activeRebufferMs = if (rebufferStartedAtElapsedMs > 0L) {
            totalRebufferMs + (nowElapsed - rebufferStartedAtElapsedMs).coerceAtLeast(0L)
        } else {
            totalRebufferMs
        }

        if (networkHistory.size >= SPARKLINE_HISTORY_SIZE) networkHistory.removeFirst()
        networkHistory.addLast((activityBytesPerSec / 1024f).coerceAtLeast(0f))

        if (bufferHistory.size >= SPARKLINE_HISTORY_SIZE) bufferHistory.removeFirst()
        bufferHistory.addLast((bufferAheadMs / 1000f).coerceAtLeast(0f))

        val videoFmt = player.videoFormat
        val audioFmt = player.audioFormat
        val stateLabel = when (player.playbackState) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> if (player.isPlaying) "PLAYING" else "PAUSED"
            Player.STATE_ENDED -> "ENDED"
            else -> "IDLE"
        }

        val prefetchSnapshot = parallelPrefetchManager.snapshotStats()
        val isSwDec = DecoderFallbackHelper.isSoftwareCodecName(activeVideoDecoderName) ||
            effectiveDecoderMode == VideoDecoderMode.SOFTWARE
        val fdSnap = frameDropAnalyzer.snapshot(nowElapsed, isSoftwareDecoder = isSwDec)
        val freezeSnap = videoFreezeWatchdog.snapshot(nowElapsed)
        parallelPrefetchManager.setCpuThrottleMode(fdSnap.shouldThrottlePrefetch)
        _networkStats.value = PlayerNetworkStats(
            streamHost = PlayerStatsFormatter.extractHostLabel(activeMediaUri, activeMediaIsLocal),
            streamFormatLabel = activeMediaFormat.label,
            isLocalSource = activeMediaIsLocal,
            playbackStateLabel = stateLabel,
            connectionSpeedBps = connectionBps,
            networkActivityBytesPerSec = activityBytesPerSec,
            sessionDownloadedBytes = sessionBytesLoaded.get(),
            bufferHealthMs = bufferAheadMs,
            bufferedPercent = player.bufferedPercentage.coerceIn(0, 100),
            allocatedBufferBytes = allocatedBytes,
            targetBufferBytes = targetBufferBytes,
            jvmHeapUsedBytes = jvmUsedBytes,
            jvmHeapMaxBytes = jvmMaxBytes,
            rebufferCount = rebufferCount,
            totalRebufferMs = activeRebufferMs,
            videoWidth = videoFmt?.width?.takeIf { it > 0 } ?: _state.value.videoWidth,
            videoHeight = videoFmt?.height?.takeIf { it > 0 } ?: _state.value.videoHeight,
            videoFps = videoFmt?.frameRate?.takeIf { it > 0f } ?: 0f,
            videoCodec = PlayerStatsFormatter.formatCodecLabel(videoFmt?.codecs, videoFmt?.sampleMimeType),
            videoBitrateBps = videoFmt?.bitrate?.takeIf { it > 0 } ?: 0,
            audioCodec = PlayerStatsFormatter.formatCodecLabel(audioFmt?.codecs, audioFmt?.sampleMimeType),
            audioChannels = audioFmt?.channelCount?.takeIf { it > 0 } ?: 0,
            audioSampleRateHz = audioFmt?.sampleRate?.takeIf { it > 0 } ?: 0,
            audioBitrateBps = audioFmt?.bitrate?.takeIf { it > 0 } ?: 0,
            droppedFrames = fdSnap.totalDropped,
            liveDroppedFramesPerSec = fdSnap.liveDropsPerSec,
            steadyDroppedFrames = fdSnap.steadyDropped,
            seekJoinDroppedFrames = fdSnap.seekJoinDropped,
            frameDropDiagnosis = fdSnap.diagnosis,
            asyncQueueingActive = asyncQueueingEnabled,
            activeCdnIndex = activeMirrorIndex + 1,
            totalCdnNodes = candidateUrls.size.coerceAtLeast(1),
            cdnFailoverCount = cdnFailoverCount,
            diskCacheUsedBytes = MediaEdgeCache.usedBytes(),
            diskCacheMaxBytes = MediaEdgeCache.maxBytes(),
            networkTransportLabel = httpDataSourceFactory.activeTransportLabel(),
            isRamDirectCacheMode = isRamDirectCacheMode,
            prefetchDepth = prefetchSnapshot.activeDepth,
            prefetchHitRatePercent = prefetchSnapshot.hitRatePercent,
            prefetchHits = prefetchSnapshot.cacheHits,
            activeVideoDecoderName = activeVideoDecoderName,
            effectiveDecoderMode = effectiveDecoderMode,
            renderedVideoFps = freezeSnap.renderedFps,
            videoFreezeRecoveryCount = freezeSnap.totalRecoveries,
            videoFreezeStatus = freezeSnap.status,
            videoFreezeStatusLabel = freezeSnap.statusSummary,
            isVideoFreezeDetected = freezeSnap.isFreezeDetected,
            privateDnsMode = fastDnsResolver.privateDnsMode,
            nordVpnActive = nordLynxTunnelActive || socksProxyManager.isProxyActive,
            nordVpnServerHost = nordLynxEndpointHost.ifBlank { socksProxyManager.config.host },
            systemVpnActive = SystemVpnMonitor.isSystemVpnActive(appContext),
            autoSyncSummary = if (autoSyncEnabled) _autoSyncState.value.headline else "Off",
            avClockSkewMs = if (autoSyncEnabled) _autoSyncState.value.liveAvClockSkewMs else 0L,
            audioOutputRouteLabel = _autoSyncState.value.audioOutputRoute.label,
            networkActivityHistoryKBps = networkHistory.toList(),
            bufferHealthHistorySec = bufferHistory.toList()
        )
    }

    /**
     * Immediately stops playback, detaches video surfaces (releasing 4K GPU/CPU ION buffers),
     * clears media items and calls allocator.trim() (returning 64 KB segments immediately to GC),
     * and releases native audio DSP effects before navigating back to HomeScreen.
     */
    fun stopAndTrimBuffers() {
        cancelPendingAudioDelayRealign()
        mkvInspectJob?.cancel()
        mkvInspectJob = null
        speechVadAudioProcessor.captureEnabled = false
        autoSyncEngine.resetForNewMedia()
        _autoSyncState.value = if (autoSyncEnabled) AutoSyncSnapshot() else AutoSyncSnapshot.disabled()
        syncPlaybackProgress()
        parallelPrefetchManager.resetSession()
        externalAudioPrefetchManager.resetSession()
        player.playWhenReady = false
        detachVideoFrameMetadataListenerIfNeeded()
        player.clearVideoSurface()
        player.stop()
        player.clearMediaItems()
        allocator.trim()
        volumeBooster.release()
        currentTracks = Tracks.EMPTY
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                playbackState = Player.STATE_IDLE,
                currentPositionMs = _progressState.value.currentPositionMs,
                bufferedPositionMs = 0L,
                durationMs = _progressState.value.durationMs
            )
        }
    }

    fun hasLoadedMedia(): Boolean = player.mediaItemCount > 0 && player.playbackState != Player.STATE_IDLE

    fun togglePlayPause() {
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
            player.play()
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        cancelPendingAudioDelayRealign()
        cancelPendingSurfaceRecovery()
        val clamped = positionMs.coerceAtLeast(0L)
        val effectiveSeekMs = AudioDelayMath.computeRealignSeekPositionMs(
            currentPositionMs = clamped,
            audioDelayMs = _state.value.audioDelayMs,
            durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L },
            isExternalAudioActive = _state.value.isExternalAudioActive
        )
        val nowElapsed = SystemClock.elapsedRealtime()
        frameDropAnalyzer.markSeekOrTransition(nowElapsed)
        videoFreezeWatchdog.markSeekOrTransition(nowElapsed, resetConsecutiveBudget = true)
        autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
        lastObservedPosMs.set(clamped)
        lastObservedPosElapsedMs.set(nowElapsed)
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        player.seekTo(effectiveSeekMs)
        _progressState.update { it.copy(currentPositionMs = clamped) }
    }

    fun seekBy(deltaMs: Long) {
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val clamped = if (duration != null) target.coerceAtMost(duration) else target
        seekTo(clamped)
    }

    @Volatile private var activeAbLoopStartMs: Long? = null
    @Volatile private var activeAbLoopEndMs: Long? = null
    @Volatile private var sleepFadeMultiplier: Float = 1.0f
    @Volatile private var savedBaseSpeed: Float = 1.0f

    fun setAbLoopBounds(startMs: Long?, endMs: Long?) {
        activeAbLoopStartMs = startMs
        activeAbLoopEndMs = endMs
    }

    fun setPlaybackSpeed(speed: Float) {
        savedBaseSpeed = speed
        player.playbackParameters = PlaybackParameters(speed)
        _state.update { it.copy(playbackSpeed = speed, temporarySpeedActive = false) }
    }

    fun setTemporarySpeed(tempSpeed: Float?) {
        if (tempSpeed != null) {
            if (!_state.value.temporarySpeedActive) {
                savedBaseSpeed = _state.value.playbackSpeed
            }
            player.playbackParameters = PlaybackParameters(tempSpeed)
            _state.update { it.copy(temporarySpeedActive = true) }
        } else {
            player.playbackParameters = PlaybackParameters(savedBaseSpeed)
            _state.update { it.copy(playbackSpeed = savedBaseSpeed, temporarySpeedActive = false) }
        }
    }

    fun setVolumePercent(percent: Int) {
        val clamped = AudioBoostMath.clampPercent(percent)
        val baseVol = AudioBoostMath.computePlayerVolume(clamped)
        player.volume = (baseVol * sleepFadeMultiplier).coerceIn(0f, 1f)
        volumeBooster.applyBoost(clamped, fallbackAudioSessionId = player.audioSessionId)
        _state.update { it.copy(volumePercent = clamped) }
    }

    fun setSleepFadeMultiplier(multiplier: Float) {
        sleepFadeMultiplier = multiplier.coerceIn(0f, 1f)
        val baseVol = AudioBoostMath.computePlayerVolume(_state.value.volumePercent)
        player.volume = (baseVol * sleepFadeMultiplier).coerceIn(0f, 1f)
    }

    fun setNightModeAudio(enabled: Boolean) {
        volumeBooster.setNightModeEnabled(enabled, fallbackAudioSessionId = player.audioSessionId)
        _state.update { it.copy(nightModeAudioEnabled = enabled) }
    }

    fun applyPreferredLanguages(audioLangCode: String, subtitleLangCode: String) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (audioLangCode.isBlank()) {
            builder.setPreferredAudioLanguages()
        } else {
            builder.setPreferredAudioLanguage(audioLangCode)
        }
        when {
            subtitleLangCode.equals("off", ignoreCase = true) -> {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                builder.setPreferredTextLanguages()
            }
            subtitleLangCode.isBlank() -> {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                builder.setPreferredTextLanguages()
            }
            else -> {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                builder.setPreferredTextLanguage(subtitleLangCode)
            }
        }
        player.trackSelectionParameters = builder.build()
        _state.update { it.copy(subtitlesDisabled = subtitleLangCode.equals("off", ignoreCase = true)) }
    }

    fun setAudioDelayMs(
        delayMs: Long,
        realignPlayback: Boolean = true,
        debounceMs: Long = 0L
    ) {
        val clamped = AudioDelayMath.clampDelayMs(delayMs)
        val previous = _state.value.audioDelayMs
        audioDelayUs.set(clamped * 1_000L)
        _state.update { it.copy(audioDelayMs = clamped) }
        if (clamped != previous) {
            autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
        }
        if (realignPlayback && clamped != previous) {
            scheduleAudioDelayRealign(targetDelayMs = clamped, debounceMs = debounceMs)
        }
    }

    fun adjustAudioDelayMs(deltaMs: Long): Long {
        val next = AudioDelayMath.clampDelayMs(_state.value.audioDelayMs + deltaMs)
        setAudioDelayMs(next, realignPlayback = true, debounceMs = 180L)
        return next
    }

    fun resetAudioDelayMs() {
        setAudioDelayMs(0L, realignPlayback = true, debounceMs = 0L)
    }

    /**
     * Shifts embedded subtitle track timestamps (`C.TRACK_TYPE_TEXT` via [AudioSyncMediaSource])
     * in real time with an in-buffer micro-seek so MKV VobSub/PGS/SRT/ASS and MP4/HLS embedded
     * captions sync cleanly without reloading the video stream.
     */
    fun setEmbeddedSubtitleDelayMs(
        delayMs: Long,
        realignPlayback: Boolean = true
    ) {
        val clamped = AudioDelayMath.clampDelayMs(delayMs)
        val previous = subtitleDelayUs.get() / 1_000L
        currentSubtitleOffsetMsForSync = clamped
        subtitleDelayUs.set(clamped * 1_000L)
        if (clamped != previous) {
            autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
            if (realignPlayback) {
                scheduleAudioDelayRealign(targetDelayMs = _state.value.audioDelayMs, debounceMs = 120L)
            }
        }
    }

    fun updateTrackedSubtitleOffsetForAutoSync(offsetMs: Long) {
        currentSubtitleOffsetMsForSync = AudioDelayMath.clampDelayMs(offsetMs)
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        if (autoSyncEnabled == enabled && (enabled || _autoSyncState.value.status == AutoSyncStatus.DISABLED)) {
            return
        }
        autoSyncEnabled = enabled
        if (!enabled) {
            mkvInspectJob?.cancel()
            mkvInspectJob = null
            speechVadAudioProcessor.captureEnabled = false
            autoSyncEngine.resetForNewMedia()
            _autoSyncState.value = AutoSyncSnapshot.disabled()
        } else {
            if (hasLoadedMedia() && lastAutoSyncMediaUrl.isNotBlank()) {
                val posMs = player.currentPosition.coerceAtLeast(0L)
                resetAutoSyncForMedia(
                    initialUrl = lastAutoSyncMediaUrl,
                    headers = lastAutoSyncMediaHeaders,
                    startPosMs = posMs
                )
            } else {
                _autoSyncState.value = AutoSyncSnapshot()
            }
        }
    }

    fun recordSubtitleCueState(hasActiveCues: Boolean) {
        if (!autoSyncEnabled || !hasLoadedMedia()) return
        val posMs = player.currentPosition.coerceAtLeast(0L)
        autoSyncEngine.recordSubtitleCueState(mediaPositionMs = posMs, hasActiveCues = hasActiveCues)
    }

    fun triggerAutoSyncScanNow() {
        if (!autoSyncEnabled) {
            _autoSyncState.value = AutoSyncSnapshot.disabled()
            return
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        lastAutoSyncEvalElapsedMs = nowElapsed
        autoSyncEngine.setAudioOutputRoute(AutoSyncEngine.detectAudioOutputRoute(appContext))
        val posMs = if (hasLoadedMedia()) player.currentPosition.coerceAtLeast(0L) else 0L
        evaluateAutoSyncTick(currentPositionMs = posMs, nowElapsedMs = nowElapsed)
    }

    fun setProgressiveFpsDriftCompensation(enabled: Boolean) {
        autoSyncEngine.setProgressiveFpsDriftEnabled(enabled)
        val audit = autoSyncEngine.getMkvAudit()
        if (enabled && audit.fpsDriftKind != FpsDriftKind.NONE && hasLoadedMedia()) {
            val posMs = player.currentPosition.coerceAtLeast(0L)
            val estDelay = audit.estimatedProgressiveDriftMsAt(posMs)
            if (abs(estDelay - _state.value.audioDelayMs) >= 100L) {
                setAudioDelayMs(estDelay, realignPlayback = true, debounceMs = 0L)
            }
        }
        triggerAutoSyncScanNow()
    }

    private fun resetAutoSyncForMedia(
        initialUrl: String,
        headers: Map<String, String>,
        startPosMs: Long
    ) {
        lastAutoSyncMediaUrl = initialUrl
        lastAutoSyncMediaHeaders = headers
        mkvInspectJob?.cancel()
        mkvInspectJob = null
        autoSyncEngine.resetForNewMedia()
        if (!autoSyncEnabled) {
            speechVadAudioProcessor.captureEnabled = false
            _autoSyncState.value = AutoSyncSnapshot.disabled()
            return
        }
        val route = AutoSyncEngine.detectAudioOutputRoute(appContext)
        autoSyncEngine.setAudioOutputRoute(route)
        lastObservedPosMs.set(startPosMs.coerceAtLeast(0L))
        lastObservedPosElapsedMs.set(SystemClock.elapsedRealtime())
        lastAutoSyncEvalElapsedMs = 0L
        speechVadAudioProcessor.captureEnabled = true
        _autoSyncState.value = autoSyncEngine.analyzeAndSnapshot(
            isPcmObserving = speechVadAudioProcessor.isObservingPcm,
            currentAudioDelayMs = _state.value.audioDelayMs,
            currentSubtitleOffsetMs = currentSubtitleOffsetMsForSync,
            currentPositionMs = startPosMs,
            nowMs = SystemClock.elapsedRealtime()
        )
        // Inspect MKV/WebM container track durations & FPS in the background (128 KB head+tail peek)
        if (MkvSyncInspector.isCandidateMkvUri(initialUrl) ||
            initialUrl.startsWith("http://", ignoreCase = true) ||
            initialUrl.startsWith("https://", ignoreCase = true) ||
            initialUrl.startsWith("file://", ignoreCase = true)
        ) {
            mkvInspectJob = syncScope.launch {
                val audit = MkvSyncInspector.inspectUri(initialUrl, headers)
                if (autoSyncEnabled && audit.isMatroska) {
                    autoSyncEngine.setMkvAudit(audit)
                    val snap = autoSyncEngine.analyzeAndSnapshot(
                        isPcmObserving = speechVadAudioProcessor.isObservingPcm,
                        currentAudioDelayMs = _state.value.audioDelayMs,
                        currentSubtitleOffsetMs = currentSubtitleOffsetMsForSync,
                        currentPositionMs = lastObservedPosMs.get(),
                        nowMs = SystemClock.elapsedRealtime()
                    )
                    if (autoSyncEnabled) {
                        _autoSyncState.value = snap
                    }
                }
            }
        }
    }

    private fun evaluateAutoSyncTick(currentPositionMs: Long, nowElapsedMs: Long) {
        if (!autoSyncEnabled) return
        // Refresh route (handles Bluetooth headset connect/disconnect mid-playback)
        autoSyncEngine.setAudioOutputRoute(AutoSyncEngine.detectAudioOutputRoute(appContext))

        // If progressive 24.000<->23.976 FPS drift tracking is enabled, smoothly keep audio locked
        // within +/-150 ms without jarring micro-seeks.
        if (autoSyncEngine.isProgressiveFpsDriftEnabled()) {
            val audit = autoSyncEngine.getMkvAudit()
            if (audit.fpsDriftKind != FpsDriftKind.NONE && currentPositionMs > 15_000L) {
                val targetDelay = audit.estimatedProgressiveDriftMsAt(currentPositionMs)
                if (abs(targetDelay - _state.value.audioDelayMs) >= 150L) {
                    setAudioDelayMs(targetDelay, realignPlayback = true, debounceMs = 0L)
                }
            }
        }

        val audioDelaySnapshot = _state.value.audioDelayMs
        val subOffsetSnapshot = currentSubtitleOffsetMsForSync
        val isPcm = speechVadAudioProcessor.isObservingPcm
        syncScope.launch {
            if (!autoSyncEnabled) return@launch
            val snap = autoSyncEngine.analyzeAndSnapshot(
                isPcmObserving = isPcm,
                currentAudioDelayMs = audioDelaySnapshot,
                currentSubtitleOffsetMs = subOffsetSnapshot,
                currentPositionMs = currentPositionMs,
                nowMs = nowElapsedMs
            )
            if (autoSyncEnabled) {
                _autoSyncState.value = snap
            }
        }
    }

    private fun cancelPendingAudioDelayRealign() {
        pendingAudioDelayRealign?.let { mainHandler.removeCallbacks(it) }
        pendingAudioDelayRealign = null
        pendingAudioRealignAnchorMs = null
    }

    /**
     * Performs an in-buffer exact micro-seek so [AudioSyncMediaSource] flushes `AudioSink` and
     * applies the updated audio timestamp offset immediately (even for fine ±25ms/±50ms changes
     * below DefaultAudioSink's 200ms discontinuity threshold) across HLS muxed/demuxed segments,
     * DASH, MKV, MP4, PCM, FFmpeg, and HDMI passthrough without reloading the stream.
     */
    private fun scheduleAudioDelayRealign(targetDelayMs: Long, debounceMs: Long) {
        pendingAudioDelayRealign?.let { mainHandler.removeCallbacks(it) }
        pendingAudioDelayRealign = null

        if (!hasLoadedMedia() ||
            player.playbackState == Player.STATE_IDLE ||
            player.playbackState == Player.STATE_ENDED
        ) {
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val anchorMs = if (pendingAudioRealignAnchorMs != null &&
            (nowElapsed - pendingAudioRealignSetAtMs) < 2_500L
        ) {
            pendingAudioRealignAnchorMs!!
        } else {
            player.currentPosition.coerceAtLeast(0L).also {
                pendingAudioRealignAnchorMs = it
                pendingAudioRealignSetAtMs = nowElapsed
            }
        }

        val realignAction = Runnable {
            pendingAudioDelayRealign = null
            if (!hasLoadedMedia()) return@Runnable
            if (player.isCurrentMediaItemLive && !player.isCurrentMediaItemSeekable) return@Runnable
            val seekTargetMs = AudioDelayMath.computeRealignSeekPositionMs(
                currentPositionMs = anchorMs,
                audioDelayMs = targetDelayMs,
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L },
                isExternalAudioActive = _state.value.isExternalAudioActive
            )
            frameDropAnalyzer.markSeekOrTransition(SystemClock.elapsedRealtime())
            player.setSeekParameters(SeekParameters.EXACT)
            player.seekTo(seekTargetMs)
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        }

        if (debounceMs > 0L) {
            pendingAudioDelayRealign = realignAction
            mainHandler.postDelayed(realignAction, debounceMs)
        } else {
            realignAction.run()
        }
    }

    fun selectSubtitleTrack(option: TrackOption) {
        val group = currentTracks.groups.getOrNull(option.groupIndex) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
            .build()
        _state.update { it.copy(subtitlesDisabled = false) }
    }

    fun disableSubtitles() {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        _state.update { it.copy(subtitlesDisabled = true) }
    }

    fun selectAudioTrack(option: TrackOption) {
        val group = currentTracks.groups.getOrNull(option.groupIndex) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
            .build()
    }

    fun selectVideoTrack(option: TrackOption?) {
        val builder = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        if (option != null) {
            val group = currentTracks.groups.getOrNull(option.groupIndex)
            if (group != null) {
                builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
            }
        }
        player.trackSelectionParameters = builder.build()
        videoFreezeWatchdog.markSeekOrTransition(SystemClock.elapsedRealtime())
    }

    fun pause() {
        player.pause()
    }

    fun release() {
        cancelPendingAudioDelayRealign()
        cancelPendingSurfaceRecovery()
        mkvInspectJob?.cancel()
        mkvInspectJob = null
        speechVadAudioProcessor.captureEnabled = false
        syncScope.cancel()
        parallelPrefetchManager.release()
        externalAudioPrefetchManager.release()
        volumeBooster.release()
        detachVideoFrameMetadataListenerIfNeeded()
        player.removeAnalyticsListener(analyticsListener)
        player.removeListener(listener)
        player.clearVideoSurface()
        player.stop()
        player.clearMediaItems()
        allocator.trim()
        player.release()
    }

    private fun refreshTrackList(tracks: Tracks) {
        val videoList = mutableListOf<TrackOption>()
        val audioList = mutableListOf<TrackOption>()
        val subList = mutableListOf<TrackOption>()

        tracks.groups.forEachIndexed { groupIdx, group ->
            for (trackIdx in 0 until group.length) {
                if (!group.isTrackSupported(trackIdx)) continue
                val format = group.getTrackFormat(trackIdx)
                val selected = group.isTrackSelected(trackIdx)

                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        val height = format.height.takeIf { it > 0 }
                        val bitrateKbps = format.bitrate.takeIf { it > 0 }?.div(1000)
                        val label = height?.let { "${it}p" } ?: "Video Track ${videoList.size + 1}"
                        val detail = buildString {
                            if (format.width > 0 && format.height > 0) append("${format.width}×${format.height}")
                            if (bitrateKbps != null) {
                                if (isNotEmpty()) append(" · ")
                                append("${bitrateKbps} kbps")
                            }
                            format.frameRate.takeIf { it > 0f }?.let { fps ->
                                if (isNotEmpty()) append(" · ")
                                append("${fps.toInt()} fps")
                            }
                        }
                        videoList.add(
                            TrackOption(
                                id = format.id ?: "v_${groupIdx}_$trackIdx",
                                groupIndex = groupIdx,
                                trackIndex = trackIdx,
                                label = label,
                                detail = detail.ifBlank { "Adaptive Video" },
                                language = format.language,
                                isSelected = selected
                            )
                        )
                    }

                    C.TRACK_TYPE_AUDIO -> {
                        val extAudioId = ExternalAudioTrack.extractAudioId(format.id)
                        val isExternal = extAudioId != null
                        val langName = format.language?.let {
                            Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() && d != "und" }
                        }
                        val label = format.label?.takeIf { it.isNotBlank() }
                            ?: langName
                            ?: "Audio Track ${audioList.size + 1}"
                        val detail = buildString {
                            if (isExternal) {
                                append("External URL")
                            }
                            format.channelCount.takeIf { it > 0 }?.let { ch ->
                                if (isNotEmpty()) append(" · ")
                                append(if (ch == 6) "5.1" else if (ch == 2) "Stereo" else "${ch}ch")
                            }
                            format.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US)?.let { codec ->
                                if (isNotEmpty()) append(" · ")
                                append(codec)
                            }
                        }
                        audioList.add(
                            TrackOption(
                                id = format.id ?: "a_${groupIdx}_$trackIdx",
                                groupIndex = groupIdx,
                                trackIndex = trackIdx,
                                label = label,
                                detail = detail.ifBlank { if (isExternal) "External Audio URL" else "Audio" },
                                language = format.language,
                                isSelected = selected,
                                isExternal = isExternal,
                                externalAudioId = extAudioId
                            )
                        )
                    }

                    C.TRACK_TYPE_TEXT -> {
                        val isExternal = format.label?.contains("[") == true
                        val langName = format.language?.let {
                            Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() && d != "und" }
                        }
                        val label = format.label?.takeIf { it.isNotBlank() }
                            ?: langName
                            ?: "Subtitle Track ${subList.size + 1}"
                        val detail = if (isExternal) {
                            "Loaded External Subtitle"
                        } else {
                            "Embedded · ${SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(format.sampleMimeType, format.codecs)}"
                        }
                        subList.add(
                            TrackOption(
                                id = format.id ?: "t_${groupIdx}_$trackIdx",
                                groupIndex = groupIdx,
                                trackIndex = trackIdx,
                                label = label,
                                detail = detail,
                                language = format.language,
                                isSelected = selected,
                                isExternal = isExternal
                            )
                        )
                    }
                }
            }
        }

        val disabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val externalAudioActive = audioList.any { it.isExternal && it.isSelected }
        _state.update {
            it.copy(
                videoTracks = videoList.sortedByDescending { v -> v.label.removeSuffix("p").toIntOrNull() ?: 0 },
                audioTracks = audioList,
                subtitleTracks = subList,
                subtitlesDisabled = disabled,
                isExternalAudioActive = externalAudioActive
            )
        }
    }
}
