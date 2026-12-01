package com.example.player

import android.view.Gravity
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
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure layout specification describing how Media3's `exo_content_frame` (`AspectRatioFrameLayout`)
 * and `ExoPlayer.videoScalingMode` should be configured for any screen shape (16:9 Android TV,
 * 20:9 phones, tablets, multi-window, and Picture-in-Picture).
 *
 * Resizing ONLY `exo_content_frame` (rather than scaling the parent `PlayerView`) guarantees:
 * 1. Real hardware `SurfaceView` resizing/cropping on Android 7–14 TV boxes (where Compose
 *    `Modifier.graphicsLayer` scaling does not reliably transform `SurfaceView` HWC layers).
 * 2. `exo_subtitles` (`SubtitleView`, a sibling of `exo_content_frame` inside `PlayerView`) stays
 *    anchored at exact `MATCH_PARENT` inside the TV overscan-safe area even in Cinema 1.33× or
 *    2.5× pinch zoom.
 */
data class VideoSurfaceLayoutSpec(
    val resizeMode: Int,
    val videoScalingMode: Int,
    val targetWidthPx: Int,
    val targetHeightPx: Int,
    val useMatchParent: Boolean,
    val effectiveZoomScale: Float
)

@OptIn(UnstableApi::class)
object VideoResizeEngine {
    const val MIN_ZOOM_SCALE = 1.0f
    const val MAX_ZOOM_SCALE = 2.5f
    private const val RATIO_16_9 = 16f / 9f
    private const val RATIO_4_3 = 4f / 3f
    private const val SAME_ASPECT_TOLERANCE = 0.03f

    /**
     * Computes exact pixel bounds, Media3 `resizeMode`, and `ExoPlayer.videoScalingMode` for the
     * video surface container (`exo_content_frame`).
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
     * Applies [mode], [pinchZoomScale], and [isInPipMode] directly to [playerView]'s
     * `exo_content_frame` (`AspectRatioFrameLayout`) and `ExoPlayer.videoScalingMode`, leaving
     * `exo_subtitles` at full `MATCH_PARENT` so captions remain completely unclipped.
     */
    fun applyToPlayerView(
        playerView: PlayerView,
        player: Player?,
        mode: AspectRatioMode,
        pinchZoomScale: Float = 1.0f,
        isInPipMode: Boolean = false
    ): VideoSurfaceLayoutSpec {
        val containerWidth = playerView.width.takeIf { it > 0 } ?: playerView.measuredWidth
        val containerHeight = playerView.height.takeIf { it > 0 } ?: playerView.measuredHeight

        val spec = computeSurfaceLayoutSpec(
            mode = mode,
            containerWidthPx = containerWidth,
            containerHeightPx = containerHeight,
            pinchZoomScale = pinchZoomScale,
            isInPipMode = isInPipMode
        )

        playerView.clipChildren = true
        playerView.clipToPadding = true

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

        val contentFrame = playerView.findViewById<AspectRatioFrameLayout>(
            androidx.media3.ui.R.id.exo_content_frame
        )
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
}
