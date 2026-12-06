package com.example.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.example.R
import com.example.data.OfflineDownloadEntity
import com.example.model.AbLoopState
import com.example.model.AspectRatioMode
import com.example.model.ChapterMarker
import com.example.model.ChannelEpgNowNext
import com.example.model.CollectionMovie
import com.example.model.JsonPlaylistItem
import com.example.model.M3uEntry
import com.example.model.SeriesEpisode
import com.example.model.SleepTimerMode
import com.example.model.SleepTimerUiState
import com.example.model.StreamFormat
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleColorPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.model.SubtitleTextSize
import com.example.model.TrackOption
import com.example.model.UpNextCountdownState
import com.example.player.AudioBoostMath
import com.example.player.AutoSyncAlertPolicy
import com.example.player.AutoSyncSnapshot
import com.example.player.AutoSyncStatus
import com.example.player.DecoderFallbackHelper
import com.example.player.MediaEdgeCache
import com.example.player.NetworkTransportMode
import com.example.player.PlaybackProgressState
import com.example.player.PlayerNetworkStats
import com.example.player.PlayerPlaybackState
import com.example.player.SubtitlePlacementEngine
import com.example.player.VideoDecoderMode
import com.example.player.VideoResizeEngine
import com.example.player.VideoSurfaceBackend
import com.example.ui.components.rememberIsAndroidTv
import com.example.ui.components.rememberLocalFilePicker
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.CinemaAmber
import com.example.ui.theme.ObsidianOutline
import com.example.viewmodel.ActiveMediaSession
import com.example.viewmodel.ChannelZapBannerState
import com.example.viewmodel.EpgUiState
import com.example.viewmodel.LoadedJsonPlaylist
import com.example.viewmodel.SecondarySubtitleUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class AppliedPlayerViewConfig(
    val aspectRatioMode: AspectRatioMode,
    val zoomScale: Float,
    val isInPipMode: Boolean,
    val subtitleAppearance: SubtitleAppearance,
    val isTv: Boolean,
    val videoWidth: Int,
    val videoHeight: Int
)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    player: Player,
    session: ActiveMediaSession?,
    playbackState: PlayerPlaybackState,
    progressStateFlow: StateFlow<PlaybackProgressState> = remember { MutableStateFlow(PlaybackProgressState()) },
    networkStatsFlow: StateFlow<PlayerNetworkStats> = remember { MutableStateFlow(PlayerNetworkStats()) },
    autoSyncStateFlow: StateFlow<AutoSyncSnapshot> = remember { MutableStateFlow(AutoSyncSnapshot()) },
    autoSyncEnabled: Boolean = true,
    statsForNerdsEnabled: Boolean = false,
    subtitleAppearance: SubtitleAppearance,
    aspectRatioMode: AspectRatioMode,
    m3uEntries: List<M3uEntry>,
    activeM3uEntryId: String?,
    jsonPlaylistLabel: String? = null,
    jsonPlaylistItems: List<JsonPlaylistItem> = emptyList(),
    jsonPlaylists: List<LoadedJsonPlaylist> = emptyList(),
    selectedJsonPlaylistId: String? = null,
    activeJsonItemId: String? = null,
    activeSeries: JsonPlaylistItem? = null,
    activeEpisodeId: String? = null,
    hasNextEpisode: Boolean = false,
    diskCacheUsedBytes: Long = 0L,
    diskCacheMaxBytes: Long = 0L,
    isEnrichingImdb: Boolean = false,
    canRefreshJson: Boolean = false,
    toastMessage: String?,
    onBack: () -> Unit,
    onPauseAndSave: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSetVolumePercent: (Int) -> Unit = {},
    onToggleStatsForNerds: () -> Unit = {},
    onCycleAspectRatio: () -> Unit,
    onSelectAspectRatioMode: (AspectRatioMode) -> Unit = { onCycleAspectRatio() },
    onLoadSubtitleFile: (Uri) -> Unit,
    onLoadSubtitleUrl: (String) -> Unit,
    onSelectSubtitleTrack: (TrackOption) -> Unit,
    onDisableSubtitles: () -> Unit,
    onAdjustSubtitleOffset: (Long) -> Unit,
    onSetSubtitleOffset: ((Long) -> Unit)? = null,
    onResetSubtitleOffset: () -> Unit,
    onUpdateSubtitleSize: (SubtitleTextSize) -> Unit,
    onUpdateSubtitleColor: (SubtitleColorPreset) -> Unit,
    onUpdateSubtitleBg: (SubtitleBgPreset) -> Unit,
    onUpdateSubtitlePositionPreset: (SubtitlePositionPreset) -> Unit = {},
    onUpdateSubtitlePositionXY: (Int, Int) -> Unit = { _, _ -> },
    onUpdateSubtitleHorizontalAlign: (SubtitleHorizontalAlign) -> Unit = {},
    onUpdateSubtitleTextOpacity: (Int) -> Unit = {},
    onUpdateSubtitleBgOpacity: (Int) -> Unit = {},
    onResetSubtitlePlacementAndOpacity: () -> Unit = {},
    onSelectVideoTrack: (TrackOption?) -> Unit,
    onSelectAudioTrack: (TrackOption) -> Unit,
    isLoadingExternalAudio: Boolean = false,
    externalAudioError: String? = null,
    onLoadExternalAudioUrl: ((url: String, label: String?) -> Unit)? = null,
    onRemoveExternalAudio: ((String) -> Unit)? = null,
    onDismissExternalAudioError: (() -> Unit)? = null,
    onRetryFormat: (StreamFormat) -> Unit,
    onSelectM3uEntry: (M3uEntry) -> Unit,
    onSelectJsonItem: (JsonPlaylistItem) -> Unit = {},
    onSelectJsonPlaylist: (String?) -> Unit = {},
    onRemoveJsonPlaylist: ((String) -> Unit)? = null,
    onAddJsonPlaylistUrl: ((String) -> Unit)? = null,
    onSelectSeriesEpisode: (JsonPlaylistItem, SeriesEpisode) -> Unit = { _, _ -> },
    onSelectCollectionMovie: (JsonPlaylistItem, CollectionMovie) -> Unit = { _, _ -> },
    onDownloadCollectionMovie: ((JsonPlaylistItem, CollectionMovie) -> Unit)? = null,
    onPlayPreviousEpisode: () -> Unit = {},
    onPlayNextEpisode: () -> Unit = {},
    onSwitchCdnMirror: () -> Unit = {},
    onClearEdgeCache: () -> Unit = {},
    onSelectDecoderMode: (VideoDecoderMode) -> Unit = {},
    onSelectTransportMode: (NetworkTransportMode) -> Unit = {},
    networkPrivacyBadge: String = "1.1.1.1 / VPN",
    isPrivacyActive: Boolean = false,
    onOpenNetworkPrivacy: (() -> Unit)? = null,
    onRetryWithDecoderMode: (VideoDecoderMode) -> Unit = {},
    onSkipBadSegment: () -> Unit = {},
    onRefreshJsonPlaylist: () -> Unit = {},
    isInPipMode: Boolean = false,
    backgroundAudioEnabled: Boolean = false,
    episodeProgressMap: Map<String, Float> = emptyMap(),
    onEnterPip: (() -> Unit)? = null,
    onToggleBackgroundAudio: (Boolean) -> Unit = {},
    onAdjustAudioDelay: (Long) -> Unit = {},
    onSetAudioDelay: ((Long) -> Unit)? = null,
    onResetAudioDelay: () -> Unit = {},
    onRecordSubtitleCueState: (Boolean) -> Unit = {},
    onToggleAutoSyncEnabled: (Boolean) -> Unit = {},
    onTriggerAutoSyncScan: () -> Unit = {},
    onApplyAutoSyncToAudio: ((Long) -> Unit)? = null,
    onApplyAutoSyncToSubtitles: ((Long) -> Unit)? = null,
    onToggleProgressiveFpsDriftFix: () -> Unit = {},
    onApplyBluetoothLipSyncPreset: () -> Unit = {},
    onPersistProgressOnly: () -> Unit = {},
    seekIntervalSeconds: Int = 10,
    onSelectSeekInterval: (Int) -> Unit = {},
    nightModeAudioEnabled: Boolean = false,
    onToggleNightModeAudio: (Boolean) -> Unit = {},
    sleepTimerState: SleepTimerUiState = SleepTimerUiState(),
    onSelectSleepTimer: (SleepTimerMode) -> Unit = {},
    preferredAudioLanguage: String = "",
    onSelectPreferredAudioLanguage: (String) -> Unit = {},
    preferredSubtitleLanguage: String = "",
    onSelectPreferredSubtitleLanguage: (String) -> Unit = {},
    abLoopState: AbLoopState = AbLoopState(),
    onSetAbLoopPointA: () -> Unit = {},
    onSetAbLoopPointB: () -> Unit = {},
    onClearAbLoop: () -> Unit = {},
    chapters: List<ChapterMarker> = emptyList(),
    onJumpToChapter: (ChapterMarker) -> Unit = {},
    upNextCountdown: UpNextCountdownState? = null,
    onPlayUpNextNow: () -> Unit = {},
    onDismissUpNext: () -> Unit = {},
    onSetTemporaryFastForward: (Boolean) -> Unit = {},
    onUnfreezeVideo: () -> Unit = {},
    onVideoSurfaceBackgrounded: (Boolean) -> Unit = {},
    onVideoSurfaceTransition: () -> Unit = {},
    isFavorited: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    activeDownload: OfflineDownloadEntity? = null,
    activeDownloadSpeedBps: Long = 0L,
    onDownloadStream: (() -> Unit)? = null,
    onPauseDownload: ((Long) -> Unit)? = null,
    onResumeDownload: ((Long) -> Unit)? = null,
    onCancelDownload: ((Long) -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    secondarySubtitleState: SecondarySubtitleUiState = SecondarySubtitleUiState(),
    onLoadSecondarySubtitleFile: (Uri) -> Unit = {},
    onLoadSecondarySubtitleUrl: (String) -> Unit = {},
    onClearSecondarySubtitle: () -> Unit = {},
    epgState: EpgUiState = EpgUiState(),
    onLoadEpgUrl: (String) -> Unit = {},
    resolveChannelEpg: (M3uEntry) -> ChannelEpgNowNext? = { null },
    favoriteMediaKeys: Set<String> = emptySet(),
    onToggleFavoriteM3uEntry: (M3uEntry) -> Unit = {},
    channelZapBanner: ChannelZapBannerState? = null,
    onZapChannel: (Int) -> Unit = {},
    onToastShown: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isTv = rememberIsAndroidTv()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val rootFocusRequester = remember { FocusRequester() }
    val playPauseFocusRequester = remember { FocusRequester() }
    val seekBarFocusRequester = remember { FocusRequester() }
    val brightnessButtonFocusRequester = remember { FocusRequester() }
    val statsButtonFocusRequester = remember { FocusRequester() }
    val episodesButtonFocusRequester = remember { FocusRequester() }
    val audioQualityButtonFocusRequester = remember { FocusRequester() }
    val speedButtonFocusRequester = remember { FocusRequester() }
    val aspectButtonFocusRequester = remember { FocusRequester() }
    val volumeButtonFocusRequester = remember { FocusRequester() }
    val tracksButtonFocusRequester = remember { FocusRequester() }
    val m3uButtonFocusRequester = remember { FocusRequester() }
    val jsonButtonFocusRequester = remember { FocusRequester() }

    var controlsVisible by remember { mutableStateOf(true) }
    var focusSeekBarOnReveal by remember { mutableStateOf(false) }
    var lastInputWasKey by remember { mutableStateOf(isTv) }
    var returnFocusTarget by remember { mutableStateOf<FocusRequester?>(null) }
    var isLocked by rememberSaveable { mutableStateOf(false) }
    var isLandscape by rememberSaveable { mutableStateOf(false) }
    var showSubtitleSheet by remember { mutableStateOf(false) }
    var showAudioQualitySheet by remember { mutableStateOf(false) }
    var showTracksSheet by remember { mutableStateOf(false) }
    var showM3uSheet by remember { mutableStateOf(false) }
    var showJsonSheet by remember { mutableStateOf(false) }
    var showSeriesSheet by remember { mutableStateOf(false) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showVolumeBoostDialog by remember { mutableStateOf(false) }
    var showBrightnessPanel by remember { mutableStateOf(false) }
    var showResizePanel by remember { mutableStateOf(false) }
    var showSubtitlePositionPanel by remember { mutableStateOf(false) }
    var dragPreviewXY by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var liveRawCues by remember(player) {
        mutableStateOf<List<Cue>>(runCatching { player.currentCues.cues }.getOrDefault(emptyList()))
    }
    var interactionNonce by remember { mutableIntStateOf(0) }
    val activePlayerViewHolder = remember { arrayOfNulls<PlayerView>(1) }

    // Seek, Volume, Brightness & Pinch-Zoom visual feedback HUD state
    var seekAccumulation by remember { mutableStateOf(SeekAccumulationState.IDLE) }
    val triggerSeekFeedback: (Int) -> Unit = { deltaSec ->
        seekAccumulation = seekAccumulation.accumulate(deltaSec)
    }
    var isVolumeHudVisible by remember { mutableStateOf(false) }
    var volumeHudNonce by remember { mutableIntStateOf(0) }
    var brightnessPercent by remember(isTv) {
        mutableIntStateOf(
            if (isTv) {
                PlayerGestureMath.TV_DEFAULT_BRIGHTNESS_PERCENT
            } else {
                PlayerGestureMath.readWindowBrightnessPercent(activity)
            }
        )
    }
    var isBrightnessHudVisible by remember { mutableStateOf(false) }
    var brightnessHudNonce by remember { mutableIntStateOf(0) }
    var zoomScale by remember { mutableFloatStateOf(PlayerGestureMath.MIN_ZOOM_SCALE) }
    var isZoomHudVisible by remember { mutableStateOf(false) }
    var zoomHudNonce by remember { mutableIntStateOf(0) }
    var isAspectHudVisible by remember { mutableStateOf(false) }
    var aspectHudNonce by remember { mutableIntStateOf(0) }
    var videoContainerSize by remember { mutableStateOf(IntSize.Zero) }

    val currentVolumeState = rememberUpdatedState(playbackState.volumePercent)
    val latestOnSetVolumePercent = rememberUpdatedState(onSetVolumePercent)
    val latestIsInPip = rememberUpdatedState(isInPipMode)
    val latestBgAudio = rememberUpdatedState(backgroundAudioEnabled)
    val latestOnPauseAndSave = rememberUpdatedState(onPauseAndSave)
    val latestOnPersistProgressOnly = rememberUpdatedState(onPersistProgressOnly)
    val latestOnVideoSurfaceBackgrounded = rememberUpdatedState(onVideoSurfaceBackgrounded)
    var isScrubbing by remember { mutableStateOf(false) }
    var pickingSecondarySub by remember { mutableStateOf(false) }
    val latestSeekIntervalSec = rememberUpdatedState(seekIntervalSeconds.coerceIn(5, 30))
    val latestOnTempFf = rememberUpdatedState(onSetTemporaryFastForward)

    val subtitleFilePicker = rememberLocalFilePicker(
        onSubtitlePicked = { uri ->
            showSubtitleSheet = false
            if (pickingSecondarySub) {
                pickingSecondarySub = false
                onLoadSecondarySubtitleFile(uri)
            } else {
                onLoadSubtitleFile(uri)
            }
        },
        onPickerUnavailable = {
            pickingSecondarySub = false
            coroutineScope.launch {
                snackbarHostState.showSnackbar("No file picker app found on this device. Use Subtitle URL to load captions.")
            }
        }
    )

    val handleExit: () -> Unit = {
        if (!isTv) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        // onBack frees ExoPlayer buffers before popping the backstack
        onBack()
    }

    // On TV / D-Pad, pressing Back first closes live panels (Resize, Subtitle Position, Brightness), then dismisses controls cleanly
    BackHandler {
        if (showSubtitlePositionPanel) {
            showSubtitlePositionPanel = false
            dragPreviewXY = null
            returnFocusTarget = audioQualityButtonFocusRequester
            interactionNonce++
        } else if (showResizePanel) {
            showResizePanel = false
            returnFocusTarget = aspectButtonFocusRequester
            interactionNonce++
        } else if (showBrightnessPanel) {
            showBrightnessPanel = false
            returnFocusTarget = brightnessButtonFocusRequester
            interactionNonce++
        } else if ((isTv || lastInputWasKey) && controlsVisible && playbackState.errorMessage == null && !isLocked) {
            controlsVisible = false
            runCatching { rootFocusRequester.requestFocus() }
        } else {
            handleExit()
        }
    }

    // Focus management for Android TV remotes and keyboards
    LaunchedEffect(
        controlsVisible,
        focusSeekBarOnReveal,
        isLocked,
        playbackState.errorMessage,
        showSubtitleSheet,
        showAudioQualitySheet,
        showTracksSheet,
        showM3uSheet,
        showJsonSheet,
        showSeriesSheet,
        showSpeedMenu,
        showVolumeBoostDialog,
        showBrightnessPanel,
        showResizePanel,
        showSubtitlePositionPanel
    ) {
        val noModalOpen = !showSubtitleSheet && !showAudioQualitySheet && !showTracksSheet && !showM3uSheet &&
            !showJsonSheet && !showSeriesSheet && !showSpeedMenu && !showVolumeBoostDialog &&
            !showBrightnessPanel && !showResizePanel && !showSubtitlePositionPanel && playbackState.errorMessage == null
        if (noModalOpen) {
            if (controlsVisible && !isLocked && (isTv || lastInputWasKey)) {
                delay(60L)
                val pendingTarget = returnFocusTarget
                if (pendingTarget != null) {
                    returnFocusTarget = null
                    runCatching { pendingTarget.requestFocus() }
                } else if (focusSeekBarOnReveal) {
                    focusSeekBarOnReveal = false
                    runCatching { seekBarFocusRequester.requestFocus() }
                } else {
                    runCatching { playPauseFocusRequester.requestFocus() }
                }
            } else if (!controlsVisible) {
                delay(30L)
                runCatching { rootFocusRequester.requestFocus() }
            }
        }
    }

    LaunchedEffect(toastMessage) {
        if (!toastMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(toastMessage)
            onToastShown()
        }
    }

    LaunchedEffect(seekAccumulation.pulseNonce) {
        if (seekAccumulation.isActive) {
            delay(850L)
            seekAccumulation = SeekAccumulationState.IDLE
        }
    }

    LaunchedEffect(volumeHudNonce) {
        if (volumeHudNonce > 0) {
            isVolumeHudVisible = true
            delay(1150L)
            isVolumeHudVisible = false
        }
    }

    LaunchedEffect(brightnessHudNonce) {
        if (brightnessHudNonce > 0) {
            isBrightnessHudVisible = true
            delay(1150L)
            isBrightnessHudVisible = false
        }
    }

    LaunchedEffect(zoomHudNonce) {
        if (zoomHudNonce > 0) {
            isZoomHudVisible = true
            delay(1150L)
            isZoomHudVisible = false
        }
    }

    LaunchedEffect(aspectHudNonce) {
        if (aspectHudNonce > 0) {
            isAspectHudVisible = true
            delay(1800L)
            isAspectHudVisible = false
        }
    }

    LaunchedEffect(isInPipMode) {
        if (isInPipMode) {
            zoomScale = PlayerGestureMath.MIN_ZOOM_SCALE
            controlsVisible = false
            showSubtitleSheet = false
            showAudioQualitySheet = false
            showTracksSheet = false
            showM3uSheet = false
            showJsonSheet = false
            showSeriesSheet = false
            showSpeedMenu = false
            showVolumeBoostDialog = false
            showBrightnessPanel = false
            showResizePanel = false
            showSubtitlePositionPanel = false
            dragPreviewXY = null
        }
    }

    LaunchedEffect(
        controlsVisible,
        playbackState.isPlaying,
        isScrubbing,
        showSubtitleSheet,
        showAudioQualitySheet,
        showTracksSheet,
        showM3uSheet,
        showJsonSheet,
        showSeriesSheet,
        showSpeedMenu,
        showVolumeBoostDialog,
        showBrightnessPanel,
        showResizePanel,
        showSubtitlePositionPanel,
        interactionNonce
    ) {
        val canAutoHide = controlsVisible && playbackState.isPlaying && !isScrubbing &&
            !showSubtitleSheet && !showAudioQualitySheet && !showTracksSheet && !showM3uSheet && !showJsonSheet &&
            !showSeriesSheet && !showSpeedMenu && !showVolumeBoostDialog && !showBrightnessPanel &&
            !showResizePanel && !showSubtitlePositionPanel
        if (canAutoHide) {
            delay(if (isTv) 5000L else 4000L)
            controlsVisible = false
        }
    }

    // Keep screen on, extend phone fullscreen into display cutout, manage immersive bars, and restore overrides on exit
    DisposableEffect(activity, view) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val previousCutoutMode = if (!isTv && window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            null
        }
        if (!isTv && window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            window.attributes = lp
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (window != null) {
                val lp = window.attributes
                var changed = false
                if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    changed = true
                }
                if (previousCutoutMode != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    lp.layoutInDisplayCutoutMode != previousCutoutMode
                ) {
                    lp.layoutInDisplayCutoutMode = previousCutoutMode
                    changed = true
                }
                if (changed) {
                    window.attributes = lp
                }
            }
            if (!isTv) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    LaunchedEffect(controlsVisible, activity, isInPipMode) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (controlsVisible && !isInPipMode) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Pause playback on ON_STOP unless Picture-in-Picture or Background Audio is active
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!latestIsInPip.value && !latestBgAudio.value) {
                        latestOnPauseAndSave.value()
                    } else {
                        if (latestBgAudio.value && !latestIsInPip.value) {
                            latestOnVideoSurfaceBackgrounded.value(true)
                        }
                        latestOnPersistProgressOnly.value()
                    }
                }
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> {
                    latestOnVideoSurfaceBackgrounded.value(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            latestOnVideoSurfaceBackgrounded.value(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val safeInsets = WindowInsets.statusBars.union(WindowInsets.navigationBars).union(WindowInsets.displayCutout)
    val tvOverscanHorizontal = if (isTv) 28.dp else 12.dp
    val tvOverscanVertical = if (isTv) 20.dp else 10.dp
    val hasActiveSubtitles = (!playbackState.subtitlesDisabled && playbackState.subtitleTracks.any { it.isSelected }) ||
        secondarySubtitleState.activeTrack != null

    val isSoftwareDecoder = DecoderFallbackHelper.isSoftwareCodecName(playbackState.activeVideoDecoderName) ||
        playbackState.effectiveDecoderMode == VideoDecoderMode.SOFTWARE
    val surfaceBackend = VideoResizeEngine.resolveSurfaceBackend(
        mode = aspectRatioMode,
        customZoomScale = zoomScale,
        isSoftwareDecoder = isSoftwareDecoder,
        isInPipMode = isInPipMode
    )
    val useTextureView = surfaceBackend == VideoSurfaceBackend.TEXTURE_VIEW ||
        playbackState.forceTextureView

    // Inform VideoFreezeWatchdog whenever SurfaceView <-> TextureView switches so brief
    // BufferQueue handoff frames never false-trigger freeze recovery.
    var previousUseTextureView by remember { mutableStateOf(useTextureView) }
    LaunchedEffect(useTextureView) {
        if (previousUseTextureView != useTextureView) {
            previousUseTextureView = useTextureView
            onVideoSurfaceTransition()
        }
    }

    val effectiveSubtitleAppearance = remember(subtitleAppearance, dragPreviewXY) {
        val drag = dragPreviewXY ?: return@remember subtitleAppearance
        subtitleAppearance.copy(
            xPercent = drag.first,
            yPercent = drag.second,
            positionPreset = SubtitlePositionPreset.matchPresetOrCustom(
                drag.first,
                drag.second,
                subtitleAppearance.horizontalAlign
            )
        )
    }

    // Re-apply GPU Matrix / resize transform whenever video resolution, PAR, or rotation changes,
    // and stream live Media3 CueGroup updates into CineStream's SubtitlePlacementEngine.
    DisposableEffect(player) {
        liveRawCues = runCatching { player.currentCues.cues }.getOrDefault(emptyList())
        val playerUiListener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                val pv = activePlayerViewHolder[0] ?: return
                pv.post {
                    val cfg = pv.tag as? AppliedPlayerViewConfig ?: return@post
                    VideoResizeEngine.applyToPlayerView(
                        playerView = pv,
                        player = pv.player,
                        mode = cfg.aspectRatioMode,
                        pinchZoomScale = cfg.zoomScale,
                        isInPipMode = cfg.isInPipMode,
                        videoWidthHint = videoSize.width,
                        videoHeightHint = videoSize.height,
                        pixelWidthHeightRatioHint = videoSize.pixelWidthHeightRatio,
                        unappliedRotationDegreesHint = videoSize.unappliedRotationDegrees
                    )
                }
            }

            override fun onCues(cueGroup: CueGroup) {
                liveRawCues = cueGroup.cues
                onRecordSubtitleCueState(cueGroup.cues.isNotEmpty())
            }
        }
        player.addListener(playerUiListener)
        onDispose {
            player.removeListener(playerUiListener)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocusRequester)
            .focusable(enabled = !controlsVisible)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (showSubtitleSheet || showAudioQualitySheet || showTracksSheet || showM3uSheet || showJsonSheet ||
                    showSeriesSheet || showSpeedMenu || showVolumeBoostDialog || showBrightnessPanel ||
                    showResizePanel || showSubtitlePositionPanel
                ) {
                    return@onPreviewKeyEvent false
                }
                lastInputWasKey = true
                interactionNonce++

                when (keyEvent.key) {
                    Key.MediaPlayPause, Key.Spacebar -> {
                        onTogglePlayPause()
                        controlsVisible = true
                        true
                    }
                    Key.MediaPlay -> {
                        if (!playbackState.isPlaying) onTogglePlayPause()
                        controlsVisible = true
                        true
                    }
                    Key.MediaPause -> {
                        if (playbackState.isPlaying) onTogglePlayPause()
                        controlsVisible = true
                        true
                    }
                    Key.MediaRewind, Key.MediaSkipBackward -> {
                        val sec = latestSeekIntervalSec.value
                        onSeekBy(-sec * 1_000L)
                        triggerSeekFeedback(-sec)
                        true
                    }
                    Key.MediaFastForward, Key.MediaSkipForward -> {
                        val sec = latestSeekIntervalSec.value
                        onSeekBy(sec * 1_000L)
                        triggerSeekFeedback(sec)
                        true
                    }
                    Key.ChannelUp -> {
                        if (m3uEntries.size >= 2) {
                            onZapChannel(1)
                            true
                        } else false
                    }
                    Key.ChannelDown -> {
                        if (m3uEntries.size >= 2) {
                            onZapChannel(-1)
                            true
                        } else false
                    }
                    Key.Captions -> {
                        returnFocusTarget = audioQualityButtonFocusRequester
                        showSubtitleSheet = true
                        true
                    }
                    Key.DirectionLeft -> {
                        if (!controlsVisible && !isLocked) {
                            val sec = latestSeekIntervalSec.value
                            onSeekBy(-sec * 1_000L)
                            triggerSeekFeedback(-sec)
                            true
                        } else false
                    }
                    Key.DirectionRight -> {
                        if (!controlsVisible && !isLocked) {
                            val sec = latestSeekIntervalSec.value
                            onSeekBy(sec * 1_000L)
                            triggerSeekFeedback(sec)
                            true
                        } else false
                    }
                    Key.DirectionDown -> {
                        if (!controlsVisible) {
                            focusSeekBarOnReveal = true
                            controlsVisible = true
                            true
                        } else false
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.DirectionUp -> {
                        if (!controlsVisible) {
                            focusSeekBarOnReveal = false
                            controlsVisible = true
                            true
                        } else false
                    }
                    else -> false
                }
            }
    ) {
        // Video Surface + Native SubtitleView via Media3 PlayerView:
        // • Keyed on (surfaceResetToken, useTextureView) so HW Fit uses zero-copy SurfaceView while
        //   Crop/Cinema/Stretch/16:9/4:3, custom Zoom > 100%, or Software FFmpeg auto-switches to a
        //   screen-bounded TextureView driven by GPU Matrix (100% immune to Android TV HWC clamping).
        // • Sibling exo_subtitles remains pinned to MATCH_PARENT inside the TV safe area.
        key(playbackState.surfaceResetToken, useTextureView) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { videoContainerSize = it }
                    .testTag("exoplayer_surface"),
                factory = { ctx ->
                    // Detach any prior PlayerView BEFORE binding the new SurfaceView/TextureView so
                    // hardware MediaCodec BufferQueues never deadlock during Resize/Zoom handoffs.
                    activePlayerViewHolder[0]?.let { previousPv ->
                        if (previousPv.player === player) {
                            previousPv.player = null
                        }
                    }
                    player.clearVideoSurface()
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
                        subtitleAppearance = subtitleAppearance,
                        isTv = isTv,
                        videoWidth = playbackState.videoWidth,
                        videoHeight = playbackState.videoHeight
                    )
                    if (previousConfig != desiredConfig) {
                        playerView.tag = desiredConfig
                        VideoResizeEngine.applyToPlayerView(
                            playerView = playerView,
                            player = player,
                            mode = aspectRatioMode,
                            pinchZoomScale = zoomScale,
                            isInPipMode = isInPipMode,
                            videoWidthHint = playbackState.videoWidth,
                            videoHeightHint = playbackState.videoHeight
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

        // Dedicated Native Media3 SubtitleView driven by SubtitlePlacementEngine:
        // • Supports 9-zone presets, arbitrary (X%, Y%) coordinates, Left/Center/Right alignment,
        //   independent Text Opacity (20%-100%) & Background Box Opacity (0%-100%), and bitmap cues.
        // • Stays strictly safe-area bounded and unclipped even under TextureView GPU zoom.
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
                        rawCues = if (playbackState.subtitlesDisabled) emptyList() else liveRawCues,
                        appearance = effectiveSubtitleAppearance,
                        isTv = isTv,
                        previewTextWhenEmpty = previewTextForLiveBar
                    )
                }
            )
        }

        // Android TV Live Video Brightness Filter (software dim/boost over video surface so
        // HDMI TV boxes and all TV panels reflect brightness changes even if window backlight is ignored)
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
                                        zoomScale = PlayerGestureMath.clampZoomScale(zoomScale * zoomChange)
                                        zoomHudNonce++
                                        interactionNonce++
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
                            onTap = {
                                lastInputWasKey = false
                                controlsVisible = !controlsVisible
                                interactionNonce++
                            },
                            onDoubleTap = { offset ->
                                if (isLocked) return@detectTapGestures
                                val sec = latestSeekIntervalSec.value
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                when {
                                    offset.x < width * 0.35f -> {
                                        onSeekBy(-sec * 1_000L)
                                        triggerSeekFeedback(-sec)
                                        interactionNonce++
                                    }
                                    offset.x > width * 0.65f -> {
                                        onSeekBy(sec * 1_000L)
                                        triggerSeekFeedback(sec)
                                        interactionNonce++
                                    }
                                    else -> {
                                        onTogglePlayPause()
                                        interactionNonce++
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
                                    brightnessPercent = updatedPct
                                    PlayerGestureMath.applyWindowBrightnessPercent(activity, updatedPct)
                                    brightnessHudNonce++
                                    interactionNonce++
                                } else if (dragZone == 1) {
                                    val delta = (-dragAmount / travelPx) * AudioBoostMath.MAX_PERCENT.toFloat()
                                    dragVolumeFloat = (dragVolumeFloat + delta)
                                        .coerceIn(
                                            AudioBoostMath.MIN_PERCENT.toFloat(),
                                            AudioBoostMath.MAX_PERCENT.toFloat()
                                        )
                                    latestOnSetVolumePercent.value(dragVolumeFloat.roundToInt())
                                    volumeHudNonce++
                                    interactionNonce++
                                }
                            }
                        )
                    }
            )
        }

        // YouTube-style "Stats for Nerds" Floating Network & Buffer Overlay
        if (statsForNerdsEnabled && !isInPipMode && playbackState.errorMessage == null) {
            PlayerStatsOverlay(
                statsFlow = networkStatsFlow,
                isTv = isTv,
                showCloseButton = controlsVisible && !isLocked,
                onClose = onToggleStatsForNerds,
                onUnfreezeVideo = {
                    onUnfreezeVideo()
                    interactionNonce++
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

        // Standalone Buffering Indicator (shown when center transport is hidden, locked, or in PiP;
        // when controls are visible, NetflixCenterTransport renders the orbiting ring on Play/Pause)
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

        // Side-Anchored Cumulative Seek Feedback HUDs (never overlap Play/Pause)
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

        // Vertical 0–200% Sound Booster HUD (left side so right thumb doesn't occlude it)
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

        // Vertical Brightness Swipe HUD (right side so left thumb doesn't occlude it)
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

        // Dual Subtitles Synchronized Secondary Overlay (auto-flips to Bottom if primary sits at Top)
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
                    .padding(top = if (controlsVisible && !isLocked && !showSubtitlePositionPanel) { if (isTv) 66.dp else 108.dp } else 18.dp)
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
            PlayerErrorCard(
                message = playbackState.errorMessage,
                currentFormat = session?.format ?: StreamFormat.AUTO,
                isDecoderError = playbackState.isDecoderError,
                effectiveDecoderMode = playbackState.effectiveDecoderMode,
                onRetry = { onRetryFormat(session?.format ?: StreamFormat.AUTO) },
                onSwitchDecoderMode = { mode ->
                    onRetryWithDecoderMode(mode)
                    interactionNonce++
                },
                onSkipBadSegment = {
                    onSkipBadSegment()
                    interactionNonce++
                },
                onForceHls = { onRetryFormat(StreamFormat.HLS) },
                onBack = handleExit,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
            )
        }

        // Controls Overlay (hidden when non-dimming Resize or Subtitle Position bar is open so video stays full brightness)
        AnimatedVisibility(
            visible = controlsVisible && !showResizePanel && !showSubtitlePositionPanel && !isInPipMode && playbackState.errorMessage == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            if (isLocked) {
                PlayerLockedOverlay(
                    safeInsets = safeInsets,
                    tvOverscanHorizontal = tvOverscanHorizontal,
                    tvOverscanVertical = tvOverscanVertical,
                    onUnlock = {
                        isLocked = false
                        interactionNonce++
                    }
                )
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    PlayerTopBar(
                        title = session?.title ?: "Playing Media",
                        format = session?.format ?: StreamFormat.AUTO,
                        videoHeight = playbackState.videoHeight,
                        hasActiveSubtitles = hasActiveSubtitles,
                        statsForNerdsEnabled = statsForNerdsEnabled,
                        hasSeriesEpisodes = activeSeries != null,
                        isCollectionPlayback = activeSeries?.isCollection == true,
                        episodeCodeBadge = session?.episodeCodeLabel,
                        hasJsonPlaylist = jsonPlaylistItems.isNotEmpty() || jsonPlaylists.isNotEmpty(),
                        hasM3uPlaylist = m3uEntries.isNotEmpty(),
                        isTv = isTv,
                        backgroundAudioEnabled = backgroundAudioEnabled,
                        tvOverscanHorizontal = tvOverscanHorizontal,
                        tvOverscanVertical = tvOverscanVertical,
                        statsButtonFocusRequester = statsButtonFocusRequester,
                        episodesButtonFocusRequester = episodesButtonFocusRequester,
                        jsonButtonFocusRequester = jsonButtonFocusRequester,
                        m3uButtonFocusRequester = m3uButtonFocusRequester,
                        tracksButtonFocusRequester = tracksButtonFocusRequester,
                        onBack = handleExit,
                        onToggleStatsForNerds = {
                            onToggleStatsForNerds()
                            interactionNonce++
                        },
                        onOpenSeriesEpisodes = {
                            returnFocusTarget = episodesButtonFocusRequester
                            showSeriesSheet = true
                            interactionNonce++
                        },
                        onOpenJsonCatalog = {
                            returnFocusTarget = jsonButtonFocusRequester
                            showJsonSheet = true
                            interactionNonce++
                        },
                        onOpenM3uQueue = {
                            returnFocusTarget = m3uButtonFocusRequester
                            showM3uSheet = true
                            interactionNonce++
                        },
                        onOpenTracks = {
                            returnFocusTarget = tracksButtonFocusRequester
                            showTracksSheet = true
                            interactionNonce++
                        },
                        onToggleBackgroundAudio = if (!isTv) {
                            {
                                onToggleBackgroundAudio(!backgroundAudioEnabled)
                                interactionNonce++
                            }
                        } else {
                            null
                        },
                        onEnterPip = if (!isTv) onEnterPip else null,
                        onLockControls = {
                            isLocked = true
                            interactionNonce++
                        },
                        isFavorited = isFavorited,
                        onToggleFavorite = onToggleFavorite,
                        canDownload = !isTv && session != null && !session.isLocalFile,
                        activeDownload = activeDownload,
                        onDownloadStream = onDownloadStream,
                        onOpenDownloads = onOpenDownloads,
                        sleepTimerBadge = sleepTimerState.compactBadge(),
                        hasM3uZapping = m3uEntries.size >= 2,
                        onChannelPrev = if (m3uEntries.size >= 2) { { onZapChannel(-1) } } else null,
                        onChannelNext = if (m3uEntries.size >= 2) { { onZapChannel(1) } } else null,
                        brightnessPercent = brightnessPercent,
                        showBrightnessPanel = showBrightnessPanel,
                        brightnessButtonFocusRequester = brightnessButtonFocusRequester,
                        onToggleBrightnessPanel = if (isTv) {
                            {
                                showBrightnessPanel = !showBrightnessPanel
                                if (!showBrightnessPanel) {
                                    returnFocusTarget = brightnessButtonFocusRequester
                                }
                                interactionNonce++
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.align(Alignment.TopCenter)
                    )

                    val playlistNav = remember(activeSeries, activeEpisodeId, m3uEntries.size) {
                        PlaylistTransportResolver.resolve(
                            activeSeries = activeSeries,
                            currentEpisodeId = activeEpisodeId,
                            m3uEntryCount = m3uEntries.size
                        )
                    }
                    val audioQualitySummary = remember(
                        playbackState.audioTracks,
                        playbackState.videoTracks,
                        playbackState.videoHeight,
                        playbackState.isExternalAudioActive,
                        playbackState.audioDelayMs,
                        nightModeAudioEnabled,
                        hasActiveSubtitles
                    ) {
                        AudioQualityBadgeFormatter.format(
                            audioTracks = playbackState.audioTracks,
                            videoTracks = playbackState.videoTracks,
                            videoHeight = playbackState.videoHeight,
                            isExternalAudioActive = playbackState.isExternalAudioActive,
                            audioDelayMs = playbackState.audioDelayMs,
                            nightModeAudioEnabled = nightModeAudioEnabled,
                            hasActiveSubtitles = hasActiveSubtitles
                        )
                    }

                    NetflixCenterTransport(
                        isPlaying = playbackState.isPlaying,
                        isBuffering = playbackState.isBuffering,
                        isTv = isTv,
                        seekIntervalSeconds = latestSeekIntervalSec.value,
                        playlistNav = playlistNav,
                        playPauseFocusRequester = playPauseFocusRequester,
                        onRewind = {
                            val sec = latestSeekIntervalSec.value
                            onSeekBy(-sec * 1_000L)
                            triggerSeekFeedback(-sec)
                            interactionNonce++
                        },
                        onTogglePlayPause = {
                            onTogglePlayPause()
                            interactionNonce++
                        },
                        onForward = {
                            val sec = latestSeekIntervalSec.value
                            onSeekBy(sec * 1_000L)
                            triggerSeekFeedback(sec)
                            interactionNonce++
                        },
                        onPreviousItem = {
                            if (playlistNav.isM3uQueue) {
                                onZapChannel(-1)
                            } else {
                                onPlayPreviousEpisode()
                            }
                            interactionNonce++
                        },
                        onNextItem = {
                            if (playlistNav.isM3uQueue) {
                                onZapChannel(1)
                            } else {
                                onPlayNextEpisode()
                            }
                            interactionNonce++
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )

                    PlayerBottomBar(
                        progressStateFlow = progressStateFlow,
                        volumePercent = playbackState.volumePercent,
                        playbackSpeed = playbackState.playbackSpeed,
                        aspectRatioMode = aspectRatioMode,
                        zoomScale = zoomScale,
                        hasNextEpisode = hasNextEpisode,
                        isCollectionPlayback = activeSeries?.isCollection == true,
                        isTv = isTv,
                        showSpeedMenu = showSpeedMenu,
                        audioQualitySummary = audioQualitySummary,
                        audioQualityButtonFocusRequester = audioQualityButtonFocusRequester,
                        volumeButtonFocusRequester = volumeButtonFocusRequester,
                        speedButtonFocusRequester = speedButtonFocusRequester,
                        aspectButtonFocusRequester = aspectButtonFocusRequester,
                        seekBarFocusRequester = seekBarFocusRequester,
                        onOpenAudioQuality = {
                            returnFocusTarget = audioQualityButtonFocusRequester
                            showAudioQualitySheet = true
                            interactionNonce++
                        },
                        onPlayNextEpisode = {
                            onPlayNextEpisode()
                            interactionNonce++
                        },
                        onOpenVolumeBoost = {
                            returnFocusTarget = volumeButtonFocusRequester
                            showVolumeBoostDialog = true
                            interactionNonce++
                        },
                        onOpenSpeedMenu = {
                            returnFocusTarget = speedButtonFocusRequester
                            showSpeedMenu = true
                            interactionNonce++
                        },
                        onDismissSpeedMenu = { showSpeedMenu = false },
                        onSelectSpeed = { speed ->
                            onSetSpeed(speed)
                            showSpeedMenu = false
                            interactionNonce++
                        },
                        onCycleAspectRatio = {
                            if (isTv) {
                                showBrightnessPanel = false
                                showResizePanel = true
                                interactionNonce++
                            } else {
                                zoomScale = PlayerGestureMath.MIN_ZOOM_SCALE
                                onCycleAspectRatio()
                                aspectHudNonce++
                                interactionNonce++
                            }
                        },
                        onToggleOrientation = {
                            isLandscape = !isLandscape
                            activity?.requestedOrientation = if (isLandscape) {
                                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            }
                            interactionNonce++
                        },
                        onSeekCommit = onSeekTo,
                        onScrubbingStateChanged = { scrubbing -> isScrubbing = scrubbing },
                        onInteraction = { interactionNonce++ },
                        chapters = chapters,
                        abLoop = abLoopState,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }

        // Android TV Inline Non-Dimming Brightness Control Popover (below top bar)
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
                    brightnessPercent = clamped
                    PlayerGestureMath.applyTvBrightnessPercent(activity, clamped)
                    interactionNonce++
                },
                onDismiss = {
                    showBrightnessPanel = false
                    returnFocusTarget = brightnessButtonFocusRequester
                    interactionNonce++
                }
            )
        }

        // Android TV Non-Dimming Floating Resize & Zoom Bar (bottom edge, zero full-screen scrim)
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
                    zoomScale = PlayerGestureMath.MIN_ZOOM_SCALE
                    onSelectAspectRatioMode(selectedMode)
                    interactionNonce++
                },
                onSetZoomScale = { targetScale ->
                    zoomScale = targetScale.coerceIn(
                        VideoResizeEngine.MIN_ZOOM_SCALE,
                        VideoResizeEngine.TV_MAX_ZOOM_SCALE
                    )
                    interactionNonce++
                },
                onReset = {
                    zoomScale = PlayerGestureMath.MIN_ZOOM_SCALE
                    onSelectAspectRatioMode(AspectRatioMode.FIT)
                    interactionNonce++
                },
                onDismiss = {
                    showResizePanel = false
                    returnFocusTarget = aspectButtonFocusRequester
                    interactionNonce++
                }
            )
        }

        // Touch Direct-Drag Canvas while Live Subtitle Position Bar is open on phones/tablets
        if (!isTv && showSubtitlePositionPanel && !isInPipMode && playbackState.errorMessage == null) {
            val latestAppearance = rememberUpdatedState(effectiveSubtitleAppearance)
            val latestCommitXY = rememberUpdatedState(onUpdateSubtitlePositionXY)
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
                                dragPreviewXY = currentXFloat.roundToInt() to currentYFloat.roundToInt()
                                interactionNonce++
                            },
                            onDragEnd = {
                                val finalXY = dragPreviewXY
                                dragPreviewXY = null
                                if (finalXY != null) {
                                    latestCommitXY.value(finalXY.first, finalXY.second)
                                }
                            },
                            onDragCancel = {
                                val finalXY = dragPreviewXY
                                dragPreviewXY = null
                                if (finalXY != null) {
                                    latestCommitXY.value(finalXY.first, finalXY.second)
                                }
                            }
                        )
                    }
                    .testTag("subtitle_live_drag_canvas")
            )
        }

        // Non-Dimming Floating Subtitle Placement & Opacity Bar (Android TV & Mobile; auto-flips Top/Bottom)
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
                    dragPreviewXY = null
                    onUpdateSubtitlePositionPreset(preset)
                    interactionNonce++
                },
                onUpdateXY = { xPct, yPct ->
                    dragPreviewXY = null
                    onUpdateSubtitlePositionXY(xPct, yPct)
                    interactionNonce++
                },
                onSelectAlign = { align ->
                    onUpdateSubtitleHorizontalAlign(align)
                    interactionNonce++
                },
                onUpdateTextOpacity = { pct ->
                    onUpdateSubtitleTextOpacity(pct)
                    interactionNonce++
                },
                onUpdateBgOpacity = { pct ->
                    onUpdateSubtitleBgOpacity(pct)
                    interactionNonce++
                },
                onReset = {
                    dragPreviewXY = null
                    onResetSubtitlePlacementAndOpacity()
                    interactionNonce++
                },
                onDismiss = {
                    showSubtitlePositionPanel = false
                    dragPreviewXY = null
                    returnFocusTarget = audioQualityButtonFocusRequester
                    interactionNonce++
                }
            )
        }

        // Non-blocking Auto-Sync Drift Suggestion Chip (strictly gated, stable-keyed so 6s auto-dismiss never resets, with Turn Off & Close)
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
                            showTracksSheet = true
                            interactionNonce++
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
                            interactionNonce++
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
                            interactionNonce++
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

    if (showSubtitleSheet) {
        val sheetAutoSync by autoSyncStateFlow.collectAsStateWithLifecycle()
        SubtitleSheet(
            subtitleTracks = playbackState.subtitleTracks,
            subtitlesDisabled = playbackState.subtitlesDisabled,
            hasExternalSubtitles = session?.externalSubtitles?.isNotEmpty() == true,
            subtitleOffsetMs = session?.subtitleOffsetMs ?: 0L,
            appearance = subtitleAppearance,
            onDismiss = { showSubtitleSheet = false },
            onPickSubtitleFile = {
                pickingSecondarySub = false
                subtitleFilePicker.pickSubtitle()
            },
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
            onOpenLivePositionBar = {
                showSubtitleSheet = false
                showAudioQualitySheet = false
                showResizePanel = false
                showBrightnessPanel = false
                returnFocusTarget = audioQualityButtonFocusRequester
                showSubtitlePositionPanel = true
                interactionNonce++
            },
            secondarySubtitleState = secondarySubtitleState,
            onPickSecondarySubtitleFile = {
                pickingSecondarySub = true
                subtitleFilePicker.pickSubtitle()
            },
            onLoadSecondarySubtitleUrl = onLoadSecondarySubtitleUrl,
            onClearSecondarySubtitle = onClearSecondarySubtitle,
            autoSyncSnapshot = sheetAutoSync,
            autoSyncEnabled = autoSyncEnabled,
            onToggleAutoSyncEnabled = { enabled ->
                onToggleAutoSyncEnabled(enabled)
                interactionNonce++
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
            onSelectAudioTrack = { track ->
                onSelectAudioTrack(track)
                interactionNonce++
            },
            onSelectSubtitleTrack = { track ->
                onSelectSubtitleTrack(track)
                interactionNonce++
            },
            onDisableSubtitles = {
                onDisableSubtitles()
                interactionNonce++
            },
            onOpenSubtitleSettings = {
                showAudioQualitySheet = false
                returnFocusTarget = audioQualityButtonFocusRequester
                showSubtitleSheet = true
                interactionNonce++
            },
            onOpenSubtitlePositionBar = {
                showAudioQualitySheet = false
                showSubtitleSheet = false
                showResizePanel = false
                showBrightnessPanel = false
                returnFocusTarget = audioQualityButtonFocusRequester
                showSubtitlePositionPanel = true
                interactionNonce++
            },
            onSelectVideoTrack = { track ->
                onSelectVideoTrack(track)
                interactionNonce++
            },
            onToggleNightModeAudio = { enabled ->
                onToggleNightModeAudio(enabled)
                interactionNonce++
            },
            onOpenMoreSettings = {
                showAudioQualitySheet = false
                returnFocusTarget = audioQualityButtonFocusRequester
                showTracksSheet = true
                interactionNonce++
            },
            onDismiss = {
                showAudioQualitySheet = false
                interactionNonce++
            }
        )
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
                volumeHudNonce++
            },
            audioDelayMs = playbackState.audioDelayMs,
            isExternalAudioActive = playbackState.isExternalAudioActive,
            externalAudios = session?.externalAudios.orEmpty(),
            isLoadingExternalAudio = isLoadingExternalAudio,
            externalAudioError = externalAudioError,
            onLoadExternalAudioUrl = onLoadExternalAudioUrl?.let { loader ->
                { url, label ->
                    loader(url, label)
                    interactionNonce++
                }
            },
            onRemoveExternalAudio = onRemoveExternalAudio?.let { remover ->
                { id ->
                    remover(id)
                    interactionNonce++
                }
            },
            onDismissExternalAudioError = onDismissExternalAudioError,
            onAdjustAudioDelay = { delta ->
                onAdjustAudioDelay(delta)
                interactionNonce++
            },
            onSetAudioDelay = { targetMs ->
                if (onSetAudioDelay != null) {
                    onSetAudioDelay(targetMs)
                } else {
                    onAdjustAudioDelay(targetMs - playbackState.audioDelayMs)
                }
                interactionNonce++
            },
            onResetAudioDelay = {
                onResetAudioDelay()
                interactionNonce++
            },
            autoSyncSnapshot = sheetAutoSync,
            autoSyncEnabled = autoSyncEnabled,
            onToggleAutoSyncEnabled = { enabled ->
                onToggleAutoSyncEnabled(enabled)
                interactionNonce++
            },
            onTriggerAutoSyncScan = {
                onTriggerAutoSyncScan()
                interactionNonce++
            },
            onApplyAutoSyncToAudio = { targetMs ->
                if (onApplyAutoSyncToAudio != null) {
                    onApplyAutoSyncToAudio(targetMs)
                } else if (onSetAudioDelay != null) {
                    onSetAudioDelay(targetMs)
                } else {
                    onAdjustAudioDelay(targetMs - playbackState.audioDelayMs)
                }
                interactionNonce++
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
                interactionNonce++
            },
            onToggleProgressiveFpsDrift = {
                onToggleProgressiveFpsDriftFix()
                interactionNonce++
            },
            onApplyBluetoothLipSyncPreset = {
                onApplyBluetoothLipSyncPreset()
                interactionNonce++
            },
            isTv = isTv,
            backgroundAudioEnabled = backgroundAudioEnabled,
            onToggleBackgroundAudio = { enabled ->
                onToggleBackgroundAudio(enabled)
                interactionNonce++
            },
            statsForNerdsEnabled = statsForNerdsEnabled,
            onToggleStatsForNerds = {
                onToggleStatsForNerds()
                interactionNonce++
            },
            videoFreezeRecoveryCount = playbackState.videoFreezeRecoveryCount,
            onUnfreezeVideo = {
                showTracksSheet = false
                onUnfreezeVideo()
                interactionNonce++
            },
            activeCdnIndex = playbackState.activeCdnIndex,
            totalCdnNodes = playbackState.totalCdnNodes,
            activeCdnHost = playbackState.activeCdnHost,
            onSwitchCdnMirror = {
                onSwitchCdnMirror()
                interactionNonce++
            },
            diskCacheUsedBytes = liveCacheUsed,
            diskCacheMaxBytes = liveCacheMax,
            onClearEdgeCache = {
                onClearEdgeCache()
                interactionNonce++
            },
            preferredDecoderMode = playbackState.preferredDecoderMode,
            effectiveDecoderMode = playbackState.effectiveDecoderMode,
            activeVideoDecoderName = playbackState.activeVideoDecoderName,
            onSelectDecoderMode = { mode ->
                onSelectDecoderMode(mode)
                interactionNonce++
            },
            preferredTransportMode = playbackState.preferredTransportMode,
            activeTransportLabel = sheetStats.networkTransportLabel,
            onSelectTransportMode = { mode ->
                onSelectTransportMode(mode)
                interactionNonce++
            },
            networkPrivacyBadge = networkPrivacyBadge,
            isPrivacyActive = isPrivacyActive,
            onOpenNetworkPrivacy = onOpenNetworkPrivacy?.let { openPrivacy ->
                {
                    showTracksSheet = false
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
                showTracksSheet = false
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
                    showTracksSheet = false
                    openDownloads()
                }
            },
            onDismiss = { showTracksSheet = false },
            onSelectVideoTrack = onSelectVideoTrack,
            onSelectAudioTrack = onSelectAudioTrack
        )
    }

    if (showVolumeBoostDialog) {
        VolumeBoostDialog(
            volumePercent = playbackState.volumePercent,
            onSetVolumePercent = { pct ->
                onSetVolumePercent(pct)
                volumeHudNonce++
            },
            onDismiss = { showVolumeBoostDialog = false }
        )
    }

    if (showM3uSheet && m3uEntries.isNotEmpty()) {
        M3uPlaylistSheet(
            entries = m3uEntries,
            activeEntryId = activeM3uEntryId,
            onDismiss = { showM3uSheet = false },
            onSelectEntry = onSelectM3uEntry,
            epgState = epgState,
            onLoadEpgUrl = onLoadEpgUrl,
            resolveChannelEpg = resolveChannelEpg,
            favoriteMediaKeys = favoriteMediaKeys,
            onToggleFavoriteEntry = onToggleFavoriteM3uEntry
        )
    }

    if (showJsonSheet && (jsonPlaylistItems.isNotEmpty() || jsonPlaylists.isNotEmpty())) {
        JsonPlaylistSheet(
            sourceLabel = jsonPlaylistLabel,
            items = jsonPlaylistItems,
            activeItemId = activeJsonItemId,
            isEnrichingImdb = isEnrichingImdb,
            canRefreshUrl = canRefreshJson,
            onRefresh = onRefreshJsonPlaylist,
            onDismiss = { showJsonSheet = false },
            onSelectItem = onSelectJsonItem,
            playlists = jsonPlaylists,
            selectedPlaylistId = selectedJsonPlaylistId,
            onSelectPlaylist = onSelectJsonPlaylist,
            onRemovePlaylist = onRemoveJsonPlaylist,
            onAddPlaylistUrl = onAddJsonPlaylistUrl
        )
    }

    if (showSeriesSheet && activeSeries != null) {
        if (activeSeries.isCollection) {
            CollectionDetailSheet(
                collection = activeSeries,
                activeMovieId = activeEpisodeId,
                movieProgressMap = episodeProgressMap,
                isEnrichingImdb = isEnrichingImdb,
                onDismiss = { showSeriesSheet = false },
                onSelectMovie = onSelectCollectionMovie,
                onDownloadMovie = if (!isTv) onDownloadCollectionMovie else null
            )
        } else {
            SeriesDetailSheet(
                series = activeSeries,
                activeEpisodeId = activeEpisodeId,
                episodeProgressMap = episodeProgressMap,
                onDismiss = { showSeriesSheet = false },
                onSelectEpisode = onSelectSeriesEpisode
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
