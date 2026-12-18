package com.example.player

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoSink
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.example.CineStreamApplication
import com.example.model.Edition
import com.example.model.EditionSource
import com.example.model.ExternalAudioTrack
import com.example.model.ExternalSubtitle
import com.example.model.StreamFormat
import com.example.model.TrackOption
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegLibrary
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegVideoRenderer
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

/** Keep NextLib's A/V renderers. Media3 1.11.1 sends the final period end only to a
 * TextRenderer, not to NextLib's offset wrapper. Otherwise a cue starting before A's
 * end can keep playback running until the cue expires. We already shift cues upstream. */
@OptIn(UnstableApi::class)
internal open class CineRenderersFactory(context: Context) : NextRenderersFactory(context) {
    final override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        out.add(TextRenderer(output, outputLooper))
    }
}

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

data class EditionMixState(
    val titleB: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val tailStartMs: Long? = null,
    val pastB: Boolean = false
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
    val editionMix: EditionMixState = EditionMixState(),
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
    val temporarySpeedActive: Boolean = false,
    val hdrToneMappingState: HdrToneMappingState = HdrToneMappingState()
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
        const val TV_SAFE_MAX_VIDEO_BITRATE = 12_000_000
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

    private val isTelevisionDevice: Boolean = run {
        val pm = context.packageManager
        val uiModeType = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK
        @Suppress("DEPRECATION")
        val hasTvFeature = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
        hasTvFeature || uiModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    }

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

    // Probe TV display resolution safely (supports Robolectric & Android 7-16) so 720p HD-Ready
    // TVs like LEDTV32HD lock stably onto 1280x720 (`h264_720`) without oscillating 1080p <-> 480p.
    private val tvVideoAbrCap: TvVideoAbrCap = run {
        val dm = appContext.resources.displayMetrics
        MultiCodecAbrPolicy.computeTvVideoCap(dm.widthPixels, dm.heightPixels)
    }

    // Explicit BandwidthMeter shared between HTTP/3 Cronet / HTTP/2 OkHttp and ExoPlayer.
    // Tuned initial Wi-Fi/Ethernet estimates start frame 1 cleanly in native HD without overshooting.
    private val bandwidthMeter = DefaultBandwidthMeter.Builder(context)
        .setInitialBitrateEstimate(
            C.NETWORK_TYPE_WIFI,
            if (isTelevisionDevice || isConstrainedDevice) {
                tvVideoAbrCap.initialWifiBitrateBps
            } else {
                computeInitialWifiBitrateEstimate(false)
            }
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
                activeMediaUri?.startsWith("http://", ignoreCase = true) == true ||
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

    private val extractorsFactory = StreamExtractorsFactory()

    private val hlsMediaSourceFactory = HlsMediaSource.Factory(smartEdgeDataSourceFactory)
        .setExtractorFactory(
            StreamHlsExtractors()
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
        .setExtractorFactory(StreamHlsExtractors())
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

    // Probe display HDR/Dolby Vision capabilities early so TrackSelector can prefer clean H.264
    // SDR ladders on non-DV displays and TVs while leaving 4K HEVC `orig` available manually.
    private val displayHdrProfile: DisplayHdrProfile = DisplayHdrProfile.probe(appContext)

    // ARM TV and legacy OMX drivers cannot reliably swap a live SurfaceView between
    // MediaCodec and FFmpeg. Only offer native video when we can rebind a fresh surface.
    private val useStationarySurfacePolicy = !MultiCodecAbrPolicy.shouldRegisterFfmpegVideoRenderer(
        isTelevisionDevice = isTelevisionDevice,
        useStationarySurfacePolicy = Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q ||
            (isTelevisionDevice && appContext.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true),
        nativeX64 = Build.SUPPORTED_ABIS.firstOrNull() == "x86_64" && android.os.Process.is64Bit()
    )

    // TV-aware strict codec-family ABR & Stereo audio track selector:
    // - Disables MixedMimeType and NonSeamless ABR globally so manifests mixing H.264 360p-1080p
    //   with 4K 10-bit HEVC/DV `orig` (different codec & segment duration) NEVER thrash decoders.
    // - Prefers H.264 (`video/avc`) on TVs / non-DV screens while leaving 4K HEVC manually selectable.
    // - On Android TV / constrained RAM devices: prefers 2ch Stereo and caps auto ABR to 1080p / 12 Mbps.
    // - Always sets exceed constraints = true so single-track 4K or 5.1-only streams still play.

    // Wide anti-oscillation ABR hysteresis on Android TV / constrained devices:
    // 25s buffer required before stepping UP vs 8s before stepping DOWN creates a 17s deadband
    // that completely eliminates 1-3s 1080p <-> 480p `amcodec: [codec_reset]` bouncing.
    private val adaptiveTrackSelectionFactory = if (isTelevisionDevice || isConstrainedDevice) {
        AdaptiveTrackSelection.Factory(
            /* minDurationForQualityIncreaseMs = */ MultiCodecAbrPolicy.TV_ABR_MIN_DURATION_FOR_QUALITY_INCREASE_MS,
            /* maxDurationForQualityDecreaseMs = */ MultiCodecAbrPolicy.TV_ABR_MAX_DURATION_FOR_QUALITY_DECREASE_MS,
            /* minDurationToRetainAfterDiscardMs = */ MultiCodecAbrPolicy.TV_ABR_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
            /* bandwidthFraction = */ MultiCodecAbrPolicy.TV_ABR_BANDWIDTH_FRACTION
        )
    } else {
        AdaptiveTrackSelection.Factory()
    }

    private val trackSelector = EditionTrackSelector(context, adaptiveTrackSelectionFactory).apply {
        val preferredLang = Locale.getDefault().language.takeIf { it.isNotBlank() } ?: "en"
        val preferH264Ladder = MultiCodecAbrPolicy.shouldPreferH264Ladder(
            isTvOrConstrained = isTelevisionDevice || isConstrainedDevice,
            displaySupportsHdr = displayHdrProfile.supportsHdr10 || displayHdrProfile.supportsHlg,
            displaySupportsDolbyVision = displayHdrProfile.supportsDolbyVision
        )
        val builder = buildUponParameters()
            .setPreferredAudioLanguage(preferredLang)
            .setAllowVideoMixedMimeTypeAdaptiveness(false)
            .setAllowVideoNonSeamlessAdaptiveness(false)
            .setExceedVideoConstraintsIfNecessary(true)
            .setExceedAudioConstraintsIfNecessary(true)

        val preferredMimes = MultiCodecAbrPolicy.preferredVideoMimeTypes(preferH264Ladder)
        if (preferredMimes.isNotEmpty()) {
            builder.setPreferredVideoMimeTypes(*preferredMimes)
        }

        if (isTelevisionDevice || isConstrainedDevice) {
            builder
                .setMaxAudioChannelCount(2)
                .setMaxVideoSize(tvVideoAbrCap.maxWidth, tvVideoAbrCap.maxHeight)
                .setMaxVideoBitrate(tvVideoAbrCap.maxBitrateBps)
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
    private val videoFreezeWatchdog = VideoFreezeWatchdog.forDevice(
        isTvOrStationarySurface = useStationarySurfacePolicy
    )
    private val renderedFrameCallbackCount = AtomicLong(0L)
    private var renderedFirstFrame = false
    private var lastFrameReportMs = 0L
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

    val isFfmpegExtensionAvailable: Boolean =
        !useStationarySurfacePolicy && runCatching { FfmpegLibrary.isAvailable() }.getOrDefault(false)

    // Both Goldfish and c2.android produced intermittent black AVC buffers on this emulator.
    // Start on the final output surface; changing surfaces after the first frame also flashes.
    private val useEmulatorAvcWorkaround = isFfmpegExtensionAvailable && !isTelevisionDevice &&
        Build.VERSION.SDK_INT == 35 && Build.HARDWARE == "ranchu"

    private val smartMediaCodecSelector = SmartMediaCodecSelector(
        modeProvider = { effectiveDecoderMode },
        blockedCodecNamesProvider = { sessionBlockedCodecs },
        preferExternalFfmpegVideoProvider = {
            isFfmpegExtensionAvailable && effectiveDecoderMode == VideoDecoderMode.SOFTWARE
        },
        hasFfmpegFallbackProvider = { isFfmpegExtensionAvailable },
        useEmulatorAvcWorkaround = useEmulatorAvcWorkaround,
        preferHevcForDolbyVisionProvider = {
            hdrToneMappingMode == HdrToneMappingMode.DV_FIX_ONLY ||
                hdrToneMappingMode == HdrToneMappingMode.FORCE_SDR ||
                (hdrToneMappingMode == HdrToneMappingMode.AUTO &&
                    (!displayHdrProfile.supportsDolbyVision || !displayHdrProfile.hasDolbyVisionHardwareDecoder))
        }
    )

    // HDR-to-SDR & Dolby Vision Profile 5 (IPTPQc2) tone-mapping engine + weak-GPU step-down guard
    private var surfaceUsageRecoveryAttempted: Boolean = false
    private val weakGpuToneMapGuard = WeakGpuToneMapGuard()
    @Volatile private var hdrToneMappingMode: HdrToneMappingMode = HdrToneMappingMode.AUTO
    @Volatile private var detectedDynamicRange: VideoDynamicRange = VideoDynamicRange.SDR
    @Volatile private var detectedHdrSource: String = "Track SDR"
    @Volatile private var detectedRawColorDebug: String = ""
    @Volatile private var activeHdrPipeline: HdrToneMappingPipeline = HdrToneMappingPipeline.PASSTHROUGH
    @Volatile private var isVideoSinkCreatedOnRenderer: Boolean = false
    @Volatile private var hwCodecToneMapIgnoredByDevice: Boolean = false
    @Volatile private var lastVideoInputFormat: Format? = null
    @Volatile private var lastDecoderOutputColorTransfer: Int = Format.NO_VALUE
    @Volatile private var lastDecoderOutputColorStandard: Int = Format.NO_VALUE
    @Volatile private var lastDecoderOutputColorRange: Int = Format.NO_VALUE
    @Volatile private var activeMediaTitle: String = ""
    private var videoEffectsAttachedToPlayer: Boolean = false
    private var hasTriggeredVideoSinkResetForMedia: Boolean = false
    private var lastToastedHdrPipeline: HdrToneMappingPipeline? = null
    private var hasAdaptiveSdrAlternativeInTracks: Boolean = false

    private val liveHdrGlEffect: HdrToneMapGlEffect by lazy {
        HdrToneMapGlEffect(
            initialPipeline = HdrToneMappingPipeline.PASSTHROUGH,
            onShaderError = {
                mainHandler.post {
                    val ev = weakGpuToneMapGuard.recordGlFailure()
                    liveHdrGlEffect.setPipeline(HdrToneMappingPipeline.PASSTHROUGH)
                    activeHdrPipeline = HdrToneMappingPipeline.FALLBACK_BYPASSED
                    publishHdrToneMappingState()
                    ev?.let { onHdrToneMappingNotice?.invoke(it.reasonMessage) }
                }
            }
        )
    }

    // NextRenderersFactory injects native FFmpeg software video (10-bit HEVC Main10, AV1, H.264, VP9)
    // and audio (DTS, AC-3, E-AC-3, TrueHD, FLAC) renderers right behind platform HW MediaCodec.
    // Audio & embedded subtitle sync are handled upstream at the SampleStream layer via AudioSyncMediaSource.
    private val renderersFactory = object : CineRenderersFactory(context) {
        override fun buildVideoRenderers(
            context: Context,
            extensionRendererMode: Int,
            mediaCodecSelector: MediaCodecSelector,
            enableDecoderFallback: Boolean,
            eventHandler: Handler,
            eventListener: VideoRendererEventListener,
            allowedVideoJoiningTimeMs: Long,
            out: ArrayList<Renderer>
        ) {
            super.buildVideoRenderers(
                context,
                extensionRendererMode,
                mediaCodecSelector,
                enableDecoderFallback,
                eventHandler,
                eventListener,
                allowedVideoJoiningTimeMs,
                out
            )
            // Keep the stationary surface owned by MediaCodec. This does not affect audio.
            if (!isFfmpegExtensionAvailable) {
                out.removeAll { it !is MediaCodecVideoRenderer }
            } else if (useEmulatorAvcWorkaround) {
                // NextLib checks the input packet's timestamp when pruning frames after
                // a seek. Frame-threading and B-frame reordering can leave a paused preview
                // behind the new cue. Bound the queue on the software-only AVC workaround.
                val index = out.indexOfFirst { it is FfmpegVideoRenderer }
                if (index >= 0) {
                    out[index] = FfmpegVideoRenderer(
                        allowedVideoJoiningTimeMs, eventHandler, eventListener, MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
                        Runtime.getRuntime().availableProcessors().coerceIn(1, 2), 4, 4
                    )
                }
            }
            // Replace platform MediaCodecVideoRenderer at index 0 across ALL Android API levels (24+)
            // with an HDR-aware subclass that:
            // 1. Describes SDR output to the effects sink only when CineStream or the codec
            //    handles tone mapping. Keep the original format for passthrough and decoding.
            // 2. Configures MediaFormat for deterministic DV P5 Full-Range BT.709 or Android 12+ HW SDR.
            // 3. Verifies actual MediaCodec output color standard/transfer so if an SoC ignores
            //    KEY_COLOR_TRANSFER_REQUEST, CineStream auto-falls back to our GPU shader.
            if (out.isNotEmpty() && out[0] is MediaCodecVideoRenderer) {
                val hdrAwareBuilder = MediaCodecVideoRenderer.Builder(context)
                    .setCodecAdapterFactory(codecAdapterFactory)
                    .setMediaCodecSelector(mediaCodecSelector)
                    .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                    .setEnableDecoderFallback(enableDecoderFallback)
                    .setEventHandler(eventHandler)
                    .setEventListener(eventListener)
                    .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
                val hdrAwareRenderer = object : MediaCodecVideoRenderer(hdrAwareBuilder) {
                    override fun canReuseCodec(
                        codecInfo: MediaCodecInfo,
                        oldFormat: Format,
                        newFormat: Format,
                        isAdaptiveFormatChange: Boolean
                    ): DecoderReuseEvaluation {
                        // Goldfish AVC advertises adaptive decoding but reuses the old buffer
                        // dimensions, leaving stale pixels around smaller pictures on Android TV.
                        if (codecInfo.name == "c2.goldfish.h264.decoder" &&
                            (oldFormat.width != newFormat.width || oldFormat.height != newFormat.height)
                        ) {
                            return DecoderReuseEvaluation(
                                codecInfo.name, oldFormat, newFormat, DecoderReuseEvaluation.REUSE_RESULT_NO,
                                DecoderReuseEvaluation.DISCARD_REASON_VIDEO_RESOLUTION_CHANGED
                            )
                        }
                        return super.canReuseCodec(codecInfo, oldFormat, newFormat, isAdaptiveFormatChange)
                    }

                    override fun changeVideoSinkInputStream(
                        videoSink: VideoSink, inputType: Int, format: Format, orientationDegrees: Int
                    ) {
                        isVideoSinkCreatedOnRenderer = true
                        val pipeline = activeHdrPipeline
                        val sinkFormat = if (pipeline.usesGpuShader ||
                            pipeline == HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP
                        ) format.buildUpon().setColorInfo(androidx.media3.common.ColorInfo.SDR_BT709_LIMITED).build()
                        else format
                        super.changeVideoSinkInputStream(videoSink, inputType, sinkFormat, orientationDegrees)
                    }

                    override fun getMediaFormat(
                        format: Format,
                        codecMimeType: String,
                        codecMaxValues: CodecMaxValues,
                        codecOperatingRate: Float,
                        deviceNeedsNoPostProcessWorkaround: Boolean,
                        tunnelingAudioSessionId: Int
                    ): MediaFormat {
                        val mediaFormat = super.getMediaFormat(
                            format,
                            codecMimeType,
                            codecMaxValues,
                            codecOperatingRate,
                            deviceNeedsNoPostProcessWorkaround,
                            tunnelingAudioSessionId
                        )
                        val detected = HdrFormatClassifier.classifyDetailed(
                            format = format,
                            mediaHint = buildCurrentMediaHint()
                        ).range
                        val resolved = HdrToneMappingPolicy.resolvePipeline(
                            mode = hdrToneMappingMode,
                            streamRange = detected,
                            display = displayHdrProfile,
                            gpuTier = weakGpuToneMapGuard.currentTier,
                            isFfmpegSoftwareForced = effectiveDecoderMode == VideoDecoderMode.SOFTWARE,
                            hardwareCodecToneMapFailed = hwCodecToneMapIgnoredByDevice
                        )
                        if (resolved.isDolbyVisionP5Shader) {
                            mediaFormat.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                            mediaFormat.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_FULL)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            resolved == HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP
                        ) {
                            mediaFormat.setInteger(
                                MediaFormat.KEY_COLOR_TRANSFER_REQUEST,
                                MediaFormat.COLOR_TRANSFER_SDR_VIDEO
                            )
                        }
                        return mediaFormat
                    }

                    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
                        super.onOutputFormatChanged(format, mediaFormat)
                        if (mediaFormat == null) return
                        val outTransfer = if (mediaFormat.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                            runCatching { mediaFormat.getInteger(MediaFormat.KEY_COLOR_TRANSFER) }.getOrDefault(Format.NO_VALUE)
                        } else {
                            Format.NO_VALUE
                        }
                        val outStandard = if (mediaFormat.containsKey(MediaFormat.KEY_COLOR_STANDARD)) {
                            runCatching { mediaFormat.getInteger(MediaFormat.KEY_COLOR_STANDARD) }.getOrDefault(Format.NO_VALUE)
                        } else {
                            Format.NO_VALUE
                        }
                        val outRange = if (mediaFormat.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
                            runCatching { mediaFormat.getInteger(MediaFormat.KEY_COLOR_RANGE) }.getOrDefault(Format.NO_VALUE)
                        } else {
                            Format.NO_VALUE
                        }
                        lastDecoderOutputColorTransfer = outTransfer
                        lastDecoderOutputColorStandard = outStandard
                        lastDecoderOutputColorRange = outRange
                        if (outStandard != Format.NO_VALUE) {
                            liveHdrGlEffect.setYcbcrMatrixFromColorStandard(outStandard)
                        }

                        val outputIsStillHdr = outTransfer == MediaFormat.COLOR_TRANSFER_ST2084 ||
                            outTransfer == MediaFormat.COLOR_TRANSFER_HLG
                        val codecIgnoredHwToneMap = activeHdrPipeline == HdrToneMappingPipeline.MEDIACODEC_HW_TONEMAP &&
                            outputIsStillHdr
                        if (codecIgnoredHwToneMap && !hwCodecToneMapIgnoredByDevice) {
                            hwCodecToneMapIgnoredByDevice = true
                            mainHandler.post {
                                evaluateAndApplyHdrToneMapping(tracks = currentTracks, allowVideoSinkReset = true)
                            }
                        } else if (outputIsStillHdr && detectedDynamicRange == VideoDynamicRange.SDR) {
                            mainHandler.post {
                                evaluateAndApplyHdrToneMapping(tracks = currentTracks, allowVideoSinkReset = true)
                            }
                        }
                    }
                }
                out[0] = hdrAwareRenderer
            }
        }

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

    private val _state = MutableStateFlow(
        PlayerPlaybackState(
            hdrToneMappingState = HdrToneMappingState(displayProfile = displayHdrProfile)
        )
    )
    val state: StateFlow<PlayerPlaybackState> = _state.asStateFlow()

    private val _progressState = MutableStateFlow(PlaybackProgressState())
    val progressState: StateFlow<PlaybackProgressState> = _progressState.asStateFlow()

    private val _networkStats = MutableStateFlow(PlayerNetworkStats(targetBufferBytes = targetBufferBytes))
    val networkStats: StateFlow<PlayerNetworkStats> = _networkStats.asStateFlow()

    private var currentTracks: Tracks = Tracks.EMPTY
    private var pendingAutoSelectSubtitleId: String? = null
    private var pendingAutoSelectAudioId: String? = null

    @Volatile private var mix: EditionSession? = null
    private val requestedEditionPicks get() = mix?.requested ?: trackSelector.picks
    private var sourceGeneration = 0L
    private var editionBoundary: PlayerMessage? = null
    private val editionTimeout = Runnable {
        if (_state.value.editionMix.loading) removeEditionB(EditionCompatibility.UNAVAILABLE)
    }

    private fun resetEditionCallbacks() {
        sourceGeneration++
        mainHandler.removeCallbacks(editionTimeout)
        editionBoundary?.cancel()
        editionBoundary = null
    }

    // Live telemetry & Multi-CDN failover state
    @Volatile private var activeMediaUri: String? = null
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
    val selectedExternalAudioId: String? get() = lastAutoSelectAudioId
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
    var onEditionError: ((String) -> Unit)? = null
    var onVideoFreezeRecovery: ((action: VideoFreezeRecoveryAction, message: String) -> Unit)? = null
    var onHdrToneMappingNotice: ((message: String) -> Unit)? = null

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

    // On a cold VIEW launch the decoder can start on a placeholder before Compose attaches
    // the real output. Some codecs then report rendered buffers but present only black frames.
    // Prepare on the first sized surface, with a bounded fallback for audio-only/background use.
    private var waitingForSurface = false
    private val prepareFallback = Runnable { prepareIfWaiting() }

    private fun cancelDeferredPrepare() {
        waitingForSurface = false
        mainHandler.removeCallbacks(prepareFallback)
    }

    private fun prepareIfWaiting() {
        if (!waitingForSurface) return
        cancelDeferredPrepare()
        if (player.mediaItemCount > 0) player.prepare()
    }

    private val listener = object : Player.Listener {
        override fun onSurfaceSizeChanged(width: Int, height: Int) {
            if (width > 0 && height > 0) prepareIfWaiting()
        }

        override fun onRenderedFirstFrame() {
            renderedFirstFrame = true
            if (com.example.BuildConfig.BUILD_TYPE == "preview") {
                android.util.Log.i("CineFrames", "First frame rendered")
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            lastAutoPlay = playWhenReady
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int
        ) {
            // A seek can jump right over a timed message, including when paused or replaying.
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                syncEditionBoundary(newPosition.positionMs)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val nowElapsed = SystemClock.elapsedRealtime()
            when (playbackState) {
                Player.STATE_READY -> {
                    if (mix != null && _state.value.editionMix.loading) {
                        mainHandler.removeCallbacks(editionTimeout)
                        // B's rows are intentionally hidden when attaching beyond its end.
                        val hasB = currentTracks.groups.any {
                            editionOf(it.mediaTrackGroup.id) == Edition.B && it.isSupported &&
                                (it.type == C.TRACK_TYPE_VIDEO || it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_TEXT)
                        }
                        if (!hasB) {
                            removeEditionB("No supported tracks in B. Returned to A.")
                            return
                        }
                        _state.update { it.copy(editionMix = it.editionMix.copy(loading = false)) }
                    }
                    syncEditionBoundary(player.currentPosition)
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
                            triggerAutoHttp2Recovery("Stream stalled → Switched to OkHttp")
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
                        val session = mix
                        val position = player.currentPosition
                        if (session != null && position < session.durationA && session.isPastB(position) &&
                            trackSelector.picks?.pastB == false
                        ) {
                            // If both renderers drained on B, resume A instead of triggering Up Next.
                            syncEditionBoundary(position)
                            player.seekTo(position)
                            return
                        }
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
            if (com.example.BuildConfig.BUILD_TYPE == "preview") {
                android.util.Log.i("CineFrames", "size=${videoSize.width}x${videoSize.height}")
            }
            _state.update {
                it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height)
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            currentTracks = tracks
            refreshTrackList(tracks)

            val targetSubId = pendingAutoSelectSubtitleId
            if (targetSubId != null) {
                val match = _state.value.subtitleTracks.firstOrNull {
                    it.edition != Edition.B && ExternalSubtitle.extractId(it.id) == targetSubId
                }
                if (match != null) {
                    pendingAutoSelectSubtitleId = null
                    selectSubtitleTrack(match)
                }
            }

            val targetAudioId = pendingAutoSelectAudioId
            if (targetAudioId != null) {
                val match = _state.value.audioTracks.firstOrNull { it.externalAudioId == targetAudioId }
                if (match != null) {
                    pendingAutoSelectAudioId = null
                    selectAudioTrack(match)
                }
            }

            evaluateAndApplyHdrToneMapping(tracks = tracks, allowVideoSinkReset = true)
        }

        override fun onPlayerError(error: PlaybackException) {
            // 0A. If an active OpenGL HDR-to-SDR shader threw VideoFrameProcessingException / EGL error,
            // disable GPU shaders immediately and resume cleanly without a black screen.
            if (activeHdrPipeline.usesGpuShader && isVideoFrameProcessingError(error)) {
                val stepEvent = weakGpuToneMapGuard.recordGlFailure()
                val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                applyVideoEffectsForPipeline(HdrToneMappingPipeline.FALLBACK_BYPASSED)
                activeHdrPipeline = HdrToneMappingPipeline.FALLBACK_BYPASSED
                publishHdrToneMappingState()
                stepEvent?.let { onHdrToneMappingNotice?.invoke(it.reasonMessage) }
                if (!targetUrl.isNullOrBlank()) {
                    prepareResolvedUrl(
                        targetUrl = targetUrl,
                        format = activeMediaFormat,
                        externalSubtitles = lastLoadedSubtitles,
                        externalAudios = lastLoadedExternalAudios,
                        startPositionMs = resumeMs,
                        autoPlay = lastAutoPlay,
                        autoSelectSubtitleId = lastAutoSelectSubtitleId,
                        autoSelectAudioId = lastAutoSelectAudioId,
                        resetSessionCounters = false,
                        forceResetRenderer = true
                    )
                    return
                }
            }

            // 0B. Android 9 / Amlogic OMX native_setSurface Gralloc usage mismatch:
            // Never blocklist the HW decoder or switch to TextureView; cleanly stop MediaCodec and
            // re-prepare on the stationary SurfaceView at the exact playback millisecond.
            if (DecoderFallbackHelper.isSurfaceUsageError(error) && !surfaceUsageRecoveryAttempted) {
                surfaceUsageRecoveryAttempted = true
                val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                _state.update { it.copy(forceTextureView = false) }
                if (!targetUrl.isNullOrBlank()) {
                    player.stop()
                    player.clearMediaItems()
                    allocator.trim()
                    prepareResolvedUrl(
                        targetUrl = targetUrl,
                        format = activeMediaFormat,
                        externalSubtitles = lastLoadedSubtitles,
                        externalAudios = lastLoadedExternalAudios,
                        startPositionMs = resumeMs,
                        autoPlay = lastAutoPlay,
                        autoSelectSubtitleId = lastAutoSelectSubtitleId,
                        autoSelectAudioId = lastAutoSelectAudioId,
                        resetSessionCounters = false,
                        forceResetRenderer = false
                    )
                    return
                }
            }

            val isDecErr = DecoderFallbackHelper.isDecoderError(error)
            val failedCodec = if (isDecErr) DecoderFallbackHelper.extractFailedDecoderName(error) else null

            // An optional B playlist caption can fail even during initial preparation.
            // Retry once without that file before giving up the entire second movie.
            val session = mix
            if (!isDecErr && session?.subtitleB != null) {
                val retry = session.withoutSubtitleB()
                mix = retry
                onEditionError?.invoke("Retrying without B’s playlist subtitle.")
                reprepareEditions(retry.picksAt(player.currentPosition))
                return
            }
            // A merged load failure may be from either child. Retry A alone first, without
            // dropping A's sidecars, failing over its mirror or forwarding B's URL as an error.
            if (mix != null && !isDecErr) {
                removeEditionB(EditionCompatibility.UNAVAILABLE)
                return
            }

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
                        requestedEditionPicks?.let { picks ->
                            val fixed = EditionTrack.from(group.mediaTrackGroup, fallbackTrack.trackIndex, picks.mixed)
                            updateEditionPicks(picks.copy(videoEdition = fixed.edition, video = fixed), reselect = false)
                        }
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

            if (mix != null) {
                removeEditionB(EditionCompatibility.UNAVAILABLE)
                return
            }

            // 2A. Try a different transport only on connection errors without another mirror.
            if (isRecoverableCdnError(error) &&
                !loadErrorHandlingPolicy.hasNextMirror &&
                error.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                generateSequence<Throwable>(error) { it.cause }.none {
                    it is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                } &&
                httpDataSourceFactory.isUsingCronet() &&
                preferredTransportMode == NetworkTransportMode.AUTO &&
                quicWatchdog.forceDemote()
            ) {
                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
                if (!targetUrl.isNullOrBlank()) {
                    parallelPrefetchManager.clearMemoryOnly()
                    externalAudioPrefetchManager.clearMemoryOnly()
                    onTransportAutoFallback?.invoke("Connection error → Switched to OkHttp")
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
                triggerAutoHttp2Recovery("Slow connection → Switched to OkHttp")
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
                triggerAutoHttp2Recovery("Slow connection → Switched to OkHttp")
            }
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            activeVideoDecoderName = decoderName
            if (com.example.BuildConfig.BUILD_TYPE == "preview") android.util.Log.i("CineFrames", "decoder=$decoderName")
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

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            lastVideoInputFormat = format
            evaluateAndApplyHdrToneMapping(tracks = currentTracks, allowVideoSinkReset = true)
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

    private fun selectedPrimaryTrack(type: Int): EditionTrack? {
        for (group in currentTracks.groups) {
            if (group.type != type) continue
            for (i in 0 until group.length) {
                if (group.isTrackSelected(i)) return EditionTrack.from(group.mediaTrackGroup, i, mixed = false)
            }
        }
        return null
    }

    private fun updateEditionPicks(picks: EditionPicks, reselect: Boolean = true) {
        val session = mix?.select(picks)
        mix = session
        trackSelector.updatePicks(session?.picksAt(player.currentPosition) ?: picks, reselect)
    }

    private fun onEditionDuration(generation: Long, durationB: Long) {
        val session = mix ?: return
        if (generation != sourceGeneration) return
        val updated = session.copy(durationB = durationB)
        mix = updated
        val boundary = updated.tailStartMs
        _state.update { it.copy(editionMix = it.editionMix.copy(tailStartMs = boundary)) }
        editionBoundary?.cancel()
        // Follow media time, not wall time: pause, buffering, speed changes and repeat crossings
        // all work even while the player controls are hidden.
        editionBoundary = boundary?.let { end ->
            player.createMessage { _, _ ->
                if (generation == sourceGeneration && mix?.tailStartMs == end) {
                    syncEditionBoundary(player.currentPosition)
                }
            }.setLooper(player.applicationLooper).setPosition(end).setDeleteAfterDelivery(false).send()
        }
        syncEditionBoundary(player.currentPosition)
    }

    private fun syncEditionBoundary(positionMs: Long) {
        val session = mix ?: return
        val pastB = session.isPastB(positionMs)
        if (pastB == _state.value.editionMix.pastB) return
        val active = session.picksAt(positionMs)
        if (trackSelector.picks?.videoEdition != active.videoEdition) resetEditionVideoState()
        autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
        videoFreezeWatchdog.markSeekOrTransition(SystemClock.elapsedRealtime(), resetConsecutiveBudget = true)
        trackSelector.updatePicks(active)
        _state.update { it.copy(editionMix = it.editionMix.copy(pastB = pastB)) }
        // With every selection already on A, no onTracksChanged is sent.
        refreshTrackList(currentTracks)
    }

    fun attachEditionB(source: EditionSource, subtitleB: ExternalSubtitle? = null) {
        val primary = getActiveResolvedUrl() ?: return
        if (mix != null) return
        val duration = player.duration
        val error = EditionCompatibility.validate(source, primary)
            ?: EditionCompatibility.timingError(
                duration, player.isCurrentMediaItemSeekable, player.isCurrentMediaItemLive || player.isCurrentMediaItemDynamic
            )
            ?: when {
                source.uri in candidateUrls -> "Choose a different file or link for edition B."
                player.currentTimeline.windowCount != 1 || player.currentTimeline.periodCount != 1 -> EditionCompatibility.VOD_ONLY
                player.playbackState != Player.STATE_READY -> "Wait for the first movie to start."
                else -> null
            }
        if (error != null) {
            _state.update { it.copy(editionMix = EditionMixState(error = error)) }
            onEditionError?.invoke(error)
            return
        }
        val locked = player.trackSelectionParameters.overrides.values.any {
            it.type == C.TRACK_TYPE_VIDEO && it.trackIndices.size == 1
        }
        val initial = EditionPicks(
            video = if (locked) selectedPrimaryTrack(C.TRACK_TYPE_VIDEO) else trackSelector.picks?.video,
            audio = selectedPrimaryTrack(C.TRACK_TYPE_AUDIO),
            text = if (_state.value.subtitlesDisabled) null else selectedPrimaryTrack(C.TRACK_TYPE_TEXT)
        )
        mix = EditionSession(source, duration, initial, subtitleB = subtitleB)
        reprepareEditions(initial)
    }

    fun removeEditionB(error: String? = null) {
        val session = mix ?: return
        mix = null
        val restored = session.primary
        lastAutoSelectAudioId = restored.audio?.externalAudioId
        _state.update { it.copy(editionMix = EditionMixState(error = error)) }
        reprepareEditions(restored)
        if (error != null) onEditionError?.invoke(error)
    }

    private fun reprepareEditions(picks: EditionPicks) {
        val target = getActiveResolvedUrl() ?: return
        val position = player.currentPosition.coerceAtLeast(0L)
        val play = player.playWhenReady
        cancelPendingSurfaceRecovery()
        autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
        videoFreezeWatchdog.markSeekOrTransition(SystemClock.elapsedRealtime(), resetConsecutiveBudget = true)
        sessionBlockedCodecs.clear()
        triedFallbackVideoTrackIds.clear()
        autoSwFallbackAttempted = false
        autoHwFallbackAttempted = false
        effectiveDecoderMode = preferredDecoderMode
        lastVideoInputFormat = null
        trackSelector.updatePicks(picks, reselect = false)
        // Media3 overrides refer to a specific TrackGroup; adding a merge changes its IDs.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverrides().build()
        prepareResolvedUrl(
            targetUrl = target,
            format = activeMediaFormat,
            externalSubtitles = lastLoadedSubtitles,
            startPositionMs = position,
            autoPlay = play,
            autoSelectSubtitleId = lastAutoSelectSubtitleId,
            resetSessionCounters = false
        )
    }

    fun clearEditionSession() {
        resetEditionCallbacks()
        mix = null
        trackSelector.updatePicks(null, reselect = false)
        _state.update { it.copy(editionMix = EditionMixState()) }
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
        autoSelectAudioId: String? = null,
        mediaTitle: String = "",
        preserveSession: Boolean = false
    ) {
        val addedSubtitle = autoSelectSubtitleId != null && autoSelectSubtitleId != lastAutoSelectSubtitleId
        if (!preserveSession || mediaUri != candidateUrls.firstOrNull()) {
            clearEditionSession()
        } else {
            requestedEditionPicks?.let { picks ->
                val audio = if (autoSelectAudioId != lastAutoSelectAudioId) null else picks.audio
                updateEditionPicks(picks.copy(audio = audio, text = picks.text.takeUnless { addedSubtitle }), reselect = false)
                if (addedSubtitle) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
                }
            }
        }
        candidateUrls = CdnMirrorResolver.buildCandidateUrls(
            primaryUrl = mediaUri,
            itemMirrors = mirrors
        )
        activeMirrorIndex = 0
        cdnFailoverCount = 0
        activeHeaders = headers
        activeMediaTitle = mediaTitle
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
        surfaceUsageRecoveryAttempted = false
        effectiveDecoderMode = preferredDecoderMode
        activeVideoDecoderName = ""
        lastKnownHwVideoDecoderName = ""
        renderedFrameCallbackCount.set(0L)
        attachVideoFrameMetadataListenerIfNeeded()
        videoFreezeWatchdog.resetForNewMedia(SystemClock.elapsedRealtime())
        weakGpuToneMapGuard.reset()
        lastVideoInputFormat = null
        lastDecoderOutputColorTransfer = Format.NO_VALUE
        lastDecoderOutputColorStandard = Format.NO_VALUE
        lastDecoderOutputColorRange = Format.NO_VALUE
        hwCodecToneMapIgnoredByDevice = false
        hasTriggeredVideoSinkResetForMedia = false
        hasAdaptiveSdrAlternativeInTracks = false
        lastToastedHdrPipeline = null
        liveHdrGlEffect.resetYcbcrMatrix()

        // Pre-prepare HDR/DV detection from URL/title & manual mode so player.setVideoEffects()
        // is attached BEFORE player.prepare() -> MediaCodecVideoRenderer.onEnabled() creates
        // PlaybackVideoGraphWrapper on frame 0 with zero extra reloads!
        val initialUrl = candidateUrls.firstOrNull() ?: mediaUri
        val preHintRange = HdrFormatClassifier.classifyFromMediaHint(buildCurrentMediaHint(initialUrl, mediaTitle))
        detectedDynamicRange = preHintRange
        detectedHdrSource = if (preHintRange.isHdr) "Title/URL ${preHintRange.shortLabel}" else "Track SDR"
        detectedRawColorDebug = ""
        val preResolved = HdrToneMappingPolicy.resolvePipeline(
            mode = hdrToneMappingMode,
            streamRange = preHintRange,
            display = displayHdrProfile,
            gpuTier = weakGpuToneMapGuard.currentTier,
            hasAdaptiveSdrAlternative = false,
            isFfmpegSoftwareForced = effectiveDecoderMode == VideoDecoderMode.SOFTWARE,
            hardwareCodecToneMapFailed = false
        )
        activeHdrPipeline = preResolved
        // When transitioning from an HDR/DV movie to an SDR movie, clear stale OpenGL videoEffects
        // after stopping the previous stream so PlaybackVideoGraphWrapper (EGL cur=1) doesn't stay
        // attached unnecessarily on SDR streams (avoids Mali-450 Davey! frame drops & surface conflicts).
        if (!preResolved.usesGpuShader && videoEffectsAttachedToPlayer) {
            runCatching {
                player.stop()
                player.clearMediaItems()
                player.setVideoEffects(emptyList())
                videoEffectsAttachedToPlayer = false
                isVideoSinkCreatedOnRenderer = false
            }
        }
        applyVideoEffectsForPipeline(preResolved)
        _state.update {
            it.copy(
                videoFreezeRecoveryCount = 0,
                forceTextureView = useEmulatorAvcWorkaround && preferredDecoderMode == VideoDecoderMode.AUTO,
                hdrToneMappingState = currentHdrToneMappingState()
            )
        }
        resetAutoSyncForMedia(initialUrl = initialUrl, headers = headers, startPosMs = startPositionMs, format = format)
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .apply { if (!preserveSession) clearOverridesOfType(C.TRACK_TYPE_TEXT) }
            .build()

        // Apply per-URL CDN headers (or clear stale headers from previous session)
        httpDataSourceFactory.setDefaultRequestProperties(headers)

        prepareResolvedUrl(
            targetUrl = initialUrl,
            format = format,
            externalSubtitles = externalSubtitles,
            externalAudios = externalAudios,
            startPositionMs = startPositionMs,
            autoPlay = autoPlay,
            autoSelectSubtitleId = autoSelectSubtitleId,
            selectNewSubtitle = addedSubtitle,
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
     * Updates the user's preferred [HdrToneMappingMode] (`Auto`, `Force SDR`, `DV Fix`, `Off`)
     * and immediately applies the matching live GPU shader or hardware codec tone-mapping pipeline.
     */
    fun setHdrToneMappingMode(mode: HdrToneMappingMode, reloadActiveStream: Boolean = true) {
        val changed = hdrToneMappingMode != mode
        hdrToneMappingMode = mode
        if (changed) {
            weakGpuToneMapGuard.reset()
            lastToastedHdrPipeline = null
            hwCodecToneMapIgnoredByDevice = false
            hasTriggeredVideoSinkResetForMedia = false
        }
        evaluateAndApplyHdrToneMapping(
            tracks = currentTracks,
            allowVideoSinkReset = reloadActiveStream
        )
    }

    private fun buildCurrentMediaHint(
        url: String? = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri,
        title: String = activeMediaTitle
    ): String {
        val secondary = mix?.secondary?.takeIf { trackSelector.picks?.videoEdition == Edition.B }
        val videoUrl = secondary?.uri ?: url.orEmpty()
        val decodedUrl = runCatching { Uri.decode(videoUrl) }.getOrDefault(videoUrl)
        return listOf(secondary?.title ?: title, decodedUrl).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun isCurrentVideo(group: Tracks.Group): Boolean = group.type == C.TRACK_TYPE_VIDEO &&
        (mix == null || editionOf(group.mediaTrackGroup.id) == trackSelector.picks?.videoEdition)

    private fun currentHdrToneMappingState(): HdrToneMappingState = HdrToneMappingState(
        mode = hdrToneMappingMode,
        detectedDynamicRange = detectedDynamicRange,
        displayProfile = displayHdrProfile,
        activePipeline = activeHdrPipeline,
        gpuQualityTier = weakGpuToneMapGuard.currentTier,
        detectionSource = detectedHdrSource,
        rawColorDebug = detectedRawColorDebug,
        isVideoSinkActive = isVideoSinkCreatedOnRenderer
    )

    private fun publishHdrToneMappingState() {
        val snap = currentHdrToneMappingState()
        _state.update { it.copy(hdrToneMappingState = snap) }
    }

    private fun isVideoFrameProcessingError(error: PlaybackException): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is VideoFrameProcessingException) return true
            val name = cur.javaClass.simpleName
            val msg = cur.message.orEmpty()
            if (name.contains("GlException", ignoreCase = true) ||
                msg.contains("GlException", ignoreCase = true) ||
                msg.contains("EGL", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun applyVideoEffectsForPipeline(pipeline: HdrToneMappingPipeline) {
        // Always update the live atomic shader uniform immediately (< 16 ms next-frame switch!)
        liveHdrGlEffect.setPipeline(pipeline)
        if (pipeline.usesGpuShader && !videoEffectsAttachedToPlayer) {
            runCatching {
                player.setVideoEffects(listOf<Effect>(liveHdrGlEffect))
                videoEffectsAttachedToPlayer = true
            }
        }
    }

    private fun evaluateAndApplyHdrToneMapping(
        tracks: Tracks,
        allowVideoSinkReset: Boolean
    ) {
        // Inspect container track formats FIRST so video/dolby-vision, dvhe.05, ColorInfo, and
        // HEVC hvcC initializationData are never lost when MediaCodec swaps output to plain video/hevc!
        var selectedContainerFormat: Format? = null
        var firstVideoContainerFormat: Format? = null
        var sdrAlternativeGroup: Tracks.Group? = null
        var sdrAlternativeIndices: List<Int> = emptyList()
        var sdrAlternativeIsH264 = false
        var hasVideoGroups = false

        for (group in tracks.groups) {
            if (!isCurrentVideo(group)) continue
            hasVideoGroups = true
            val groupSdrIndices = mutableListOf<Int>()
            var groupHasH264Sdr = false
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                if (firstVideoContainerFormat == null) {
                    firstVideoContainerFormat = fmt
                }
                if (group.isTrackSelected(i) && selectedContainerFormat == null) {
                    selectedContainerFormat = fmt
                }
                if (group.isTrackSupported(i) && HdrFormatClassifier.isSdrFormat(fmt)) {
                    groupSdrIndices.add(i)
                    if (fmt.sampleMimeType.equals(MimeTypes.VIDEO_H264, ignoreCase = true)) {
                        groupHasH264Sdr = true
                    }
                }
            }
            if (groupSdrIndices.isNotEmpty() &&
                (sdrAlternativeGroup == null || (groupHasH264Sdr && !sdrAlternativeIsH264))
            ) {
                sdrAlternativeGroup = group
                sdrAlternativeIndices = groupSdrIndices
                sdrAlternativeIsH264 = groupHasH264Sdr
            }
        }

        val containerFmt = selectedContainerFormat ?: firstVideoContainerFormat
        val decoderFmt = lastVideoInputFormat ?: player.videoFormat
        val detection = HdrFormatClassifier.classifyDetailed(
            format = containerFmt,
            fallbackFormat = decoderFmt,
            decoderOutputColorTransfer = lastDecoderOutputColorTransfer,
            decoderOutputColorStandard = lastDecoderOutputColorStandard,
            decoderOutputColorRange = lastDecoderOutputColorRange,
            mediaHint = buildCurrentMediaHint()
        )
        detectedDynamicRange = detection.range
        detectedHdrSource = detection.source
        detectedRawColorDebug = detection.rawColorDebug

        val hasManualVideoOverride = trackSelector.picks?.video != null || player.trackSelectionParameters.overrides.values.any {
            it.type == C.TRACK_TYPE_VIDEO
        }
        hasAdaptiveSdrAlternativeInTracks = hasVideoGroups &&
            detectedDynamicRange.isHdr &&
            sdrAlternativeGroup != null &&
            sdrAlternativeIndices.isNotEmpty() &&
            !hasManualVideoOverride

        val prevPipeline = activeHdrPipeline
        val resolved = HdrToneMappingPolicy.resolvePipeline(
            mode = hdrToneMappingMode,
            streamRange = detectedDynamicRange,
            display = displayHdrProfile,
            gpuTier = weakGpuToneMapGuard.currentTier,
            hasAdaptiveSdrAlternative = hasAdaptiveSdrAlternativeInTracks,
            isFfmpegSoftwareForced = effectiveDecoderMode == VideoDecoderMode.SOFTWARE,
            hardwareCodecToneMapFailed = hwCodecToneMapIgnoredByDevice
        )
        activeHdrPipeline = resolved

        // Tier 1: Auto-select the full SDR adaptive ladder on multi-variant HLS/DASH streams for
        // non-HDR screens (preserves 360p -> 480p -> 720p -> 1080p ABR while excluding 4K DV/HDR).
        if (resolved == HdrToneMappingPipeline.ADAPTIVE_SDR_TRACK &&
            sdrAlternativeGroup != null &&
            sdrAlternativeIndices.isNotEmpty()
        ) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .addOverride(TrackSelectionOverride(sdrAlternativeGroup.mediaTrackGroup, sdrAlternativeIndices))
                .build()
        }

        val hwCodecToneMapToggled = prevPipeline.usesHardwareCodecToneMap != resolved.usesHardwareCodecToneMap

        // Update live GL shader uniform & ensure setVideoEffects is registered on player
        applyVideoEffectsForPipeline(resolved)
        publishHdrToneMappingState()

        // Show concise non-sticky activation toast once per distinct active pipeline
        if (resolved != lastToastedHdrPipeline) {
            val toast = HdrToneMappingPolicy.buildActivationToast(detectedDynamicRange, resolved)
            if (toast != null) {
                lastToastedHdrPipeline = resolved
                onHdrToneMappingNotice?.invoke(toast)
            }
        }

        // CRITICAL Media3 lifecycle fix: MediaCodecVideoRenderer.onEnabled() only creates its
        // PlaybackVideoGraphWrapper (videoSink) if videoEffects != null BEFORE onEnabled() runs
        // (after onReset()). If a GPU shader is now required and videoSink hasn't been created yet
        // on this ExoPlayer instance, run ONE clean stop -> clearMediaItems -> setVideoEffects ->
        // prepare cycle at the exact current millisecond so OpenGL tone-mapping is 100% active!
        val needsOneShotVideoSinkAttach = resolved.usesGpuShader &&
            !isVideoSinkCreatedOnRenderer &&
            !hasTriggeredVideoSinkResetForMedia
        val needsReloadForHwCodec = hwCodecToneMapToggled && !resolved.usesGpuShader

        if (allowVideoSinkReset && (needsOneShotVideoSinkAttach || needsReloadForHwCodec)) {
            val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
            if (!targetUrl.isNullOrBlank() && hasLoadedMedia()) {
                if (needsOneShotVideoSinkAttach) {
                    hasTriggeredVideoSinkResetForMedia = true
                }
                val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
                val wasPlaying = player.playWhenReady || _state.value.isPlaying
                // Keep the current Surface attached (no clearVideoSurface race!) while forcing
                // MediaCodecVideoRenderer.onReset() so onEnabled() creates videoSink cleanly.
                player.stop()
                player.clearMediaItems()
                if (resolved.usesGpuShader) {
                    liveHdrGlEffect.setPipeline(resolved)
                    runCatching {
                        player.setVideoEffects(listOf<Effect>(liveHdrGlEffect))
                        videoEffectsAttachedToPlayer = true
                    }
                }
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

    /**
     * Safely switches between zero-copy `SurfaceView` and GPU-matrix `TextureView` for Zoom &
     * Resize on Android TV and API <= 29 devices (eliminating `MediaCodec.native_setSurface`
     * `cannot change usage from 0x402933 to 0x402b00` crashes).
     * Stops and detaches MediaCodec FIRST before invoking [onSurfaceBackendCommit] so Compose
     * swaps the view while ExoPlayer is idle, then re-prepares at the exact playback millisecond.
     */
    fun switchVideoSurfaceBackendSafely(onSurfaceBackendCommit: () -> Unit) {
        cancelPendingSurfaceRecovery()
        val nowElapsed = SystemClock.elapsedRealtime()
        frameDropAnalyzer.markSeekOrTransition(nowElapsed)
        videoFreezeWatchdog.markSeekOrTransition(nowElapsed, graceMs = 10_000L)

        val targetUrl = candidateUrls.getOrNull(activeMirrorIndex) ?: activeMediaUri
        if (!hasLoadedMedia() || targetUrl.isNullOrBlank()) {
            onSurfaceBackendCommit()
            return
        }

        val resumeMs = player.currentPosition.takeIf { it > 0L } ?: lastRequestedStartPosMs
        val wasPlaying = player.playWhenReady || _state.value.isPlaying || lastAutoPlay

        player.playWhenReady = false
        player.stop()
        player.clearVideoSurface()
        player.clearMediaItems()
        allocator.trim()
        onSurfaceBackendCommit()

        val runnable = Runnable {
            pendingSurfaceRecoveryAction = null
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
        pendingSurfaceRecoveryAction = runnable
        mainHandler.postDelayed(runnable, 180L)
    }

    private fun cancelPendingSurfaceRecovery() {
        pendingSurfaceRecoveryAction?.let { mainHandler.removeCallbacks(it) }
        pendingSurfaceRecoveryAction = null
    }

    /**
     * Safely resets the video renderer/surface during freeze recovery:
     * - Under [useStationarySurfacePolicy] (Android TV & API <= 29 OMX), NEVER destroys/recreates
     *   `PlayerView` or swaps `SurfaceView` -> `TextureView` (eliminates `0x402933 -> 0x402b00`
     *   `native_setSurface` crashes and BufferQueue generation churn). Instead cleanly stops
     *   `MediaCodec` and reuses the stationary `SurfaceView`.
     * - On modern phones (API 30+), always stops `MediaCodec` BEFORE any surface backend swap.
     */
    private fun schedulePostSurfaceReset(
        forceTextureView: Boolean,
        stopPlayerFirst: Boolean,
        onSurfaceReady: () -> Unit
    ) {
        cancelPendingSurfaceRecovery()
        val effectiveForceTexture = forceTextureView && !useStationarySurfacePolicy
        val shouldStopFirst = stopPlayerFirst || effectiveForceTexture

        if (useStationarySurfacePolicy) {
            if (shouldStopFirst) {
                player.stop()
                player.clearMediaItems()
                allocator.trim()
            }
            _state.update {
                it.copy(
                    forceTextureView = false,
                    ffmpegAvailable = isFfmpegExtensionAvailable
                )
            }
            val runnable = Runnable {
                pendingSurfaceRecoveryAction = null
                onSurfaceReady()
            }
            pendingSurfaceRecoveryAction = runnable
            mainHandler.post(runnable)
            return
        }

        if (shouldStopFirst) {
            player.stop()
            player.clearMediaItems()
            allocator.trim()
        }
        player.clearVideoSurface()
        _state.update {
            it.copy(
                surfaceResetToken = it.surfaceResetToken + 1,
                forceTextureView = it.forceTextureView || effectiveForceTexture,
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

        // On Android TV & API <= 29 stationary-surface devices, automatic freeze recovery must NEVER
        // call destructive player.stop() / disconnectFromSurface / abandonAudioFocus(); downgrade to
        // a non-destructive in-buffer keyframe resync if a destructive action ever arrives.
        val effectiveAction = if (useStationarySurfacePolicy &&
            action != VideoFreezeRecoveryAction.NONE &&
            action != VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC
        ) {
            VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC
        } else {
            action
        }

        when (effectiveAction) {
            VideoFreezeRecoveryAction.NONE -> Unit

            VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC -> {
                // Tier 1: Non-destructive in-buffer keyframe nudge (+500ms / NEXT_SYNC) on the
                // existing stationary surface — zero surface detach or BufferQueue churn!
                val resumeMs = VideoFreezeWatchdog.computeRecoveryResumePositionMs(
                    currentPositionMs = currentPos,
                    durationMs = durationMs,
                    isLiveStream = isLive,
                    forwardNudgeMs = 500L
                )
                player.setSeekParameters(SeekParameters.NEXT_SYNC)
                player.seekTo(resumeMs)
                player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                if (wasPlaying) {
                    player.playWhenReady = true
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
            if (!isCurrentVideo(group)) return@forEachIndexed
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
        autoSelectAudioId: String? = lastAutoSelectAudioId,
        selectNewSubtitle: Boolean = false
    ) {
        resetEditionCallbacks()
        val generation = sourceGeneration
        val session = mix
        if (session != null) trackSelector.updatePicks(session.picksAt(startPositionMs), reselect = false)
        val picks = trackSelector.picks
        val keepTextOff = picks != null && C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes
        pendingAutoSelectSubtitleId = autoSelectSubtitleId.takeIf { !keepTextOff && (picks == null || selectNewSubtitle) }
        pendingAutoSelectAudioId = autoSelectAudioId.takeIf { picks?.audio == null }
        renderedFirstFrame = false
        lastFrameReportMs = 0L
        loadErrorHandlingPolicy.hasNextMirror = activeMirrorIndex + 1 < candidateUrls.size
        httpDataSourceFactory.observations.reset(targetUrl)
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
            sub.configuration(playableUri, default = isTarget)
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
                editionMix = session?.let { current ->
                    EditionMixState(
                        titleB = current.secondary.title, loading = true,
                        tailStartMs = current.tailStartMs, pastB = current.isPastB(safeStart)
                    )
                } ?: it.editionMix,
                subtitlesDisabled = keepTextOff,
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

        if (subtitleConfigs.isNotEmpty() && !keepTextOff) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }

        if (forceResetRenderer) {
            // Stop and release MediaCodec / FFmpeg cleanly and trim 64 KB heap segments.
            // Under stationary SurfaceView policy (TV / API <= 29), keep the healthy SurfaceView
            // attached without bumping surfaceResetToken so OMX never sees live BufferQueue churn.
            player.stop()
            if (!useStationarySurfacePolicy) {
                player.clearVideoSurface()
            }
            player.clearMediaItems()
            allocator.trim()
            _state.update {
                it.copy(
                    surfaceResetToken = if (useStationarySurfacePolicy) it.surfaceResetToken else it.surfaceResetToken + 1,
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

        val rawPrimarySource: MediaSource = if (isHlsSource) {
            val baseItem = MediaItem.Builder()
                .setUri(Uri.parse(targetUrl))
                .setMimeType(MimeTypes.APPLICATION_M3U8)
                .build()
            val hls = hlsMediaSourceFactory.createMediaSource(baseItem)
            if (session != null) EditionHlsMediaSource(hls) else hls
        } else {
            val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(targetUrl))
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

        val primary = mergePlaybackSidecars(
            primary = syncedPrimarySource,
            audio = externalAudios.map(::buildSyncedExternalAudioSource),
            subtitles = subtitleConfigs,
            dataSourceFactory = directDataSourceFactory,
            loadErrorHandlingPolicy = loadErrorHandlingPolicy
        )

        val finalMediaSource = if (session == null) primary else {
            mainHandler.postDelayed(editionTimeout, 25_000L)
            mergeMovieEditions(
                context = appContext,
                primary = primary,
                secondary = session.secondary,
                subtitleB = session.subtitleB,
                durationA = session.durationA,
                client = streamingOkHttpClient,
                bandwidthMeter = bandwidthMeter,
                audioDelayUs = { audioDelayUs.get() },
                subtitleDelayUs = { subtitleDelayUs.get() },
                onFirstTrackPts = { type, pts -> autoSyncEngine.recordFirstTrackPts(type, pts) },
                onDurationB = { duration -> mainHandler.post { onEditionDuration(generation, duration) } },
                onInvalid = { reason ->
                    mainHandler.post {
                        if (generation == sourceGeneration && mix != null) removeEditionB(reason)
                    }
                }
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
        cancelDeferredPrepare()
        player.setMediaSource(finalMediaSource, effectiveStartMs)
        val surface = player.surfaceSize
        if ((surface.width > 0 && surface.height > 0) || isVideoSurfaceBackgrounded) {
            player.prepare()
        } else {
            waitingForSurface = true
            mainHandler.postDelayed(prepareFallback, 1_500L)
        }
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
            networkTransportLabel = if (activeMediaIsLocal) "Local" else httpDataSourceFactory.activeTransportLabel(),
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
        if (hasLoadedMedia()) syncEditionBoundary(pos)
        val buffered = player.bufferedPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val isLive = player.isCurrentMediaItemLive
        val bufferAheadMs = (buffered - pos).coerceAtLeast(0L)
        parallelPrefetchManager.setLowBufferMode(bufferAheadMs < 8_000L)
        val nowElapsed = SystemClock.elapsedRealtime()
        val isSwDec = if (activeVideoDecoderName.isNotBlank()) {
            DecoderFallbackHelper.isSoftwareCodecName(activeVideoDecoderName)
        } else {
            effectiveDecoderMode == VideoDecoderMode.SOFTWARE
        }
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
            if (com.example.BuildConfig.BUILD_TYPE == "preview" && nowElapsed - lastFrameReportMs >= 3_000L) {
                lastFrameReportMs = nowElapsed
                android.util.Log.i("CineFrames", "first=$renderedFirstFrame buffers=$decoderRendered callbacks=$callbackFrames position=$pos")
            }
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

        // Smart Weak-GPU fallback: step down FULL -> FAST -> DISABLED if sustained steady frame drops occur
        val gpuStepDown = weakGpuToneMapGuard.evaluateFrameDrops(
            snapshot = fdSnap,
            isPlayingSteady = player.isPlaying && player.playbackState == Player.STATE_READY,
            isGpuShaderActive = activeHdrPipeline.usesGpuShader
        )
        if (gpuStepDown != null) {
            evaluateAndApplyHdrToneMapping(tracks = currentTracks, allowVideoSinkReset = false)
            onHdrToneMappingNotice?.invoke(gpuStepDown.reasonMessage)
        }

        val hdrSnap = currentHdrToneMappingState()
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
            renderedBuffers = player.videoDecoderCounters?.renderedOutputBufferCount ?: 0,
            renderedFirstFrame = renderedFirstFrame,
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
            networkTransportLabel = if (activeMediaIsLocal) "Local" else httpDataSourceFactory.activeTransportLabel(),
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
            hdrDynamicRangeLabel = hdrSnap.detectedDynamicRange.shortLabel,
            hdrToneMappingSummary = hdrSnap.statsSummary(),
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
        resetEditionCallbacks()
        cancelDeferredPrepare()
        cancelPendingAudioDelayRealign()
        cancelPendingSurfaceRecovery()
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
        applyVideoEffectsForPipeline(HdrToneMappingPipeline.PASSTHROUGH)
        // Stop the decoder before detaching its output, including the native software renderer.
        player.stop()
        player.clearVideoSurface()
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
        val session = mix
        if (session?.isPastB(effectiveSeekMs) == true) {
            // Disable B before the seek. A short child must not dictate the seek position.
            syncEditionBoundary(effectiveSeekMs)
        }
        val exact = session?.tailStartMs != null
        if (exact) player.setSeekParameters(SeekParameters.EXACT)
        player.seekTo(effectiveSeekMs)
        if (exact) player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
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
        startPosMs: Long,
        format: StreamFormat = activeMediaFormat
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
        // Keep the bounded EBML sniff for unidentified links, but don't compete with startup
        // (or independently retry an unavailable origin) for known MP4 and manifest inputs.
        val container = if (format == StreamFormat.AUTO) MediaFormatDetector.detectFormat(initialUrl) else format
        if (container == StreamFormat.AUTO || container == StreamFormat.MKV || container == StreamFormat.WEBM ||
            MkvSyncInspector.isCandidateMkvUri(initialUrl)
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
        if (option !in _state.value.subtitleTracks) return
        val group = currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_TEXT || option.trackIndex !in 0 until group.length) return
        pendingAutoSelectSubtitleId = null
        val builder = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        val picks = requestedEditionPicks
        if (picks != null) {
            // Media3 reapplies overrides *after* selectAllTracks. An override for B here
            // would pin B across the boundary even after the selector had restored A.
            val text = EditionTrack.from(group.mediaTrackGroup, option.trackIndex, picks.mixed)
            updateEditionPicks(picks.copy(text = text))
        } else {
            builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
        }
        player.trackSelectionParameters = builder.build()
        autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
        _state.update { it.copy(subtitlesDisabled = false) }
    }

    fun disableSubtitles() {
        pendingAutoSelectSubtitleId = null
        requestedEditionPicks?.let { updateEditionPicks(it.copy(text = null), reselect = false) }
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        _state.update { it.copy(subtitlesDisabled = true) }
    }

    fun selectAudioTrack(option: TrackOption) {
        val group = currentTracks.groups.getOrNull(option.groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_AUDIO || option.trackIndex !in 0 until group.length) return
        if (option !in _state.value.audioTracks) return
        lastAutoSelectAudioId = option.externalAudioId
        pendingAutoSelectAudioId = null
        requestedEditionPicks?.let { picks ->
            val audio = EditionTrack.from(group.mediaTrackGroup, option.trackIndex, picks.mixed)
            updateEditionPicks(picks.copy(audio = audio))
            autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
            return
        }
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex)))
            .build()
    }

    private fun resetEditionVideoState() {
        lastVideoInputFormat = null
        lastDecoderOutputColorTransfer = Format.NO_VALUE
        lastDecoderOutputColorStandard = Format.NO_VALUE
        lastDecoderOutputColorRange = Format.NO_VALUE
        hwCodecToneMapIgnoredByDevice = false
        triedFallbackVideoTrackIds.clear()
    }

    fun selectVideoTrack(option: TrackOption?) {
        if (option != null && option !in _state.value.videoTracks) return
        val builder = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        val picks = requestedEditionPicks
        if (picks != null) {
            val source = option?.edition ?: trackSelector.picks?.videoEdition ?: picks.videoEdition
            val fixed = if (option == null || option.isAuto) null else {
                val group = currentTracks.groups.getOrNull(option.groupIndex) ?: return
                EditionTrack.from(group.mediaTrackGroup, option.trackIndex, picks.mixed)
            }
            if (source != picks.videoEdition) {
                resetEditionVideoState()
                autoSyncEngine.resetTimelineAfterSeekOrOffsetChange()
            }
            updateEditionPicks(picks.copy(videoEdition = source, video = fixed))
            // An Auto ladder restricted to one playable quality can have the exact same
            // renderer selection as a manual lock. Media3 won't send onTracksChanged then.
            if (source == picks.videoEdition) refreshTrackList(currentTracks)
        } else if (option != null) {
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
        clearEditionSession()
        cancelDeferredPrepare()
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
        player.stop()
        player.clearVideoSurface()
        player.clearMediaItems()
        allocator.trim()
        player.release()
        httpDataSourceFactory.release()
    }

    private fun refreshTrackList(tracks: Tracks) {
        val videoList = mutableListOf<TrackOption>()
        val audioList = mutableListOf<TrackOption>()
        val subList = mutableListOf<TrackOption>()
        val mixed = trackSelector.picks?.takeIf { it.mixed }

        tracks.groups.forEachIndexed { groupIdx, group ->
            val edition = mixed?.let { editionOf(group.mediaTrackGroup.id) }
            if (mixed?.pastB == true && edition == Edition.B) return@forEachIndexed
            val prefix = if (edition == null) "" else "$edition · "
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
                            if (edition != null) {
                                val range = HdrFormatClassifier.classify(format)
                                if (range.isHdr) append("${range.shortLabel} · ")
                            }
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
                                label = prefix + label,
                                detail = detail.ifBlank { "Adaptive Video" },
                                language = format.language,
                                isSelected = selected,
                                edition = edition
                            )
                        )
                    }

                    C.TRACK_TYPE_AUDIO -> {
                        val extAudioId = if (edition == Edition.B) null else ExternalAudioTrack.extractAudioId(format.id)
                        val isExternal = extAudioId != null
                        val langName = format.language?.let {
                            Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() && d != "und" }
                        }
                        val label = format.label?.takeIf { it.isNotBlank() }
                            ?: langName
                            ?: "Audio Track ${audioList.size + 1}"
                        val detail = buildString {
                            if (isExternal) {
                                append("External audio")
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
                                label = prefix + label,
                                detail = detail.ifBlank { if (isExternal) "External Audio URL" else "Audio" },
                                language = format.language,
                                isSelected = selected,
                                isExternal = isExternal,
                                externalAudioId = extAudioId,
                                edition = edition
                            )
                        )
                    }

                    C.TRACK_TYPE_TEXT -> {
                        val isExternal = ExternalSubtitle.extractId(format.id) != null
                        val langName = format.language?.let {
                            Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() && d != "und" }
                        }
                        val label = format.label?.takeIf { it.isNotBlank() }
                            ?: langName
                            ?: "Subtitle Track ${subList.size + 1}"
                        val detail = if (isExternal) {
                            "External subtitle"
                        } else {
                            "Embedded · ${SubtitleMediaSourceBuilder.formatSubtitleCodecLabel(format.sampleMimeType, format.codecs)}"
                        }
                        subList.add(
                            TrackOption(
                                id = format.id ?: "t_${groupIdx}_$trackIdx",
                                groupIndex = groupIdx,
                                trackIndex = trackIdx,
                                label = prefix + label,
                                detail = detail,
                                language = format.language,
                                isSelected = selected,
                                isExternal = isExternal,
                                edition = edition
                            )
                        )
                    }
                }
            }
        }

        val disabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        val externalAudioActive = audioList.any { it.isExternal && it.isSelected }
        val sortedVideo = videoList.sortedByDescending { v ->
            tracks.groups[v.groupIndex].getTrackFormat(v.trackIndex).height
        }
        _state.update {
            it.copy(
                videoTracks = if (mixed == null) sortedVideo else editionVideoOptions(sortedVideo, mixed),
                audioTracks = if (mixed == null) audioList else audioList.sortedBy { it.edition },
                subtitleTracks = editionSubtitleOptions(subList),
                subtitlesDisabled = disabled,
                isExternalAudioActive = externalAudioActive
            )
        }
    }
}
