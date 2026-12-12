package com.example.player

import android.graphics.Matrix
import android.view.Gravity
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.model.AspectRatioMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Selects which underlying video surface hosts playback:
 * - [SURFACE_VIEW]: Zero-copy hardware overlay (ideal for default 100% Fit HW/HDR10 and PiP).
 * - [TEXTURE_VIEW]: GPU-composited surface driven by an exact [Matrix] transform inside a strictly
 *   screen-bounded viewport, immune to Android TV HWC negative-coordinate clamping and FFmpeg SW
 *   scaling limitations.
 */
enum class VideoSurfaceBackend(val shortLabel: String) {
    SURFACE_VIEW("Surface"),
    TEXTURE_VIEW("GPU Matrix")
}

/**
 * Pure GPU [Matrix] transform specification applied to a screen-bounded [TextureView]
 * (`MATCH_PARENT` + `RESIZE_MODE_FILL`).
 */
data class TextureTransformSpec(
    val scaleX: Float,
    val scaleY: Float,
    val rotationDegrees: Float,
    val pivotX: Float,
    val pivotY: Float,
    val effectiveZoomScale: Float,
    val displayAspectRatio: Float
)

/**
 * Pure layout specification describing how Media3's `exo_content_frame` (`AspectRatioFrameLayout`)
 * and `ExoPlayer.videoScalingMode` should be configured for any screen shape (16:9 Android TV,
 * 20:9 phones, tablets, multi-window, and Picture-in-Picture).
 *
 * Resizing ONLY `exo_content_frame` (on `SurfaceView`) or applying a GPU [Matrix] strictly to
 * [TextureView] inside a screen-bounded `MATCH_PARENT` container guarantees:
 * 1. Reliable scaling/cropping on every Android 7–14 TV box and smartphone (HW or FFmpeg SW).
 * 2. `exo_subtitles` (`SubtitleView`, a sibling of `exo_content_frame` inside `PlayerView`) stays
 *    anchored at exact `MATCH_PARENT` inside the TV overscan-safe area even in Cinema zoom or
 *    2.5× pinch zoom.
 */
data class VideoSurfaceLayoutSpec(
    val resizeMode: Int,
    val videoScalingMode: Int,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
    val useMatchParent: Boolean,
    val effectiveZoomScale: Float,
    val surfaceBackend: VideoSurfaceBackend = VideoSurfaceBackend.SURFACE_VIEW
)

@OptIn(UnstableApi::class)
object VideoResizeEngine {
    const val MIN_ZOOM_SCALE = 1.0f
    const val MAX_ZOOM_SCALE = 2.5f
    const val TV_MAX_ZOOM_SCALE = 1.60f
    const val TV_ZOOM_STEP = 0.05f
    const val CINEMA_TEXTURE_ZOOM = 1.34f
    private const val RATIO_16_9 = 16f / 9f
    private const val RATIO_4_3 = 4f / 3f
    private const val SAME_ASPECT_TOLERANCE = 0.03f
    private const val ZOOM_ACTIVE_EPSILON = 0.01f

    /**
     * Auto-switches between zero-copy hardware [VideoSurfaceBackend.SURFACE_VIEW] and GPU-matrix
     * [VideoSurfaceBackend.TEXTURE_VIEW]:
     * - PiP always stays on [VideoSurfaceBackend.SURFACE_VIEW] at 100% Fit.
     * - Any resize mode other than [AspectRatioMode.FIT] or custom zoom > 1.01× ALWAYS uses
     *   [VideoSurfaceBackend.TEXTURE_VIEW] for exact GPU Matrix transforms (immune to Android TV
     *   HWC negative-coordinate clamping). On TV / API <= 29, [PlayerScreen] transitions cleanly
     *   via stopped codec teardown so `native_setSurface` never collides.
     * - Software FFmpeg decoding in default 100% Fit stays on [VideoSurfaceBackend.SURFACE_VIEW]
     *   when [preferStationarySurfaceView] is true (avoiding unsolicited swaps during fallback),
     *   and uses [VideoSurfaceBackend.TEXTURE_VIEW] on modern phones.
     */
    fun resolveSurfaceBackend(
        mode: AspectRatioMode,
        customZoomScale: Float = MIN_ZOOM_SCALE,
        isSoftwareDecoder: Boolean = false,
        isInPipMode: Boolean = false,
        preferStationarySurfaceView: Boolean = false
    ): VideoSurfaceBackend {
        if (isInPipMode) return VideoSurfaceBackend.SURFACE_VIEW
        if (mode != AspectRatioMode.FIT) return VideoSurfaceBackend.TEXTURE_VIEW
        if (customZoomScale > MIN_ZOOM_SCALE + ZOOM_ACTIVE_EPSILON) return VideoSurfaceBackend.TEXTURE_VIEW
        if (isSoftwareDecoder && !preferStationarySurfaceView) return VideoSurfaceBackend.TEXTURE_VIEW
        return VideoSurfaceBackend.SURFACE_VIEW
    }

