package com.example

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.example.model.AspectRatioMode
import com.example.player.CinePlayerManager
import com.example.player.DecoderFallbackHelper
import com.example.player.HdrToneMapShaders
import com.example.player.MultiCodecAbrPolicy
import com.example.player.SmartMediaCodecSelector
import com.example.player.VideoDecoderMode
import com.example.player.VideoFreezeRecoveryAction
import com.example.player.VideoFreezeWatchdog
import com.example.player.VideoResizeEngine
import com.example.player.VideoSurfaceBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TvMultiCodecStabilityTest {

    @Test
    fun onlyAutomaticNonSecureEmulatorAvcUsesNativeDecoderAndAllowsHardwareRecovery() {
        var mode = VideoDecoderMode.AUTO
        var available = true
        val blocked = mutableSetOf<String>()
        val selector = SmartMediaCodecSelector(
            modeProvider = { mode }, blockedCodecNamesProvider = { blocked },
            hasFfmpegFallbackProvider = { available }, useEmulatorAvcWorkaround = true
        )
        assertTrue(selector.useNativeAvc(MimeTypes.VIDEO_H264, false, false))
        assertFalse(selector.useNativeAvc(MimeTypes.VIDEO_H264, true, false))
        assertFalse(selector.useNativeAvc(MimeTypes.VIDEO_H264, false, true))
        assertFalse(selector.useNativeAvc(MimeTypes.VIDEO_H265, false, false))
        mode = VideoDecoderMode.HARDWARE
        assertFalse(selector.useNativeAvc(MimeTypes.VIDEO_H264, false, false))
        mode = VideoDecoderMode.AUTO
        available = false
        assertFalse(selector.useNativeAvc(MimeTypes.VIDEO_H264, false, false))
        available = true
        blocked.add("ffmpeg")
        assertFalse(selector.useNativeAvc(MimeTypes.VIDEO_H264, false, false))
    }

    @Test
    fun stationarySurfacePolicyKeepsFitOnSurfaceViewAndRoutesResizeOrZoomToTextureView() {
        // Default 100% Fit stays on zero-copy SurfaceView even for SW decode on TV/API<=29
        assertEquals(
            VideoSurfaceBackend.SURFACE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.FIT,
                customZoomScale = 1.0f,
                isSoftwareDecoder = false,
                isInPipMode = false,
                preferStationarySurfaceView = true
            )
        )
        assertEquals(
            VideoSurfaceBackend.SURFACE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.FIT,
                customZoomScale = 1.0f,
                isSoftwareDecoder = true,
                isInPipMode = false,
                preferStationarySurfaceView = true
            )
        )

        // Custom zoom > 1.01x in FIT mode must switch to TextureView GPU Matrix even on TV
        assertEquals(
            VideoSurfaceBackend.TEXTURE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.FIT,
                customZoomScale = 1.25f,
                isSoftwareDecoder = false,
                isInPipMode = false,
                preferStationarySurfaceView = true
            )
        )

        // Every active resize mode (Zoom, Cinema, Fill, 16:9, 4:3) must use TextureView GPU Matrix
        AspectRatioMode.entries
            .filter { it != AspectRatioMode.FIT }
            .forEach { mode ->
                assertEquals(
                    "Expected TEXTURE_VIEW GPU Matrix for $mode",
                    VideoSurfaceBackend.TEXTURE_VIEW,
                    VideoResizeEngine.resolveSurfaceBackend(
                        mode = mode,
                        customZoomScale = 1.0f,
                        isSoftwareDecoder = false,
                        isInPipMode = false,
                        preferStationarySurfaceView = true
                    )
                )
            }

        // PiP always forces SURFACE_VIEW regardless of mode/zoom
        assertEquals(
            VideoSurfaceBackend.SURFACE_VIEW,
            VideoResizeEngine.resolveSurfaceBackend(
                mode = AspectRatioMode.CINEMA_ZOOM,
                customZoomScale = 1.5f,
                isSoftwareDecoder = true,
                isInPipMode = true,
                preferStationarySurfaceView = true
            )
        )
    }

    @Test
    fun multiCodecAbrPolicyPrefersH264LadderOnTvAndNonDvDisplays() {
        assertTrue(
            MultiCodecAbrPolicy.shouldPreferH264Ladder(
                isTvOrConstrained = true,
                displaySupportsHdr = true,
                displaySupportsDolbyVision = true
            )
        )
        assertTrue(
            MultiCodecAbrPolicy.shouldPreferH264Ladder(
                isTvOrConstrained = false,
                displaySupportsHdr = false,
                displaySupportsDolbyVision = false
            )
        )
        assertFalse(
            MultiCodecAbrPolicy.shouldPreferH264Ladder(
                isTvOrConstrained = false,
                displaySupportsHdr = true,
                displaySupportsDolbyVision = true
            )
        )

        val mimes = MultiCodecAbrPolicy.preferredVideoMimeTypes(preferH264Ladder = true)
        assertEquals(MimeTypes.VIDEO_H264, mimes.first())
        assertTrue(mimes.contains(MimeTypes.VIDEO_H265))
        assertEquals(0, MultiCodecAbrPolicy.preferredVideoMimeTypes(preferH264Ladder = false).size)
        assertEquals(12_000_000, CinePlayerManager.TV_SAFE_MAX_VIDEO_BITRATE)
    }

    @Test
    fun multiCodecAbrPolicyCollectsFullSdrLadderExcludingHdrAndDvOrig() {
        val formats = listOf(
            Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setHeight(360).setPeakBitrate(1_860_000).build(),
            Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setHeight(720).setPeakBitrate(6_100_000).build(),
            Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setHeight(1080).setPeakBitrate(9_771_993).build(),
            Format.Builder()
                .setSampleMimeType(MimeTypes.VIDEO_H265)
                .setHeight(2160)
                .setPeakBitrate(26_250_000)
                .setColorInfo(
                    ColorInfo.Builder()
                        .setColorTransfer(C.COLOR_TRANSFER_ST2084)
                        .setColorSpace(C.COLOR_SPACE_BT2020)
                        .setLumaBitdepth(10)
                        .build()
                )
                .build()
        )
        assertEquals(listOf(0, 1, 2), MultiCodecAbrPolicy.collectSdrTrackIndices(formats))
    }

    @Test
    fun network403AndExtm3uParserErrorsNeverTriggerVideoDecoderFailover() {
        val dataSpec = DataSpec(Uri.parse("https://example.com/master.m3u8"))
        val http403Cause = HttpDataSource.InvalidResponseCodeException(
            403,
            "Forbidden",
            null,
            emptyMap(),
            dataSpec,
            ByteArray(0)
        )
        val http403Err = PlaybackException(
            "HTTP 403",
            http403Cause,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
        assertTrue(DecoderFallbackHelper.isNetworkOrManifestError(http403Err))
        assertFalse(DecoderFallbackHelper.isDecoderError(http403Err))

        val extm3uCause = ParserException.createForMalformedManifest(
            "Input does not start with the #EXTM3U header.",
            null
        )
        val parserErr = PlaybackException(
            "Malformed HLS manifest",
            extm3uCause,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
        )
        assertTrue(DecoderFallbackHelper.isNetworkOrManifestError(parserErr))
        assertFalse(DecoderFallbackHelper.isDecoderError(parserErr))
    }

    @Test
    fun nativeSetSurfaceGrallocUsageErrorIsSeparatedFromDecoderErrors() {
        val surfaceCause = IllegalArgumentException("ACodec: cannot change usage from 0x402933 to 0x402b00 in native_setSurface")
        val surfaceErr = PlaybackException(
            "Surface swap failure",
            surfaceCause,
            PlaybackException.ERROR_CODE_DECODING_FAILED
        )
        assertTrue(DecoderFallbackHelper.isSurfaceUsageError(surfaceErr))
        assertFalse(DecoderFallbackHelper.isDecoderError(surfaceErr))
    }

    @Test
    fun dvP5ShaderIncludesAntiPosterizationSoftGamutCurve() {
        val shader = HdrToneMapShaders.FRAGMENT_LIVE_UBER
        assertTrue(shader.contains("softGamutAndToneMapDvP5"))
        assertTrue(shader.contains("uMode == 1"))
        assertTrue(shader.contains("uMode == 2"))
        assertTrue(shader.contains("uMatrixMode"))
    }

    @Test
    fun tvAbrCapLocks720pPanelsTo720pAnd1080pPanelsTo1080p() {
        val hdReady720 = MultiCodecAbrPolicy.computeTvVideoCap(1280, 720)
        assertTrue(hdReady720.isHdReady720pPanel)
        assertEquals(1280, hdReady720.maxWidth)
        assertEquals(720, hdReady720.maxHeight)
        assertEquals(6_500_000, hdReady720.maxBitrateBps)
        assertEquals(4_500_000L, hdReady720.initialWifiBitrateBps)

        val hdReady1366 = MultiCodecAbrPolicy.computeTvVideoCap(1366, 768)
        assertTrue(hdReady1366.isHdReady720pPanel)
        assertEquals(1280, hdReady1366.maxWidth)
        assertEquals(720, hdReady1366.maxHeight)

        val fullHd = MultiCodecAbrPolicy.computeTvVideoCap(1920, 1080)
        assertFalse(fullHd.isHdReady720pPanel)
        assertEquals(1920, fullHd.maxWidth)
        assertEquals(1080, fullHd.maxHeight)
        assertEquals(12_000_000, fullHd.maxBitrateBps)
        assertEquals(6_000_000L, fullHd.initialWifiBitrateBps)

        val uhd4k = MultiCodecAbrPolicy.computeTvVideoCap(3840, 2160)
        assertFalse(uhd4k.isHdReady720pPanel)
        assertEquals(1920, uhd4k.maxWidth)
        assertEquals(1080, uhd4k.maxHeight)
    }

    @Test
    fun tvAbrHysteresisPrevents1080p480pOscillationAndExcludesFfmpegVideoOnTv() {
        assertEquals(25_000, MultiCodecAbrPolicy.TV_ABR_MIN_DURATION_FOR_QUALITY_INCREASE_MS)
        assertEquals(8_000, MultiCodecAbrPolicy.TV_ABR_MAX_DURATION_FOR_QUALITY_DECREASE_MS)
        assertEquals(25_000, MultiCodecAbrPolicy.TV_ABR_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS)
        assertEquals(0.65f, MultiCodecAbrPolicy.TV_ABR_BANDWIDTH_FRACTION)
        assertTrue(
            MultiCodecAbrPolicy.TV_ABR_MIN_DURATION_FOR_QUALITY_INCREASE_MS -
                MultiCodecAbrPolicy.TV_ABR_MAX_DURATION_FOR_QUALITY_DECREASE_MS >= 15_000
        )

        assertFalse(MultiCodecAbrPolicy.shouldRegisterFfmpegVideoRenderer(isTelevisionDevice = true))
        assertTrue(MultiCodecAbrPolicy.shouldRegisterFfmpegVideoRenderer(isTelevisionDevice = true, nativeX64 = true))
        assertFalse(
            MultiCodecAbrPolicy.shouldRegisterFfmpegVideoRenderer(
                isTelevisionDevice = true, useStationarySurfacePolicy = true, nativeX64 = true
            )
        )
        assertFalse(
            MultiCodecAbrPolicy.shouldRegisterFfmpegVideoRenderer(
                isTelevisionDevice = false,
                useStationarySurfacePolicy = true
            )
        )
        assertTrue(
            MultiCodecAbrPolicy.shouldRegisterFfmpegVideoRenderer(
                isTelevisionDevice = false,
                useStationarySurfacePolicy = false
            )
        )
    }

    private class FakeFfmpegDecoderException(message: String) : Exception(message)

    @Test
    fun ffmpegBufferRenderErrorIsClassifiedAsSoftwareDecoderFailure() {
        val cause = FakeFfmpegDecoderException("Buffer render error")
        val playbackErr = PlaybackException(
            "Decoder video error",
            cause,
            PlaybackException.ERROR_CODE_DECODING_FAILED
        )
        val failedName = DecoderFallbackHelper.extractFailedDecoderName(playbackErr)
        assertEquals("ffmpeg", failedName)
        assertTrue(DecoderFallbackHelper.isSoftwareCodecName(failedName!!))
    }

    @Test
    fun tvWatchdogNeverKillsBufferingStreamsOrLoopsDestructiveDecoderRestarts() {
        val tvWatchdog = VideoFreezeWatchdog.forDevice(isTvOrStationarySurface = true)
        var nowMs = 10_000L
        var posMs = 0L
        tvWatchdog.resetForNewMedia(nowMs)

        // 1. Even 30s of STATE_BUFFERING with 10s buffered ahead must NEVER trigger any recovery on TV
        repeat(60) {
            nowMs += 500L
            val eval = tvWatchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = false,
                isPlaybackReady = false,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = 0L,
                callbackFrameCount = 0L,
                isSoftwareDecoder = false,
                canFallbackToSoftware = true,
                playWhenReady = true,
                isBuffering = true,
                bufferAheadMs = 10_000L
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }

        // 2. Playing with occasional frames + drop bursts (e.g. startup/ABR) must stay healthy
        var frames = 0L
        var dropped = 0L
        repeat(30) {
            nowMs += 500L
            posMs += 500L
            frames += 1L
            dropped += 8L
            val eval = tvWatchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = true,
                canFallbackToSoftware = false,
                droppedFrameCount = dropped,
                playWhenReady = true,
                isBuffering = false,
                bufferAheadMs = 12_000L
            )
            assertEquals(VideoFreezeRecoveryAction.NONE, eval.action)
        }

        // 3. Even on a sustained 60s zero-frame freeze while playing, TV watchdog triggers AT MOST
        //    one non-destructive SOFT_SURFACE_RESYNC and NEVER HARD_HARDWARE_RESET / SOFTWARE_HARD_RESET
        val actions = mutableListOf<VideoFreezeRecoveryAction>()
        repeat(120) {
            nowMs += 500L
            posMs += 500L
            val eval = tvWatchdog.evaluate(
                nowElapsedMs = nowMs,
                isPlaying = true,
                isPlaybackReady = true,
                hasActiveVideoTrack = true,
                isBackgroundAudioActive = false,
                playbackPositionMs = posMs,
                playbackSpeed = 1.0f,
                decoderRenderedCount = frames,
                callbackFrameCount = frames,
                isSoftwareDecoder = true,
                canFallbackToSoftware = true,
                playWhenReady = true,
                isBuffering = false,
                bufferAheadMs = 12_000L
            )
            if (eval.action != VideoFreezeRecoveryAction.NONE) {
                actions.add(eval.action)
            }
        }
        assertEquals(listOf(VideoFreezeRecoveryAction.SOFT_SURFACE_RESYNC), actions)
    }

    @Test
    fun buildConfig_matchesRelease() = assertReleaseMetadata()
}
