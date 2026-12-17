package com.example.ui.player

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.example.R
import com.example.model.AspectRatioMode
import com.example.model.StreamFormat
import com.example.model.SubtitleAppearance
import com.example.model.UpNextCountdownState
import com.example.player.AutoSyncAlertPolicy
import com.example.player.AutoSyncSnapshot
import com.example.player.PlayerNetworkStats
import com.example.player.PlayerPlaybackState
import com.example.player.SubtitlePlacementEngine
import com.example.player.VideoDecoderMode
import com.example.player.VideoResizeEngine
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianOutline
import com.example.viewmodel.ActiveMediaSession
import com.example.viewmodel.ChannelZapBannerState
import com.example.viewmodel.SecondarySubtitleUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Isolated transient HUD & recovery overlays for [PlayerScreen]:
 * Stats for Nerds, Buffering indicator, Side Seek HUDs, Zoom/Aspect/Volume/Brightness/2x pills,
 * Dual Subtitle overlay, EPG Zap banner, Up-Next countdown, Auto-Sync drift pill, Error card,
 * and SnackbarHost.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun BoxScope.PlayerHudOverlays(
    player: Player,
    session: ActiveMediaSession?,
    playbackState: PlayerPlaybackState,
    networkStatsFlow: StateFlow<PlayerNetworkStats>,
    autoSyncStateFlow: StateFlow<AutoSyncSnapshot>,
    autoSyncEnabled: Boolean,
    statsForNerdsEnabled: Boolean,
    controlsVisible: Boolean,
    isLocked: Boolean,
    isTv: Boolean,
    isInPipMode: Boolean,
    showBrightnessPanel: Boolean,
    showSubtitlePositionPanel: Boolean,
    showTracksSheet: Boolean,
    showSubtitleSheet: Boolean,
    safeInsets: WindowInsets,
    tvOverscanHorizontal: Dp,
    tvOverscanVertical: Dp,
    seekAccumulation: SeekAccumulationState,
    isZoomHudVisible: Boolean,
    zoomScale: Float,
    isAspectHudVisible: Boolean,
    aspectRatioMode: AspectRatioMode,
    videoContainerSize: IntSize,
    isVolumeHudVisible: Boolean,
    isBrightnessHudVisible: Boolean,
    brightnessPercent: Int,
    secondarySubtitleState: SecondarySubtitleUiState,
    effectiveSubtitleAppearance: SubtitleAppearance,
    channelZapBanner: ChannelZapBannerState?,
    upNextCountdown: UpNextCountdownState?,
    snackbarHostState: SnackbarHostState,
    onToggleStatsForNerds: () -> Unit,
    onUnfreezeVideo: () -> Unit,
    onPlayUpNextNow: () -> Unit,
    onDismissUpNext: () -> Unit,
    onRetryFormat: (StreamFormat) -> Unit,
    onPlayOfflineDemo: () -> Unit,
    onOpenYouTube: () -> Unit,
    onRetryWithDecoderMode: (VideoDecoderMode) -> Unit,
    onSkipBadSegment: () -> Unit,
    onHandleExit: () -> Unit,
    onOpenTracksSheet: () -> Unit,
    onToggleAutoSyncEnabled: (Boolean) -> Unit,
    onInteraction: () -> Unit
) {
    // YouTube-style "Stats for Nerds" Floating Network & Buffer Overlay
    if (statsForNerdsEnabled && !isInPipMode && playbackState.errorMessage == null) {
        PlayerStatsOverlay(
            statsFlow = networkStatsFlow,
            isTv = isTv,
            showCloseButton = controlsVisible && !isLocked,
            onClose = onToggleStatsForNerds,
            onUnfreezeVideo = {
                onUnfreezeVideo()
                onInteraction()
            },
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                .padding(
                    start = tvOverscanHorizontal,
                    end = tvOverscanHorizontal,
                    top = if (controlsVisible && !isLocked) {
                        if (isTv) 64.dp else 108.dp
                    } else {
                        tvOverscanVertical
                    }
                )
        )
    }

    // Standalone Buffering Indicator
    if (playbackState.isBuffering && playbackState.errorMessage == null && (!controlsVisible || isLocked || isInPipMode)) {
        CircularProgressIndicator(
            modifier = Modifier
                .align(Alignment.Center)
                .size(if (isInPipMode) 32.dp else 52.dp),
            color = Color.White,
            trackColor = Color.White.copy(alpha = 0.20f),
            strokeWidth = 3.5.dp
        )
    }

    // Side-Anchored Cumulative Seek Feedback HUDs
    if (!isInPipMode) {
        NetflixSideSeekHud(
            seekState = seekAccumulation,
            isForward = false,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .windowInsetsPadding(safeInsets)
                .padding(start = if (isTv) 84.dp else 32.dp)
        )
        NetflixSideSeekHud(
            seekState = seekAccumulation,
            isForward = true,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .windowInsetsPadding(safeInsets)
                .padding(end = if (isTv) 84.dp else 32.dp)
        )
    }

    // Pinch-to-Zoom Feedback Badge
    AnimatedVisibility(
        visible = isZoomHudVisible && !isInPipMode,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.Center)
    ) {
        ZoomHudBadge(zoomScale = zoomScale)
    }

    // Aspect Ratio / Cinema Zoom Feedback Badge (TV & Mobile)
    AnimatedVisibility(
        visible = isAspectHudVisible && !isZoomHudVisible && !isInPipMode,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.Center)
    ) {
        val videoSize = runCatching { player.videoSize }.getOrNull()
        val hudSubtitle = VideoResizeEngine.buildHudFeedbackSubtitle(
            mode = aspectRatioMode,
            videoWidth = videoSize?.width ?: 0,
            videoHeight = videoSize?.height ?: 0,
            containerWidth = videoContainerSize.width,
            containerHeight = videoContainerSize.height
        )
        AspectRatioHudBadge(
            modeLabel = aspectRatioMode.label,
            subtitle = hudSubtitle
        )
    }

    // Vertical 0-200% Sound Booster HUD
    AnimatedVisibility(
        visible = isVolumeHudVisible && !isInPipMode,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.CenterStart)
            .windowInsetsPadding(safeInsets)
            .padding(start = tvOverscanHorizontal)
    ) {
        VerticalVolumeBoostHud(volumePercent = playbackState.volumePercent)
    }

    // Vertical Brightness Swipe HUD
    AnimatedVisibility(
        visible = isBrightnessHudVisible && !showBrightnessPanel && !isInPipMode,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .windowInsetsPadding(safeInsets)
            .padding(end = tvOverscanHorizontal)
    ) {
        BrightnessHudOverlay(
            brightnessPercent = brightnessPercent,
            maxPercent = if (isTv) {
                PlayerGestureMath.TV_MAX_BRIGHTNESS_PERCENT
            } else {
                PlayerGestureMath.MAX_BRIGHTNESS_PERCENT
            }
        )
    }

    // Hold-to-2x Fast Forward Pill
    AnimatedVisibility(
        visible = playbackState.temporarySpeedActive && !isInPipMode,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
            .padding(top = 18.dp)
    ) {
        Hold2xSpeedPill()
    }

    // Dual Subtitles Synchronized Secondary Overlay
    val secondaryCue = secondarySubtitleState.currentText
    if (!secondaryCue.isNullOrBlank() && !isInPipMode) {
        val dockSecondaryBottom = SubtitlePlacementEngine.shouldDockSecondaryAtBottom(effectiveSubtitleAppearance)
        val secondaryModifier = if (dockSecondaryBottom) {
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout))
                .padding(bottom = if (controlsVisible && !isLocked && !showSubtitlePositionPanel) 108.dp else 22.dp)
        } else {
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                .padding(
                    top = if (controlsVisible && !isLocked && !showSubtitlePositionPanel) {
                        if (isTv) 66.dp else 108.dp
                    } else {
                        18.dp
                    }
                )
        }
        DualSubtitleOverlay(
            text = secondaryCue,
            textOpacityPercent = effectiveSubtitleAppearance.textOpacityPercent,
            bgOpacityPercent = effectiveSubtitleAppearance.bgOpacityPercent,
            modifier = secondaryModifier
        )
    }

    // EPG Channel Zap Banner
    if (channelZapBanner != null && !isInPipMode) {
        ChannelZapEpgBanner(
            banner = channelZapBanner,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                .padding(end = tvOverscanHorizontal, top = if (isTv) 66.dp else 108.dp)
        )
    }

    // Up-Next Episode 10s Countdown Card
    if (upNextCountdown != null && !isInPipMode && playbackState.errorMessage == null) {
        UpNextCountdownCard(
            state = upNextCountdown,
            onPlayNow = onPlayUpNextNow,
            onCancel = onDismissUpNext,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(safeInsets)
                .padding(
                    end = tvOverscanHorizontal,
                    bottom = if (controlsVisible && !isLocked) 118.dp else 28.dp
                )
        )
    }

    // Error Recovery Overlay
    if (playbackState.errorMessage != null) {
        val remoteSample = session?.isLocalFile == false &&
            com.example.model.SampleStreamsCatalog.items.any { it.url == session.sourceUri }
        PlayerErrorCard(
            message = playbackState.errorMessage,
            currentFormat = session?.format ?: StreamFormat.AUTO,
            isDecoderError = playbackState.isDecoderError,
            effectiveDecoderMode = playbackState.effectiveDecoderMode,
            onRetry = { onRetryFormat(session?.format ?: StreamFormat.AUTO) },
            onSwitchDecoderMode = { mode ->
                onRetryWithDecoderMode(mode)
                onInteraction()
            },
            onSkipBadSegment = {
                onSkipBadSegment()
                onInteraction()
            },
            onForceHls = { onRetryFormat(StreamFormat.HLS) },
            alternativeAction = when {
                session?.isYouTube == true -> "Open in YouTube" to onOpenYouTube
                remoteSample -> "Play offline demo" to onPlayOfflineDemo
                else -> null
            },
            onBack = onHandleExit,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp)
        )
    }

    // Non-blocking Auto-Sync Drift Suggestion Chip
    val liveAutoSync by autoSyncStateFlow.collectAsStateWithLifecycle()
    var dismissedAutoSyncKeys by remember(session?.sourceUri) { mutableStateOf<Set<String>>(emptySet()) }
    val syncAlertKey = remember(
        autoSyncEnabled,
        liveAutoSync.status,
        liveAutoSync.speechSubtitleResult?.isReliable,
        liveAutoSync.speechSubtitleResult?.detectedLagMs,
        liveAutoSync.speechSubtitleResult?.confidencePercent,
        liveAutoSync.speechSubtitleResult?.correlationR,
        liveAutoSync.speechSubtitleResult?.cueCount,
        liveAutoSync.mkvAudit.hasSyncWarning,
        liveAutoSync.mkvAudit.fpsDriftKind,
        liveAutoSync.mkvAudit.maxAudioVideoDurationDeltaMs
    ) {
        AutoSyncAlertPolicy.computeBannerKey(
            snapshot = liveAutoSync,
            autoSyncEnabled = autoSyncEnabled
        )
    }
    val showSyncAlertBanner = autoSyncEnabled &&
        syncAlertKey != null &&
        syncAlertKey !in dismissedAutoSyncKeys &&
        !isInPipMode &&
        !showTracksSheet &&
        !showSubtitleSheet &&
        !showSubtitlePositionPanel &&
        playbackState.errorMessage == null
    LaunchedEffect(syncAlertKey, autoSyncEnabled) {
        if (autoSyncEnabled && syncAlertKey != null && syncAlertKey !in dismissedAutoSyncKeys) {
            delay(AutoSyncAlertPolicy.AUTO_DISMISS_MS)
            dismissedAutoSyncKeys = dismissedAutoSyncKeys + syncAlertKey
        }
    }
    AnimatedVisibility(
        visible = showSyncAlertBanner,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
            .padding(horizontal = tvOverscanHorizontal, vertical = tvOverscanVertical + 46.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xE6141418),
            border = BorderStroke(1.dp, CinemaAmber.copy(alpha = 0.72f)),
            modifier = Modifier.testTag("player_auto_sync_alert_pill")
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = liveAutoSync.headline,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 200.dp)
                )
                Surface(
                    onClick = {
                        if (syncAlertKey != null) {
                            dismissedAutoSyncKeys = dismissedAutoSyncKeys + syncAlertKey
                        }
                        onOpenTracksSheet()
                        onInteraction()
                    },
                    shape = RoundedCornerShape(6.dp),
                    color = CinemaAmber,
                    modifier = Modifier
                        .tvFocusHighlight(shape = RoundedCornerShape(6.dp))
                        .testTag("player_auto_sync_fix_button")
                ) {
                    Text(
                        text = "Fix Sync",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF0A0A0D),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
                Surface(
                    onClick = {
                        if (syncAlertKey != null) {
                            dismissedAutoSyncKeys = dismissedAutoSyncKeys + syncAlertKey
                        }
                        onToggleAutoSyncEnabled(false)
                        onInteraction()
                    },
                    shape = RoundedCornerShape(6.dp),
                    color = Color.White.copy(alpha = 0.12f),
                    border = BorderStroke(0.75.dp, ObsidianOutline),
                    modifier = Modifier
                        .tvFocusHighlight(shape = RoundedCornerShape(6.dp))
                        .testTag("player_auto_sync_turn_off_button")
                ) {
                    Text(
                        text = stringResource(R.string.auto_sync_turn_off),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
                    )
                }
                IconButton(
                    onClick = {
                        if (syncAlertKey != null) {
                            dismissedAutoSyncKeys = dismissedAutoSyncKeys + syncAlertKey
                        }
                        onInteraction()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(36.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(18.dp))
                        .testTag("player_auto_sync_dismiss_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_dismiss_auto_sync_alert),
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }

    // Player Snackbar Host
    if (!isInPipMode) {
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 72.dp)
        )
    }
}