    /**
     * Computes exact GPU [Matrix] scale and rotation factors for a screen-bounded [TextureView]
     * (`MATCH_PARENT` + `RESIZE_MODE_FILL`).
     */
    fun computeTextureTransformSpec(
        mode: AspectRatioMode,
        viewWidthPx: Int,
        viewHeightPx: Int,
        videoWidthPx: Int,
        videoHeightPx: Int,
        pixelWidthHeightRatio: Float = 1.0f,
        unappliedRotationDegrees: Int = 0,
        customZoomScale: Float = MIN_ZOOM_SCALE,
        isInPipMode: Boolean = false
    ): TextureTransformSpec {
        val safeViewW = viewWidthPx.coerceAtLeast(1).toFloat()
        val safeViewH = viewHeightPx.coerceAtLeast(1).toFloat()
        val viewRatio = safeViewW / safeViewH
        val pivotX = safeViewW / 2f
        val pivotY = safeViewH / 2f

        val normalizedRot = ((unappliedRotationDegrees % 360) + 360) % 360
        val isQuarterTurn = normalizedRot == 90 || normalizedRot == 270
        val safePar = if (pixelWidthHeightRatio > 0f && pixelWidthHeightRatio.isFinite()) {
            pixelWidthHeightRatio
        } else {
            1.0f
        }

        val videoRatio = if (videoWidthPx > 0 && videoHeightPx > 0) {
            val rawW = videoWidthPx.toFloat() * safePar
            val rawH = videoHeightPx.toFloat()
            if (isQuarterTurn) rawH / rawW else rawW / rawH
        } else {
            viewRatio
        }

        val effectiveMode = if (isInPipMode) AspectRatioMode.FIT else mode
        val clampedZoom = if (isInPipMode) MIN_ZOOM_SCALE else customZoomScale.coerceIn(MIN_ZOOM_SCALE, MAX_ZOOM_SCALE)

        val fitScaleX = min(1f, videoRatio / viewRatio)
        val fitScaleY = min(1f, viewRatio / videoRatio)
        val cropScaleX = max(1f, videoRatio / viewRatio)
        val cropScaleY = max(1f, viewRatio / videoRatio)

        val (baseScaleX, baseScaleY) = when (effectiveMode) {
            AspectRatioMode.FIT -> fitScaleX to fitScaleY
            AspectRatioMode.ZOOM -> cropScaleX to cropScaleY
            AspectRatioMode.CINEMA_ZOOM -> {
                // Smart Cinema zoom: clears baked-in 2.39:1 bars inside 16:9 (1.34×) while
                // never double-zooming native 2.40:1 streams that already fill the frame at cropScale.
                max(cropScaleX, fitScaleX * CINEMA_TEXTURE_ZOOM) to
                    max(cropScaleY, fitScaleY * CINEMA_TEXTURE_ZOOM)
            }
            AspectRatioMode.FILL -> 1f to 1f
            AspectRatioMode.RATIO_16_9 -> min(1f, RATIO_16_9 / viewRatio) to min(1f, viewRatio / RATIO_16_9)
            AspectRatioMode.RATIO_4_3 -> min(1f, RATIO_4_3 / viewRatio) to min(1f, viewRatio / RATIO_4_3)
        }

        val finalScaleX = baseScaleX * clampedZoom
        val finalScaleY = baseScaleY * clampedZoom
        val effectiveZoom = if (effectiveMode == AspectRatioMode.CINEMA_ZOOM) {
            max(clampedZoom, (finalScaleX / fitScaleX.coerceAtLeast(0.001f)))
        } else {
            clampedZoom
        }

        return TextureTransformSpec(
            scaleX = finalScaleX,
            scaleY = finalScaleY,
            rotationDegrees = normalizedRot.toFloat(),
            pivotX = pivotX,
            pivotY = pivotY,
            effectiveZoomScale = effectiveZoom,
            displayAspectRatio = videoRatio
        )
    }

