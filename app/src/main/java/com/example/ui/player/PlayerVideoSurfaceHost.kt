package com.example.ui.player

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.view.LayoutInflater
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.example.R
import com.example.model.AspectRatioMode
import com.example.model.SubtitleAppearance
import com.example.player.AudioBoostMath
import com.example.player.SubtitlePlacementEngine
import com.example.player.VideoResizeEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal data class AppliedPlayerViewConfig(
    val aspectRatioMode: AspectRatioMode,
    val zoomScale: Float,
    val isInPipMode: Boolean,
    val subtitleAppearance: SubtitleAppearance,
    val isTv: Boolean,
    val videoWidth: Int,
    val videoHeight: Int
)

/**
 * Isolated video-surface, subtitle-view, TV brightness overlay, and touch-gesture host.
 * Kept in its own composable function so high-frequency OSD/sheet recompositions never bloat
 * ART compilation of [PlayerScreen] or churn the underlying `PlayerView` BufferQueue.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun PlayerVideoSurfaceHost(
    player: Player,
    activePlayerViewHolder: Array<PlayerView?>,
    surfaceResetToken: Int,
    useTextureView: Boolean,
    aspectRatioMode: AspectRatioMode,
    zoomScale: Float,
    isInPipMode: Boolean,
    isTv: Boolean,
    isLocked: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    subtitlesDisabled: Boolean,
    liveRawCues: List<Cue>,
    effectiveSubtitleAppearance: SubtitleAppearance,
    showSubtitlePositionPanel: Boolean,
    safeInsets: WindowInsets,
    brightnessPercent: Int,
    activity: Activity?,
    coroutineScope: CoroutineScope,
    currentVolumeState: State<Int>,
    latestOnSetVolumePercent: State<(Int) -> Unit>,
    latestSeekIntervalSec: State<Int>,
    latestOnTempFf: State<(Boolean) -> Unit>,
    onContainerSizeChanged: (IntSize) -> Unit,
    onUpdateZoomScale: (Float) -> Unit,
    onTapToggleControls: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onTriggerSeekFeedback: (Int) -> Unit,
    onTogglePlayPause: () -> Unit,
    onUpdateBrightnessPercent: (Int) -> Unit,
    onVolumeHudPulse: () -> Unit,
    onInteraction: () -> Unit
) {
    // Video Surface via Media3 PlayerView:
    // • On Android TV & API <= 29, stationary SurfaceView policy keeps (surfaceResetToken, useTextureView)
    //   completely constant during playback, eliminating live 0x402933 -> 0x402b00 Gralloc usage crashes.
    key(surfaceResetToken, useTextureView) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged(onContainerSizeChanged)
                .testTag("exoplayer_surface"),
            factory = { ctx ->
                activePlayerViewHolder[0]?.let { previousPv ->
                    if (previousPv.player === player) {
                        previousPv.player = null
                    }
                }
                val pv = if (useTextureView) {
                    LayoutInflater.from(ctx).inflate(R.layout.player_view_texture, null) as PlayerView
                } else {
                    PlayerView(ctx)
                }
                pv.apply {
                    this.player = player
                    useController = false
                    keepScreenOn = true
                    isFocusable = false
                    clipChildren = true
                    clipToPadding = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setShutterBackgroundColor(AndroidColor.BLACK)
                    subtitleView?.visibility = View.GONE
                    activePlayerViewHolder[0] = this
                    val reapplyTransform: (PlayerView) -> Unit = { targetPv ->
                        targetPv.post {
                            val cfg = targetPv.tag as? AppliedPlayerViewConfig ?: return@post
                            VideoResizeEngine.applyToPlayerView(
                                playerView = targetPv,
                                player = targetPv.player,
                                mode = cfg.aspectRatioMode,
                                pinchZoomScale = cfg.zoomScale,
                                isInPipMode = cfg.isInPipMode,
                                videoWidthHint = cfg.videoWidth,
                                videoHeightHint = cfg.videoHeight
                            )
                        }
                    }
                    addOnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                        val newW = right - left
                        val newH = bottom - top
                        val oldW = oldRight - oldLeft
                        val oldH = oldBottom - oldTop
                        if ((newW != oldW || newH != oldH) && newW > 0 && newH > 0) {
                            (view as? PlayerView)?.let(reapplyTransform)
                        }
                    }
                    (videoSurfaceView as? TextureView)?.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                        val newW = right - left
                        val newH = bottom - top
                        val oldW = oldRight - oldLeft
                        val oldH = oldBottom - oldTop
                        if ((newW != oldW || newH != oldH) && newW > 0 && newH > 0) {
                            reapplyTransform(this)
                        }
                    }
                }
            },
            update = { playerView ->
                activePlayerViewHolder[0] = playerView
                if (playerView.player !== player) {
                    playerView.player = player
                }
                if (playerView.subtitleView?.visibility != View.GONE) {
                    playerView.subtitleView?.visibility = View.GONE
                }
                val previousConfig = playerView.tag as? AppliedPlayerViewConfig
                val desiredConfig = AppliedPlayerViewConfig(
                    aspectRatioMode = aspectRatioMode,
                    zoomScale = zoomScale,
                    isInPipMode = isInPipMode,
                    subtitleAppearance = effectiveSubtitleAppearance,
                    isTv = isTv,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight
                )
                if (previousConfig != desiredConfig) {
                    playerView.tag = desiredConfig
                    VideoResizeEngine.applyToPlayerView(
                        playerView = playerView,
                        player = player,
                        mode = aspectRatioMode,
                        pinchZoomScale = zoomScale,
                        isInPipMode = isInPipMode,
                        videoWidthHint = videoWidth,
                        videoHeightHint = videoHeight
                    )
                }
            },
            onRelease = { playerView ->
                if (playerView.player === player) {
                    playerView.player = null
                }
                if (activePlayerViewHolder[0] === playerView) {
                    activePlayerViewHolder[0] = null
                }
            }
        )
    }

    // Dedicated Native Media3 SubtitleView driven by SubtitlePlacementEngine
    if (!isInPipMode) {
        val previewTextForLiveBar = if (showSubtitlePositionPanel) {
            SubtitlePlacementEngine.DEFAULT_LIVE_PREVIEW_TEXT
        } else {
            null
        }
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(safeInsets)
                .padding(
                    horizontal = if (isTv) 18.dp else 4.dp,
                    vertical = if (isTv) 14.dp else 4.dp
                )
                .testTag("custom_subtitle_view"),
            factory = { ctx ->
                SubtitleView(ctx).apply {
                    isFocusable = false
                    isClickable = false
                }
            },
            update = { subView ->
                SubtitlePlacementEngine.applyToSubtitleView(
                    subtitleView = subView,
                    rawCues = if (subtitlesDisabled) emptyList() else liveRawCues,
                    appearance = effectiveSubtitleAppearance,
                    isTv = isTv,
                    previewTextWhenEmpty = previewTextForLiveBar
                )
            }
        )
    }

    // Android TV Live Video Brightness Filter
    if (isTv && !isInPipMode) {
        val dimAlpha = PlayerGestureMath.computeTvDimOverlayAlpha(brightnessPercent)
        val boostAlpha = PlayerGestureMath.computeTvBoostOverlayAlpha(brightnessPercent)
        if (dimAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha))
                    .testTag("tv_brightness_dim_overlay")
            )
        } else if (boostAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = boostAlpha))
                    .testTag("tv_brightness_boost_overlay")
            )
        }
    }

    // Touch Tap, Double-Tap Seek, Left Brightness Swipe, Right 0-200% Sound Swipe & 2-Finger Pinch Zoom
    if (!isInPipMode) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLocked, isTv, isInPipMode) {
                    if (isLocked || isTv || isInPipMode) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                val zoomChange = event.calculateZoom()
                                if (zoomChange != 1f) {
                                    onUpdateZoomScale(zoomChange)
                                    event.changes.forEach { change ->
                                        if (change.positionChanged()) change.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(isLocked, isTv) {
                    detectTapGestures(
                        onTap = { onTapToggleControls() },
                        onDoubleTap = { offset ->
                            if (isLocked) return@detectTapGestures
                            val sec = latestSeekIntervalSec.value
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            when {
                                offset.x < width * 0.35f -> {
                                    onSeekBy(-sec * 1_000L)
                                    onTriggerSeekFeedback(-sec)
                                    onInteraction()
                                }
                                offset.x > width * 0.65f -> {
                                    onSeekBy(sec * 1_000L)
                                    onTriggerSeekFeedback(sec)
                                    onInteraction()
                                }
                                else -> {
                                    onTogglePlayPause()
                                    onInteraction()
                                }
                            }
                        },
                        onPress = {
                            if (isLocked || isTv) {
                                tryAwaitRelease()
                                return@detectTapGestures
                            }
                            var activated2x = false
                            val holdJob = coroutineScope.launch {
                                delay(450L)
                                activated2x = true
                                latestOnTempFf.value(true)
                            }
                            try {
                                tryAwaitRelease()
                            } finally {
                                holdJob.cancel()
                                if (activated2x) {
                                    latestOnTempFf.value(false)
                                }
                            }
                        }
                    )
                }
                .pointerInput(isLocked, isTv) {
                    var dragZone = 0 // -1 = left brightness, +1 = right volume
                    var dragVolumeFloat = 100f
                    var dragBrightnessFloat = 50f
                    detectVerticalDragGestures(
                        onDragStart = { startOffset ->
                            if (isLocked || isTv) {
                                dragZone = 0
                            } else if (startOffset.x < size.width * 0.50f) {
                                dragZone = -1
                                dragBrightnessFloat = brightnessPercent.toFloat()
                            } else {
                                dragZone = 1
                                dragVolumeFloat = currentVolumeState.value.toFloat()
                            }
                        },
                        onVerticalDrag = { change, dragAmount ->
                            if (dragZone == 0) return@detectVerticalDragGestures
                            change.consume()
                            val travelPx = (size.height * 0.55f).coerceAtLeast(180f)
                            if (dragZone == -1) {
                                val delta = (-dragAmount / travelPx) *
                                    (PlayerGestureMath.MAX_BRIGHTNESS_PERCENT - PlayerGestureMath.MIN_BRIGHTNESS_PERCENT).toFloat()
                                dragBrightnessFloat = (dragBrightnessFloat + delta).coerceIn(
                                    PlayerGestureMath.MIN_BRIGHTNESS_PERCENT.toFloat(),
                                    PlayerGestureMath.MAX_BRIGHTNESS_PERCENT.toFloat()
                                )
                                val updatedPct = PlayerGestureMath.clampBrightnessPercent(dragBrightnessFloat.roundToInt())
                                onUpdateBrightnessPercent(updatedPct)
                                PlayerGestureMath.applyWindowBrightnessPercent(activity, updatedPct)
                                onInteraction()
                            } else if (dragZone == 1) {
                                val delta = (-dragAmount / travelPx) * AudioBoostMath.MAX_PERCENT.toFloat()
                                dragVolumeFloat = (dragVolumeFloat + delta)
                                    .coerceIn(
                                        AudioBoostMath.MIN_PERCENT.toFloat(),
                                        AudioBoostMath.MAX_PERCENT.toFloat()
                                    )
                                latestOnSetVolumePercent.value(dragVolumeFloat.roundToInt())
                                onVolumeHudPulse()
                                onInteraction()
                            }
                        }
                    )
                }
        )
    }
}
