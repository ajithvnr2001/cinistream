package com.example.ui.player

import android.app.Activity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.example.data.OfflineDownloadEntity
import com.example.model.AbLoopState
import com.example.model.AspectRatioMode
import com.example.model.ChapterMarker
import com.example.model.CollectionMovie
import com.example.model.EpisodeSortOrder
import com.example.model.JsonPlaylistItem
import com.example.model.M3uEntry
import com.example.model.SeriesEpisode
import com.example.model.SleepTimerMode
import com.example.model.SleepTimerUiState
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleColorPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.model.SubtitleTextSize
import com.example.model.TrackOption
import com.example.player.AutoSyncSnapshot
import com.example.player.HdrToneMappingMode
import com.example.player.MediaEdgeCache
import com.example.player.NetworkTransportMode
import com.example.player.PlayerNetworkStats
import com.example.player.PlayerPlaybackState
import com.example.player.SubtitlePlacementEngine
import com.example.player.VideoDecoderMode
import com.example.player.VideoResizeEngine
import com.example.player.VideoSurfaceBackend
import com.example.viewmodel.ActiveMediaSession
import com.example.viewmodel.EpgUiState
import com.example.viewmodel.LoadedJsonPlaylist
import com.example.viewmodel.SecondarySubtitleUiState
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Floating non-dimming TV panels (Brightness, Resize & Zoom, Live Subtitle Placement) and mobile
 * direct-drag subtitle canvas. Kept in a dedicated composable for ART bytecode modularity.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun BoxScope.PlayerFloatingPanelsHost(
    player: Player,
    playbackState: PlayerPlaybackState,
    isTv: Boolean,
    isInPipMode: Boolean,
    tvOverscanHorizontal: Dp,
    tvOverscanVertical: Dp,
    showBrightnessPanel: Boolean,
    showResizePanel: Boolean,
    showSubtitlePositionPanel: Boolean,
    brightnessPercent: Int,
    activity: Activity?,
    aspectRatioMode: AspectRatioMode,
    zoomScale: Float,
    surfaceBackend: VideoSurfaceBackend,
    effectiveSubtitleAppearance: SubtitleAppearance,
    dragPreviewXY: Pair<Int, Int>?,
    onSetBrightnessPercent: (Int) -> Unit,
    onDismissBrightnessPanel: () -> Unit,
    onSelectAspectRatioMode: (AspectRatioMode) -> Unit,
    onSetZoomScale: (Float) -> Unit,
    onResetResize: () -> Unit,
    onDismissResizePanel: () -> Unit,
    onUpdateDragPreviewXY: (Pair<Int, Int>?) -> Unit,
    onUpdateSubtitlePositionPreset: (SubtitlePositionPreset) -> Unit,
    onUpdateSubtitlePositionXY: (Int, Int) -> Unit,
    onUpdateSubtitleHorizontalAlign: (SubtitleHorizontalAlign) -> Unit,
    onUpdateSubtitleTextOpacity: (Int) -> Unit,
    onUpdateSubtitleBgOpacity: (Int) -> Unit,
    onResetSubtitlePlacementAndOpacity: () -> Unit,
    onDismissSubtitlePositionPanel: () -> Unit,
    onInteraction: () -> Unit
) {
    // Android TV Inline Non-Dimming Brightness Control Popover
    AnimatedVisibility(
        visible = isTv && showBrightnessPanel && !showResizePanel && !isInPipMode && playbackState.errorMessage == null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
            .padding(top = 74.dp, end = tvOverscanHorizontal)
    ) {
        TvBrightnessControlPanel(
            brightnessPercent = brightnessPercent,
            onSetBrightnessPercent = { targetPct ->
                val clamped = PlayerGestureMath.clampTvBrightnessPercent(targetPct)
                onSetBrightnessPercent(clamped)
                PlayerGestureMath.applyTvBrightnessPercent(activity, clamped)
                onInteraction()
            },
            onDismiss = onDismissBrightnessPanel
        )
    }

    // Android TV Non-Dimming Floating Resize & Zoom Bar
    AnimatedVisibility(
        visible = isTv && showResizePanel && !isInPipMode && playbackState.errorMessage == null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout))
            .padding(horizontal = tvOverscanHorizontal, vertical = tvOverscanVertical)
    ) {
        val liveSize = runCatching { player.videoSize }.getOrNull()
        val badgeVideoW = liveSize?.width?.takeIf { it > 0 } ?: playbackState.videoWidth
        val badgeVideoH = liveSize?.height?.takeIf { it > 0 } ?: playbackState.videoHeight
        val badgePar = if (liveSize != null && liveSize.width > 0) liveSize.pixelWidthHeightRatio else 1.0f
        val badgeRot = if (liveSize != null && liveSize.width > 0) liveSize.unappliedRotationDegrees else 0
        val metadataBadge = VideoResizeEngine.formatAspectMetadataBadge(
            videoWidthPx = badgeVideoW,
            videoHeightPx = badgeVideoH,
            pixelWidthHeightRatio = badgePar,
            unappliedRotationDegrees = badgeRot,
            backend = surfaceBackend
        )
        TvResizeControlPanel(
            aspectRatioMode = aspectRatioMode,
            zoomScale = zoomScale,
            surfaceBackend = surfaceBackend,
            metadataBadge = metadataBadge,
            onSelectMode = { selectedMode ->
                onSetZoomScale(PlayerGestureMath.MIN_ZOOM_SCALE)
                onSelectAspectRatioMode(selectedMode)
                onInteraction()
            },
            onSetZoomScale = { targetScale ->
                onSetZoomScale(
                    targetScale.coerceIn(
                        VideoResizeEngine.MIN_ZOOM_SCALE,
                        VideoResizeEngine.TV_MAX_ZOOM_SCALE
                    )
                )
                onInteraction()
            },
            onReset = {
                onResetResize()
                onInteraction()
            },
            onDismiss = onDismissResizePanel
        )
    }

    // Touch Direct-Drag Canvas while Live Subtitle Position Bar is open on phones/tablets
    if (!isTv && showSubtitlePositionPanel && !isInPipMode && playbackState.errorMessage == null) {
        val latestAppearance = rememberUpdatedState(effectiveSubtitleAppearance)
        val latestCommitXY = rememberUpdatedState(onUpdateSubtitlePositionXY)
        val latestDragPreview = rememberUpdatedState(dragPreviewXY)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    var currentXFloat = 50f
                    var currentYFloat = 90f
                    detectDragGestures(
                        onDragStart = {
                            currentXFloat = latestAppearance.value.xPercent.toFloat()
                            currentYFloat = latestAppearance.value.yPercent.toFloat()
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            currentXFloat = (currentXFloat + (dragAmount.x / w) * 100f).coerceIn(
                                SubtitleAppearance.MIN_X_PERCENT.toFloat(),
                                SubtitleAppearance.MAX_X_PERCENT.toFloat()
                            )
                            currentYFloat = (currentYFloat + (dragAmount.y / h) * 100f).coerceIn(
                                SubtitleAppearance.MIN_Y_PERCENT.toFloat(),
                                SubtitleAppearance.MAX_Y_PERCENT.toFloat()
                            )
                            onUpdateDragPreviewXY(currentXFloat.roundToInt() to currentYFloat.roundToInt())
                            onInteraction()
                        },
                        onDragEnd = {
                            val finalXY = latestDragPreview.value
                            onUpdateDragPreviewXY(null)
                            if (finalXY != null) {
                                latestCommitXY.value(finalXY.first, finalXY.second)
                            }
                        },
                        onDragCancel = {
                            val finalXY = latestDragPreview.value
                            onUpdateDragPreviewXY(null)
                            if (finalXY != null) {
                                latestCommitXY.value(finalXY.first, finalXY.second)
                            }
                        }
                    )
                }
                .testTag("subtitle_live_drag_canvas")
        )
    }

    // Non-Dimming Floating Subtitle Placement & Opacity Bar
    val dockSubBarAtTop = SubtitlePlacementEngine.shouldDockBarAtTop(effectiveSubtitleAppearance)
    AnimatedVisibility(
        visible = showSubtitlePositionPanel && !isInPipMode && playbackState.errorMessage == null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(if (dockSubBarAtTop) Alignment.TopCenter else Alignment.BottomCenter)
            .windowInsetsPadding(
                if (dockSubBarAtTop) {
                    WindowInsets.statusBars.union(WindowInsets.displayCutout)
                } else {
                    WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                }
            )
            .padding(horizontal = tvOverscanHorizontal, vertical = tvOverscanVertical)
    ) {
        SubtitlePositionPanel(
            appearance = effectiveSubtitleAppearance,
            isTv = isTv,
            onSelectPreset = { preset ->
                onUpdateDragPreviewXY(null)
                onUpdateSubtitlePositionPreset(preset)
                onInteraction()
            },
            onUpdateXY = { xPct, yPct ->
                onUpdateDragPreviewXY(null)
                onUpdateSubtitlePositionXY(xPct, yPct)
                onInteraction()
            },
            onSelectAlign = { align ->
                onUpdateSubtitleHorizontalAlign(align)
                onInteraction()
            },
            onUpdateTextOpacity = { pct ->
                onUpdateSubtitleTextOpacity(pct)
                onInteraction()
            },
            onUpdateBgOpacity = { pct ->
                onUpdateSubtitleBgOpacity(pct)
                onInteraction()
            },
            onReset = {
                onUpdateDragPreviewXY(null)
                onResetSubtitlePlacementAndOpacity()
                onInteraction()
            },
            onDismiss = onDismissSubtitlePositionPanel
        )
    }
}