    /**
     * Converts [spec] into an Android [Matrix] ready for [TextureView.setTransform].
     */
    fun buildTextureMatrix(
        spec: TextureTransformSpec,
        viewWidthPx: Int,
        viewHeightPx: Int
    ): Matrix {
        val matrix = Matrix()
        val safeW = viewWidthPx.coerceAtLeast(1).toFloat()
        val safeH = viewHeightPx.coerceAtLeast(1).toFloat()
        val rot = ((spec.rotationDegrees.roundToInt() % 360) + 360) % 360
        when (rot) {
            90, 270 -> {
                matrix.setRotate(rot.toFloat(), spec.pivotX, spec.pivotY)
                matrix.postScale(
                    (safeW / safeH) * spec.scaleX,
                    (safeH / safeW) * spec.scaleY,
                    spec.pivotX,
                    spec.pivotY
                )
            }
            180 -> {
                matrix.setRotate(180f, spec.pivotX, spec.pivotY)
                matrix.postScale(spec.scaleX, spec.scaleY, spec.pivotX, spec.pivotY)
            }
            else -> {
                matrix.setScale(spec.scaleX, spec.scaleY, spec.pivotX, spec.pivotY)
            }
        }
        return matrix
    }

    /**
     * Formats compact live metadata for the Android TV Resize & Zoom bar header
     * (e.g. `"1920×800 · 2.40:1 · GPU Matrix"` or `"1920×1080 · 16:9 · Surface"`).
     */
    fun formatAspectMetadataBadge(
        videoWidthPx: Int,
        videoHeightPx: Int,
        pixelWidthHeightRatio: Float = 1.0f,
        unappliedRotationDegrees: Int = 0,
        backend: VideoSurfaceBackend
    ): String {
        if (videoWidthPx <= 0 || videoHeightPx <= 0) {
            return backend.shortLabel
        }
        val normalizedRot = ((unappliedRotationDegrees % 360) + 360) % 360
        val isQuarterTurn = normalizedRot == 90 || normalizedRot == 270
        val safePar = if (pixelWidthHeightRatio > 0f && pixelWidthHeightRatio.isFinite()) {
            pixelWidthHeightRatio
        } else {
            1.0f
        }
        val dispW = if (isQuarterTurn) videoHeightPx else (videoWidthPx * safePar).roundToInt()
        val dispH = if (isQuarterTurn) (videoWidthPx * safePar).roundToInt() else videoHeightPx
        val ratio = dispW.toFloat() / dispH.coerceAtLeast(1).toFloat()
        val ratioLabel = when {
            abs(ratio - RATIO_16_9) <= 0.03f -> "16:9"
            abs(ratio - RATIO_4_3) <= 0.03f -> "4:3"
            else -> String.format(Locale.US, "%.2f:1", ratio)
        }
        return "${dispW}×${dispH} · $ratioLabel · ${backend.shortLabel}"
    }

    /**
     * Formats the bottom-bar Aspect pill label, appending custom zoom percentage whenever zoomed
     * beyond 100% (e.g., `"145%"` in Fit mode, `"Cinema 135%"` in Cinema mode).
     */
    fun formatAspectPillLabel(mode: AspectRatioMode, customZoomScale: Float): String {
        val pct = (customZoomScale.coerceIn(MIN_ZOOM_SCALE, MAX_ZOOM_SCALE) * 100f).roundToInt()
        return when {
            pct <= 101 -> mode.label
            mode == AspectRatioMode.FIT -> "${pct}%"
            else -> "${mode.label} ${pct}%"
        }
    }

    /**
     * Computes exact pixel bounds, Media3 `resizeMode`, and `ExoPlayer.videoScalingMode` for the
     * `SurfaceView` video container (`exo_content_frame`).
     */
    fun computeSurfaceLayoutSpec(
        mode: AspectRatioMode,
        containerWidthPx: Int,
        containerHeightPx: Int,
        pinchZoomScale: Float = 1.0f,
        isInPipMode: Boolean = false
    ): VideoSurfaceLayoutSpec {
        if (isInPipMode) {
            return VideoSurfaceLayoutSpec(
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                targetWidthPx = containerWidthPx.coerceAtLeast(0),
                targetHeightPx = containerHeightPx.coerceAtLeast(0),
                useMatchParent = true,
                effectiveZoomScale = MIN_ZOOM_SCALE
            )
        }

        val clampedPinch = pinchZoomScale.coerceIn(MIN_ZOOM_SCALE, MAX_ZOOM_SCALE)
        val hasMeasuredContainer = containerWidthPx > 0 && containerHeightPx > 0

        return when (mode) {
            AspectRatioMode.FIT -> {
                if (!hasMeasuredContainer || clampedPinch <= 1.01f) {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                        targetWidthPx = containerWidthPx.coerceAtLeast(0),
                        targetHeightPx = containerHeightPx.coerceAtLeast(0),
                        useMatchParent = true,
                        effectiveZoomScale = MIN_ZOOM_SCALE
                    )
                } else {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                        targetWidthPx = (containerWidthPx * clampedPinch).roundToInt(),
                        targetHeightPx = (containerHeightPx * clampedPinch).roundToInt(),
                        useMatchParent = false,
                        effectiveZoomScale = clampedPinch
                    )
                }
            }