/**
 * Isolated host for all modal player sheets & dialogs so opening/closing sheets does not inflate
 * the bytecode size of [PlayerScreen].
 */
@OptIn(UnstableApi::class)
@Composable
internal fun PlayerModalSheetsHost(
    session: ActiveMediaSession?,
    playbackState: PlayerPlaybackState,
    networkStatsFlow: StateFlow<PlayerNetworkStats>,
    autoSyncStateFlow: StateFlow<AutoSyncSnapshot>,
    autoSyncEnabled: Boolean,
    statsForNerdsEnabled: Boolean,
    subtitleAppearance: SubtitleAppearance,
    secondarySubtitleState: SecondarySubtitleUiState,
    isTv: Boolean,
    backgroundAudioEnabled: Boolean,
    nightModeAudioEnabled: Boolean,
    isLoadingExternalAudio: Boolean,
    externalAudioError: String?,
    diskCacheUsedBytes: Long,
    diskCacheMaxBytes: Long,
    networkPrivacyBadge: String,
    isPrivacyActive: Boolean,
    sleepTimerState: SleepTimerUiState,
    seekIntervalSeconds: Int,
    preferredAudioLanguage: String,
    preferredSubtitleLanguage: String,
    abLoopState: AbLoopState,
    chapters: List<ChapterMarker>,
    activeDownload: OfflineDownloadEntity?,
    activeDownloadSpeedBps: Long,
    m3uEntries: List<M3uEntry>,
    activeM3uEntryId: String?,
    epgState: EpgUiState,
    favoriteMediaKeys: Set<String>,
    jsonPlaylistLabel: String?,
    catalogBrowser: CatalogBrowserState,
    jsonPlaylistItems: List<JsonPlaylistItem>,
    jsonPlaylists: List<LoadedJsonPlaylist>,
    selectedJsonPlaylistId: String?,
    activeJsonItemId: String?,
    isEnrichingImdb: Boolean,
    canRefreshJson: Boolean,
    activeSeries: JsonPlaylistItem?,
    activeEpisodeId: String?,
    episodeProgressMap: Map<String, Float>,
    showSubtitleSheet: Boolean,
    showAudioQualitySheet: Boolean,
    showTracksSheet: Boolean,
    showVolumeBoostDialog: Boolean,
    showM3uSheet: Boolean,
    showJsonSheet: Boolean,
    showSeriesSheet: Boolean,
    onDismissSubtitleSheet: () -> Unit,
    onDismissAudioQualitySheet: () -> Unit,
    onDismissTracksSheet: () -> Unit,
    onDismissVolumeBoostDialog: () -> Unit,
    onDismissM3uSheet: () -> Unit,
    onDismissJsonSheet: () -> Unit,
    onDismissSeriesSheet: () -> Unit,
    onOpenSubtitleSettingsFromAudio: () -> Unit,
    onOpenMoreSettingsFromAudio: () -> Unit,
    onOpenLiveSubtitlePositionBar: () -> Unit,
    onPickPrimarySubtitleFile: () -> Unit,
    onPickSecondarySubtitleFile: () -> Unit,
    onLoadSubtitleUrl: (String) -> Unit,
    onSelectSubtitleTrack: (TrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onAdjustSubtitleOffset: (Long) -> Unit,
    onSetSubtitleOffset: ((Long) -> Unit)?,
    onResetSubtitleOffset: () -> Unit,
    onUpdateSubtitleSize: (SubtitleTextSize) -> Unit,
    onUpdateSubtitleColor: (SubtitleColorPreset) -> Unit,
    onUpdateSubtitleBg: (SubtitleBgPreset) -> Unit,
    onUpdateSubtitlePositionPreset: (SubtitlePositionPreset) -> Unit,
    onUpdateSubtitlePositionXY: (Int, Int) -> Unit,
    onUpdateSubtitleHorizontalAlign: (SubtitleHorizontalAlign) -> Unit,
    onUpdateSubtitleTextOpacity: (Int) -> Unit,
    onUpdateSubtitleBgOpacity: (Int) -> Unit,
    onResetSubtitlePlacementAndOpacity: () -> Unit,
    onLoadSecondarySubtitleUrl: (String) -> Unit,
    onClearSecondarySubtitle: () -> Unit,
    onToggleAutoSyncEnabled: (Boolean) -> Unit,
    onTriggerAutoSyncScan: () -> Unit,
    onApplyAutoSyncToAudio: ((Long) -> Unit)?,
    onApplyAutoSyncToSubtitles: ((Long) -> Unit)?,
    onSelectVideoTrack: (TrackOption?) -> Unit,
    onSelectAudioTrack: (TrackOption) -> Unit,
    editionActions: EditionActions?,
    onSetVolumePercent: (Int) -> Unit,
    onVolumeHudPulse: () -> Unit,
    onLoadExternalAudioUrl: ((url: String, label: String?) -> Unit)?,
    onRemoveExternalAudio: ((String) -> Unit)?,
    onDismissExternalAudioError: (() -> Unit)?,
    onAdjustAudioDelay: (Long) -> Unit,
    onSetAudioDelay: ((Long) -> Unit)?,
    onResetAudioDelay: () -> Unit,
    onToggleProgressiveFpsDriftFix: () -> Unit,
    onApplyBluetoothLipSyncPreset: () -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onToggleStatsForNerds: () -> Unit,
    onUnfreezeVideo: () -> Unit,
    onSwitchCdnMirror: () -> Unit,
    onClearEdgeCache: () -> Unit,
    onSelectDecoderMode: (VideoDecoderMode) -> Unit,
    onSelectHdrToneMappingMode: (HdrToneMappingMode) -> Unit,
    onSelectTransportMode: (NetworkTransportMode) -> Unit,
    onOpenNetworkPrivacy: (() -> Unit)?,
    onToggleNightModeAudio: (Boolean) -> Unit,
    onSelectSleepTimer: (SleepTimerMode) -> Unit,
    onSelectSeekInterval: (Int) -> Unit,
    onSelectPreferredAudioLanguage: (String) -> Unit,
    onSelectPreferredSubtitleLanguage: (String) -> Unit,
    onSetAbLoopPointA: () -> Unit,
    onSetAbLoopPointB: () -> Unit,
    onClearAbLoop: () -> Unit,
    onJumpToChapter: (ChapterMarker) -> Unit,
    onDownloadStream: (() -> Unit)?,
    onPauseDownload: ((Long) -> Unit)?,
    onResumeDownload: ((Long) -> Unit)?,
    onCancelDownload: ((Long) -> Unit)?,
    onOpenDownloads: (() -> Unit)?,
    onSelectM3uEntry: (M3uEntry) -> Unit,
    onLoadEpgUrl: (String) -> Unit,
    onToggleFavoriteM3uEntry: (M3uEntry) -> Unit,
    onRefreshJsonPlaylist: () -> Unit,
    onSelectJsonItem: (JsonPlaylistItem) -> Unit,
    onSelectJsonPlaylist: (String?) -> Unit,
    onRemoveJsonPlaylist: ((String) -> Unit)?,
    onAddJsonPlaylistUrl: ((String) -> Unit)?,
    onSelectCollectionMovie: (JsonPlaylistItem, CollectionMovie) -> Unit,
    onDownloadCollectionMovie: ((JsonPlaylistItem, CollectionMovie) -> Unit)?,
    onSelectSeriesEpisode: (JsonPlaylistItem, SeriesEpisode) -> Unit,
    onSelectSeriesSortOrder: ((String, EpisodeSortOrder) -> Unit)? = null,
    onRefreshYouTubePlaylist: ((JsonPlaylistItem) -> Unit)? = null,
    hasYouTubeApiKey: Boolean = false,
    onSaveYouTubeApiKey: ((String) -> Unit)? = null,
    onInteraction: () -> Unit
) {
    if (showSubtitleSheet) {
        val sheetAutoSync by autoSyncStateFlow.collectAsStateWithLifecycle()
        SubtitleSheet(
            subtitleTracks = playbackState.subtitleTracks,
            subtitlesDisabled = playbackState.subtitlesDisabled,
            hasExternalSubtitles = session?.externalSubtitles?.isNotEmpty() == true,
            subtitleOffsetMs = session?.subtitleOffsetMs ?: 0L,
            appearance = subtitleAppearance,
            onDismiss = onDismissSubtitleSheet,
            onPickSubtitleFile = onPickPrimarySubtitleFile,
            onLoadSubtitleUrl = onLoadSubtitleUrl,
            onSelectTrack = onSelectSubtitleTrack,
            onDisableSubtitles = onDisableSubtitles,
            onAdjustOffset = onAdjustSubtitleOffset,
            onSetOffset = onSetSubtitleOffset ?: { target ->
                val current = session?.subtitleOffsetMs ?: 0L
                onAdjustSubtitleOffset(target - current)
            },
            onResetOffset = onResetSubtitleOffset,
            onUpdateTextSize = onUpdateSubtitleSize,
            onUpdateColor = onUpdateSubtitleColor,
            onUpdateBg = onUpdateSubtitleBg,
            onUpdatePositionPreset = onUpdateSubtitlePositionPreset,
            onUpdatePositionXY = onUpdateSubtitlePositionXY,
            onUpdateHorizontalAlign = onUpdateSubtitleHorizontalAlign,
            onUpdateTextOpacity = onUpdateSubtitleTextOpacity,
            onUpdateBgOpacity = onUpdateSubtitleBgOpacity,
            onResetPlacementAndOpacity = onResetSubtitlePlacementAndOpacity,
            onOpenLivePositionBar = onOpenLiveSubtitlePositionBar,
            secondarySubtitleState = secondarySubtitleState,
            onPickSecondarySubtitleFile = onPickSecondarySubtitleFile,
            onLoadSecondarySubtitleUrl = onLoadSecondarySubtitleUrl,
            onClearSecondarySubtitle = onClearSecondarySubtitle,
            autoSyncSnapshot = sheetAutoSync,
            autoSyncEnabled = autoSyncEnabled,
            onToggleAutoSyncEnabled = { enabled ->
                onToggleAutoSyncEnabled(enabled)
                onInteraction()
            },
            onTriggerAutoSyncScan = onTriggerAutoSyncScan,
            onApplyAutoSyncToSubtitles = { targetMs ->
                if (onApplyAutoSyncToSubtitles != null) {
                    onApplyAutoSyncToSubtitles(targetMs)
                } else if (onSetSubtitleOffset != null) {
                    onSetSubtitleOffset(targetMs)
                } else {
                    val current = session?.subtitleOffsetMs ?: 0L
                    onAdjustSubtitleOffset(targetMs - current)
                }
            }
        )
    }

    if (showAudioQualitySheet) {
        var choosingB by remember(session?.sourceUri) { mutableStateOf(false) }
        AudioQualitySheet(
            audioTracks = playbackState.audioTracks,
            videoTracks = playbackState.videoTracks,
            videoHeight = playbackState.videoHeight,
            subtitleTracks = playbackState.subtitleTracks,
            subtitlesDisabled = playbackState.subtitlesDisabled,
            subtitleOffsetMs = session?.subtitleOffsetMs ?: 0L,
            hasSecondarySubtitle = secondarySubtitleState.activeTrack != null,
            hasCustomSubtitlePlacement = !subtitleAppearance.isDefaultPlacementAndOpacity,
            isExternalAudioActive = playbackState.isExternalAudioActive,
            audioDelayMs = playbackState.audioDelayMs,
            nightModeAudioEnabled = nightModeAudioEnabled,
            editionMix = playbackState.editionMix,
            onMixEditions = if (editionActions == null || session == null) null else {
                {
                    if (playbackState.editionMix.titleB == null) choosingB = true else editionActions.remove()
                    onInteraction()
                }
            },
            onSelectAudioTrack = { track ->
                onSelectAudioTrack(track)
                onInteraction()
            },
            onSelectSubtitleTrack = { track ->
                onSelectSubtitleTrack(track)
                onInteraction()
            },
            onDisableSubtitles = {
                onDisableSubtitles()
                onInteraction()
            },
            onOpenSubtitleSettings = onOpenSubtitleSettingsFromAudio,
            onOpenSubtitlePositionBar = onOpenLiveSubtitlePositionBar,
            onSelectVideoTrack = { track ->
                onSelectVideoTrack(track)
                onInteraction()
            },
            onToggleNightModeAudio = { enabled ->
                onToggleNightModeAudio(enabled)
                onInteraction()
            },
            onOpenMoreSettings = onOpenMoreSettingsFromAudio,
            onDismiss = {
                onDismissAudioQualitySheet()
                onInteraction()
            }
        )
        if (choosingB && editionActions != null && session != null) {
            val catalog = remember(jsonPlaylists, jsonPlaylistItems, m3uEntries, session.sourceUri) {
                editionCatalog(session.sourceUri, jsonPlaylists, jsonPlaylistItems, m3uEntries)
            }
            EditionPicker(
                primaryTitle = session.title,
                primaryUri = session.sourceUri,
                live = playbackState.isLiveStream,
                catalog = catalog,
                onAttach = { choosingB = false; editionActions.attach(it) },
                onPickFile = { choosingB = false; editionActions.pickFile() },
                onDismiss = { choosingB = false }
            )
        }
    }

    if (showTracksSheet) {
        val sheetStats by networkStatsFlow.collectAsStateWithLifecycle()
        val sheetAutoSync by autoSyncStateFlow.collectAsStateWithLifecycle()
        val liveCacheUsed = diskCacheUsedBytes.takeIf { it > 0L }
            ?: sheetStats.diskCacheUsedBytes.takeIf { it > 0L }
            ?: MediaEdgeCache.usedBytes()
        val liveCacheMax = diskCacheMaxBytes.takeIf { it > 0L }
            ?: sheetStats.diskCacheMaxBytes.takeIf { it > 0L }
            ?: MediaEdgeCache.maxBytes()

        TracksSheet(
            videoTracks = playbackState.videoTracks,
            audioTracks = playbackState.audioTracks,
            volumePercent = playbackState.volumePercent,
            onSetVolumePercent = { pct ->
                onSetVolumePercent(pct)
                onVolumeHudPulse()
            },
            audioDelayMs = playbackState.audioDelayMs,
            isExternalAudioActive = playbackState.isExternalAudioActive,
            externalAudios = session?.externalAudios.orEmpty(),
            isLoadingExternalAudio = isLoadingExternalAudio,
            externalAudioError = externalAudioError,
            onLoadExternalAudioUrl = onLoadExternalAudioUrl?.let { loader ->
                { url, label ->
                    loader(url, label)
                    onInteraction()
                }
            },
            onRemoveExternalAudio = onRemoveExternalAudio?.let { remover ->
                { id ->
                    remover(id)
                    onInteraction()
                }
            },
            onDismissExternalAudioError = onDismissExternalAudioError,
            onAdjustAudioDelay = { delta ->
                onAdjustAudioDelay(delta)
                onInteraction()
            },
            onSetAudioDelay = { targetMs ->
                if (onSetAudioDelay != null) {
                    onSetAudioDelay(targetMs)
                } else {
                    onAdjustAudioDelay(targetMs - playbackState.audioDelayMs)
                }
                onInteraction()
            },
            onResetAudioDelay = {
                onResetAudioDelay()
                onInteraction()
            },
            autoSyncSnapshot = sheetAutoSync,
            autoSyncEnabled = autoSyncEnabled,
            onToggleAutoSyncEnabled = { enabled ->
                onToggleAutoSyncEnabled(enabled)
                onInteraction()
            },
            onTriggerAutoSyncScan = {
                onTriggerAutoSyncScan()
                onInteraction()
            },
            onApplyAutoSyncToAudio = { targetMs ->
                if (onApplyAutoSyncToAudio != null) {
                    onApplyAutoSyncToAudio(targetMs)
                } else if (onSetAudioDelay != null) {
                    onSetAudioDelay(targetMs)
                } else {
                    onAdjustAudioDelay(targetMs - playbackState.audioDelayMs)
                }
                onInteraction()
            },
            onApplyAutoSyncToSubtitles = { targetMs ->
                if (onApplyAutoSyncToSubtitles != null) {
                    onApplyAutoSyncToSubtitles(targetMs)
                } else if (onSetSubtitleOffset != null) {
                    onSetSubtitleOffset(targetMs)
                } else {
                    val current = session?.subtitleOffsetMs ?: 0L
                    onAdjustSubtitleOffset(targetMs - current)
                }
                onInteraction()
            },
            onToggleProgressiveFpsDrift = {
                onToggleProgressiveFpsDriftFix()
                onInteraction()
            },
            onApplyBluetoothLipSyncPreset = {
                onApplyBluetoothLipSyncPreset()
                onInteraction()
            },
            isTv = isTv,
            backgroundAudioEnabled = backgroundAudioEnabled,
            onToggleBackgroundAudio = { enabled ->
                onToggleBackgroundAudio(enabled)
                onInteraction()
            },
            statsForNerdsEnabled = statsForNerdsEnabled,
            onToggleStatsForNerds = {
                onToggleStatsForNerds()
                onInteraction()
            },
            videoFreezeRecoveryCount = playbackState.videoFreezeRecoveryCount,
            onUnfreezeVideo = {
                onDismissTracksSheet()
                onUnfreezeVideo()
                onInteraction()
            },
            activeCdnIndex = playbackState.activeCdnIndex,
            totalCdnNodes = playbackState.totalCdnNodes,
            activeCdnHost = playbackState.activeCdnHost,
            onSwitchCdnMirror = {
                onSwitchCdnMirror()
                onInteraction()
            },
            diskCacheUsedBytes = liveCacheUsed,
            diskCacheMaxBytes = liveCacheMax,
            onClearEdgeCache = {
                onClearEdgeCache()
                onInteraction()
            },
            preferredDecoderMode = playbackState.preferredDecoderMode,
            effectiveDecoderMode = playbackState.effectiveDecoderMode,
            activeVideoDecoderName = playbackState.activeVideoDecoderName,
            onSelectDecoderMode = { mode ->
                onSelectDecoderMode(mode)
                onInteraction()
            },
            hdrToneMappingState = playbackState.hdrToneMappingState,
            onSelectHdrToneMappingMode = { mode ->
                onSelectHdrToneMappingMode(mode)
                onInteraction()
            },
            preferredTransportMode = playbackState.preferredTransportMode,
            activeTransportLabel = sheetStats.networkTransportLabel,
            onSelectTransportMode = { mode ->
                onSelectTransportMode(mode)
                onInteraction()
            },
            networkPrivacyBadge = networkPrivacyBadge,
            isPrivacyActive = isPrivacyActive,
            onOpenNetworkPrivacy = onOpenNetworkPrivacy?.let { openPrivacy ->
                {
                    onDismissTracksSheet()
                    openPrivacy()
                }
            },
            nightModeAudioEnabled = nightModeAudioEnabled,
            onToggleNightModeAudio = onToggleNightModeAudio,
            sleepTimerState = sleepTimerState,
            onSelectSleepTimer = onSelectSleepTimer,
            seekIntervalSeconds = seekIntervalSeconds,
            onSelectSeekInterval = onSelectSeekInterval,
            preferredAudioLanguage = preferredAudioLanguage,
            onSelectPreferredAudioLanguage = onSelectPreferredAudioLanguage,
            preferredSubtitleLanguage = preferredSubtitleLanguage,
            onSelectPreferredSubtitleLanguage = onSelectPreferredSubtitleLanguage,
            abLoopState = abLoopState,
            onSetAbLoopPointA = onSetAbLoopPointA,
            onSetAbLoopPointB = onSetAbLoopPointB,
            onClearAbLoop = onClearAbLoop,
            chapters = chapters,
            onJumpToChapter = { ch ->
                onDismissTracksSheet()
                onJumpToChapter(ch)
            },
            canDownload = !isTv && session != null && !session.isLocalFile,
            activeDownload = activeDownload,
            activeDownloadSpeedBps = activeDownloadSpeedBps,
            onDownloadStream = onDownloadStream,
            onPauseDownload = onPauseDownload,
            onResumeDownload = onResumeDownload,
            onCancelDownload = onCancelDownload,
            onOpenDownloads = onOpenDownloads?.let { openDownloads ->
                {
                    onDismissTracksSheet()
                    openDownloads()
                }
            },
            onDismiss = onDismissTracksSheet,
            onSelectVideoTrack = onSelectVideoTrack,
            onSelectAudioTrack = onSelectAudioTrack
        )
    }

    if (showVolumeBoostDialog) {
        VolumeBoostDialog(
            volumePercent = playbackState.volumePercent,
            onSetVolumePercent = { pct ->
                onSetVolumePercent(pct)
                onVolumeHudPulse()
            },
            onDismiss = onDismissVolumeBoostDialog
        )
    }

    if (showM3uSheet && m3uEntries.isNotEmpty()) {
        M3uPlaylistSheet(
            entries = m3uEntries,
            activeEntryId = activeM3uEntryId,
            onDismiss = onDismissM3uSheet,
            onSelectEntry = onSelectM3uEntry,
            epgState = epgState,
            onLoadEpgUrl = onLoadEpgUrl,
            favoriteMediaKeys = favoriteMediaKeys,
            onToggleFavoriteEntry = onToggleFavoriteM3uEntry
        )
    }

    if (showJsonSheet && (jsonPlaylistItems.isNotEmpty() || jsonPlaylists.isNotEmpty())) {
        JsonPlaylistSheet(
            browser = catalogBrowser,
            sourceLabel = jsonPlaylistLabel,
            items = jsonPlaylistItems,
            activeItemId = activeJsonItemId,
            isEnrichingImdb = isEnrichingImdb,
            canRefreshUrl = canRefreshJson,
            onRefresh = onRefreshJsonPlaylist,
            onDismiss = onDismissJsonSheet,
            onSelectItem = onSelectJsonItem,
            playlists = jsonPlaylists,
            selectedPlaylistId = selectedJsonPlaylistId,
            onSelectPlaylist = onSelectJsonPlaylist,
            onRemovePlaylist = onRemoveJsonPlaylist,
            onAddPlaylistUrl = onAddJsonPlaylistUrl,
            hasYouTubeApiKey = hasYouTubeApiKey,
            onSaveYouTubeApiKey = onSaveYouTubeApiKey
        )
    }

    if (showSeriesSheet && activeSeries != null) {
        if (activeSeries.isCollection) {
            CollectionDetailSheet(
                collection = activeSeries,
                activeMovieId = activeEpisodeId,
                movieProgressMap = episodeProgressMap,
                isEnrichingImdb = isEnrichingImdb,
                onDismiss = onDismissSeriesSheet,
                onSelectMovie = onSelectCollectionMovie,
                onDownloadMovie = if (!isTv) onDownloadCollectionMovie else null
            )
        } else {
            SeriesDetailSheet(
                series = activeSeries,
                activeEpisodeId = activeEpisodeId,
                episodeProgressMap = episodeProgressMap,
                onDismiss = onDismissSeriesSheet,
                onSelectEpisode = onSelectSeriesEpisode,
                onSelectSortOrder = onSelectSeriesSortOrder?.let { cb -> { order -> cb(activeSeries.id, order) } },
                onRefreshYouTubePlaylist = onRefreshYouTubePlaylist?.let { cb -> { cb(activeSeries) } },
                hasYouTubeApiKey = hasYouTubeApiKey,
                onSaveYouTubeApiKey = onSaveYouTubeApiKey
            )
        }
    }
}