            AspectRatioMode.ZOOM -> {
                if (!hasMeasuredContainer || clampedPinch <= 1.01f) {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING,
                        targetWidthPx = containerWidthPx.coerceAtLeast(0),
                        targetHeightPx = containerHeightPx.coerceAtLeast(0),
                        useMatchParent = true,
                        effectiveZoomScale = MIN_ZOOM_SCALE
                    )
                } else {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING,
                        targetWidthPx = (containerWidthPx * clampedPinch).roundToInt(),
                        targetHeightPx = (containerHeightPx * clampedPinch).roundToInt(),
                        useMatchParent = false,
                        effectiveZoomScale = clampedPinch
                    )
                }
            }

            AspectRatioMode.CINEMA_ZOOM -> {
                val effectiveZoom = (mode.baseZoomScale * clampedPinch)
                    .coerceIn(mode.baseZoomScale, MAX_ZOOM_SCALE)
                if (!hasMeasuredContainer) {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING,
                        targetWidthPx = 0,
                        targetHeightPx = 0,
                        useMatchParent = true,
                        effectiveZoomScale = effectiveZoom
                    )
                } else {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING,
                        targetWidthPx = (containerWidthPx * effectiveZoom).roundToInt(),
                        targetHeightPx = (containerHeightPx * effectiveZoom).roundToInt(),
                        useMatchParent = false,
                        effectiveZoomScale = effectiveZoom
                    )
                }
            }

            AspectRatioMode.FILL -> {
                if (!hasMeasuredContainer || clampedPinch <= 1.01f) {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                        targetWidthPx = containerWidthPx.coerceAtLeast(0),
                        targetHeightPx = containerHeightPx.coerceAtLeast(0),
                        useMatchParent = true,
                        effectiveZoomScale = MIN_ZOOM_SCALE
                    )
                } else {
                    VideoSurfaceLayoutSpec(
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL,
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                        targetWidthPx = (containerWidthPx * clampedPinch).roundToInt(),
                        targetHeightPx = (containerHeightPx * clampedPinch).roundToInt(),
                        useMatchParent = false,
                        effectiveZoomScale = clampedPinch
                    )
                }
            }

            AspectRatioMode.RATIO_16_9 -> computeForcedRatioSpec(
                targetAspectRatio = RATIO_16_9,
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                pinchZoomScale = clampedPinch
            )

            AspectRatioMode.RATIO_4_3 -> computeForcedRatioSpec(
                targetAspectRatio = RATIO_4_3,
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                pinchZoomScale = clampedPinch
            )
        }
    }

    /**
     * Fits the largest centered box of [targetAspectRatio] inside the container and applies
     * `RESIZE_MODE_FILL` so `PlayerView.onVideoSizeChanged` never reverts the forced aspect box.
     */
    private fun computeForcedRatioSpec(
        targetAspectRatio: Float,
        containerWidthPx: Int,
        containerHeightPx: Int,
        pinchZoomScale: Float
    ): VideoSurfaceLayoutSpec {
        if (containerWidthPx <= 0 || containerHeightPx <= 0) {
            return VideoSurfaceLayoutSpec(
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL,
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                targetWidthPx = 0,
                targetHeightPx = 0,
                useMatchParent = true,
                effectiveZoomScale = pinchZoomScale
            )
        }

        val containerRatio = containerWidthPx.toFloat() / containerHeightPx.toFloat()
        val baseWidth: Float
        val baseHeight: Float
        if (containerRatio > targetAspectRatio) {
            // Container is wider than target ratio (e.g., 20:9 phone forcing 16:9, or 16:9 TV forcing 4:3)
            baseHeight = containerHeightPx.toFloat()
            baseWidth = baseHeight * targetAspectRatio
        } else {
            // Container is taller/narrower than target ratio (e.g., portrait phone or 4:3 display forcing 16:9)
            baseWidth = containerWidthPx.toFloat()
            baseHeight = baseWidth / targetAspectRatio
        }

        return VideoSurfaceLayoutSpec(
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL,
            videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
            targetWidthPx = (baseWidth * pinchZoomScale).roundToInt().coerceAtLeast(1),
            targetHeightPx = (baseHeight * pinchZoomScale).roundToInt().coerceAtLeast(1),
            useMatchParent = false,
            effectiveZoomScale = pinchZoomScale
        )
    }

    /**
     * Produces smart HUD feedback copy. On a 16:9 TV playing a 16:9 stream (including 2.39:1
     * widescreen movies encoded with baked-in black bars inside a 1920×1080 frame), Crop (`ZOOM`)
     * mathematically equals Fit — so we explicitly guide the user to press once more for Cinema 1.33×.
     */
    fun buildHudFeedbackSubtitle(
        mode: AspectRatioMode,
        videoWidth: Int,
        videoHeight: Int,
        containerWidth: Int,
        containerHeight: Int
    ): String {
        if (mode == AspectRatioMode.ZOOM &&
            videoWidth > 0 && videoHeight > 0 &&
            containerWidth > 0 && containerHeight > 0
        ) {
            val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
            val screenRatio = containerWidth.toFloat() / containerHeight.toFloat()
            val relativeDiff = abs(videoRatio - screenRatio) / screenRatio
            if (relativeDiff <= SAME_ASPECT_TOLERANCE) {
                return "Matches screen · press again for Cinema 1.33×"
            }
        }
        return mode.hudSubtitle
    }

    /**
     * Applies [mode], [pinchZoomScale], and [isInPipMode] to [playerView]:
     * - When backed by a [TextureView], keeps `exo_content_frame` strictly screen-bounded
     *   (`MATCH_PARENT` + `RESIZE_MODE_FILL`) and applies an exact GPU [Matrix] via
     *   [TextureView.setTransform] so Android TV HWCs and FFmpeg SW decoders can never clamp bounds.
     * - When backed by a `SurfaceView`, configures `exo_content_frame` and `ExoPlayer.videoScalingMode`.
     * - In both cases, `exo_subtitles` stays untouched at `MATCH_PARENT` inside the safe area.
     */
    fun applyToPlayerView(
        playerView: PlayerView,
        player: Player?,
        mode: AspectRatioMode,
        pinchZoomScale: Float = 1.0f,
        isInPipMode: Boolean = false,
        videoWidthHint: Int = 0,
        videoHeightHint: Int = 0,
        pixelWidthHeightRatioHint: Float = 1.0f,
        unappliedRotationDegreesHint: Int = 0
    ): VideoSurfaceLayoutSpec {
        val containerWidth = playerView.width.takeIf { it > 0 } ?: playerView.measuredWidth
        val containerHeight = playerView.height.takeIf { it > 0 } ?: playerView.measuredHeight

        playerView.clipChildren = true
        playerView.clipToPadding = true

        val contentFrame = playerView.findViewById<AspectRatioFrameLayout>(
            androidx.media3.ui.R.id.exo_content_frame
        )
        val textureView = playerView.videoSurfaceView as? TextureView

        if (textureView != null) {
            if (player is ExoPlayer) {
                runCatching {
                    if (player.videoScalingMode != C.VIDEO_SCALING_MODE_SCALE_TO_FIT) {
                        player.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                    }
                }
            }

            if (playerView.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FILL) {
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
            }
            if (contentFrame != null) {
                ensureMatchParentFrame(contentFrame, AspectRatioFrameLayout.RESIZE_MODE_FILL)
            }

            val texW = textureView.width.takeIf { it > 0 }
                ?: textureView.measuredWidth.takeIf { it > 0 }
                ?: containerWidth
            val texH = textureView.height.takeIf { it > 0 }
                ?: textureView.measuredHeight.takeIf { it > 0 }
                ?: containerHeight

            val liveVideoSize = runCatching { player?.videoSize }.getOrNull()
            val resolvedVideoW = liveVideoSize?.width?.takeIf { it > 0 } ?: videoWidthHint
            val resolvedVideoH = liveVideoSize?.height?.takeIf { it > 0 } ?: videoHeightHint
            val resolvedPar = if (liveVideoSize != null && liveVideoSize.width > 0) {
                liveVideoSize.pixelWidthHeightRatio
            } else {
                pixelWidthHeightRatioHint
            }
            val resolvedRot = if (liveVideoSize != null && liveVideoSize.width > 0) {
                liveVideoSize.unappliedRotationDegrees
            } else {
                unappliedRotationDegreesHint
            }

            val transformSpec = computeTextureTransformSpec(
                mode = mode,
                viewWidthPx = texW,
                viewHeightPx = texH,
                videoWidthPx = resolvedVideoW,
                videoHeightPx = resolvedVideoH,
                pixelWidthHeightRatio = resolvedPar,
                unappliedRotationDegrees = resolvedRot,
                customZoomScale = pinchZoomScale,
                isInPipMode = isInPipMode
            )

            if (texW > 0 && texH > 0) {
                val matrix = buildTextureMatrix(transformSpec, texW, texH)
                textureView.setTransform(matrix)
                textureView.invalidate()
            }

            return VideoSurfaceLayoutSpec(
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL,
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT,
                targetWidthPx = containerWidth.coerceAtLeast(0),
                targetHeightPx = containerHeight.coerceAtLeast(0),
                useMatchParent = true,
                effectiveZoomScale = transformSpec.effectiveZoomScale,
                surfaceBackend = VideoSurfaceBackend.TEXTURE_VIEW
            )
        }

        val spec = computeSurfaceLayoutSpec(
            mode = mode,
            containerWidthPx = containerWidth,
            containerHeightPx = containerHeight,
            pinchZoomScale = pinchZoomScale,
            isInPipMode = isInPipMode
        )

        if (player is ExoPlayer) {
            runCatching {
                if (player.videoScalingMode != spec.videoScalingMode) {
                    player.videoScalingMode = spec.videoScalingMode
                }
            }
        }

        if (playerView.resizeMode != spec.resizeMode) {
            playerView.resizeMode = spec.resizeMode
        }

        if (contentFrame != null) {
            val desiredWidth = if (spec.useMatchParent) ViewGroup.LayoutParams.MATCH_PARENT else spec.targetWidthPx
            val desiredHeight = if (spec.useMatchParent) ViewGroup.LayoutParams.MATCH_PARENT else spec.targetHeightPx
            val currentLp = contentFrame.layoutParams as? FrameLayout.LayoutParams
            val needsUpdate = currentLp == null ||
                currentLp.width != desiredWidth ||
                currentLp.height != desiredHeight ||
                currentLp.gravity != Gravity.CENTER

            if (needsUpdate) {
                contentFrame.layoutParams = FrameLayout.LayoutParams(
                    desiredWidth,
                    desiredHeight,
                    Gravity.CENTER
                )
            }
            contentFrame.resizeMode = spec.resizeMode
            contentFrame.requestLayout()
            contentFrame.invalidate()
        }

        playerView.requestLayout()
        return spec
    }

    private fun ensureMatchParentFrame(contentFrame: AspectRatioFrameLayout, resizeMode: Int) {
        val currentLp = contentFrame.layoutParams as? FrameLayout.LayoutParams
        val needsUpdate = currentLp == null ||
            currentLp.width != ViewGroup.LayoutParams.MATCH_PARENT ||
            currentLp.height != ViewGroup.LayoutParams.MATCH_PARENT ||
            currentLp.gravity != Gravity.CENTER
        if (needsUpdate) {
            contentFrame.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        if (contentFrame.resizeMode != resizeMode) {
            contentFrame.resizeMode = resizeMode
        }
        contentFrame.requestLayout()
    }
}
