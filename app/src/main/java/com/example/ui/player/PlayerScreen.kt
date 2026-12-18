package com.example.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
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
import com.example.model.StreamFormat
import com.example.model.SubtitleAppearance
import com.example.model.SubtitleBgPreset
import com.example.model.SubtitleColorPreset
import com.example.model.SubtitleHorizontalAlign
import com.example.model.SubtitlePositionPreset
import com.example.model.SubtitleTextSize
import com.example.model.TrackOption
import com.example.model.UpNextCountdownState
import com.example.player.AutoSyncSnapshot
import com.example.player.DecoderFallbackHelper
import com.example.player.HdrToneMappingMode
import com.example.player.NetworkTransportMode
import com.example.player.PlaybackProgressState
import com.example.player.PlayerNetworkStats
import com.example.player.PlayerPlaybackState
import com.example.player.VideoDecoderMode
import com.example.player.VideoResizeEngine
import com.example.player.VideoSurfaceBackend
import com.example.ui.components.rememberIsAndroidTv
import com.example.ui.components.rememberLocalFilePicker
import com.example.viewmodel.ActiveMediaSession
import com.example.viewmodel.ChannelZapBannerState
import com.example.viewmodel.EpgUiState
import com.example.viewmodel.LoadedJsonPlaylist
import com.example.viewmodel.SecondarySubtitleUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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
    editionActions: EditionActions? = null,
    isLoadingExternalAudio: Boolean = false,
    externalAudioError: String? = null,
    onLoadExternalAudioUrl: ((url: String, label: String?) -> Unit)? = null,
    onRemoveExternalAudio: ((String) -> Unit)? = null,
    onDismissExternalAudioError: (() -> Unit)? = null,
    onRetryFormat: (StreamFormat) -> Unit,
    onPlayOfflineDemo: () -> Unit = {},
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
    onSelectHdrToneMappingMode: (HdrToneMappingMode) -> Unit = {},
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
    onSafeSwitchSurfaceBackend: (() -> Unit) -> Unit = { commit -> commit() },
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
    favoriteMediaKeys: Set<String> = emptySet(),
    onToggleFavoriteM3uEntry: (M3uEntry) -> Unit = {},
    channelZapBanner: ChannelZapBannerState? = null,
    onZapChannel: (Int) -> Unit = {},
    youtubePlaybackState: PlayerPlaybackState? = null,
    youtubeProgressStateFlow: StateFlow<PlaybackProgressState> = remember { MutableStateFlow(PlaybackProgressState()) },
    onYouTubePlaybackUpdate: (Boolean, Boolean, Long, Long) -> Unit = { _, _, _, _ -> },
    onYouTubePlaybackEnded: (String, Long) -> Unit = { _, _ -> },
    onYouTubePlaybackError: (String, Int, String, Boolean) -> Unit = { _, _, _, _ -> },
    onSelectSeriesSortOrder: ((String, EpisodeSortOrder) -> Unit)? = null,
    onRefreshYouTubePlaylist: ((JsonPlaylistItem) -> Unit)? = null,
    hasYouTubeApiKey: Boolean = false,
    onSaveYouTubeApiKey: ((String) -> Unit)? = null,
    onToastShown: () -> Unit
) {
    val isYouTubeSession = session?.isYouTube == true && !session.youtubeVideoId.isNullOrBlank()
    val youtubeController = remember { YouTubePlayerController() }
    var showYouTubeLink by remember(session?.sessionGeneration) { mutableStateOf(false) }
    val effectivePlaybackState = if (isYouTubeSession && youtubePlaybackState != null) {
        youtubePlaybackState
    } else {
        playbackState
    }
    val effectiveProgressFlow = if (isYouTubeSession) youtubeProgressStateFlow else progressStateFlow
    val effectiveTogglePlayPause: () -> Unit = if (isYouTubeSession) {
        { youtubeController.togglePlayPause() }
    } else {
        onTogglePlayPause
    }
    val effectiveSeekTo: (Long) -> Unit = if (isYouTubeSession) {
        { pos -> youtubeController.seekTo(pos) }
    } else {
        onSeekTo
    }
    val effectiveSeekBy: (Long) -> Unit = if (isYouTubeSession) {
        { delta -> youtubeController.seekBy(delta) }
    } else {
        onSeekBy
    }
    val effectiveSetSpeed: (Float) -> Unit = if (isYouTubeSession) {
        { speed -> youtubeController.setPlaybackRate(speed) }
    } else {
        onSetSpeed
    }
    val effectiveSetVolumePercent: (Int) -> Unit = if (isYouTubeSession) {
        { pct ->
            youtubeController.setVolumePercent(pct)
            onSetVolumePercent(pct)
        }
    } else {
        onSetVolumePercent
    }
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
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

    // Parks focus safely on the always-mounted 1dp focus sink BEFORE hiding overlays so Compose
    // never drops a focused descendant and crashes with `ActiveParent must have a focusedChild`.
    val hideControlsSafely: () -> Unit = {
        runCatching { focusManager.clearFocus(force = true) }
        runCatching { rootFocusRequester.requestFocus() }
        controlsVisible = false
    }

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
        onBack()
    }

    BackHandler {
        if (showSubtitlePositionPanel) {
            runCatching { focusManager.clearFocus(force = true) }
            showSubtitlePositionPanel = false
            dragPreviewXY = null
            returnFocusTarget = audioQualityButtonFocusRequester
            interactionNonce++
        } else if (showResizePanel) {
            runCatching { focusManager.clearFocus(force = true) }
            showResizePanel = false
            returnFocusTarget = aspectButtonFocusRequester
            interactionNonce++
        } else if (showBrightnessPanel) {
            runCatching { focusManager.clearFocus(force = true) }
            showBrightnessPanel = false
            returnFocusTarget = brightnessButtonFocusRequester
            interactionNonce++
        } else if ((isTv || lastInputWasKey) && controlsVisible && effectivePlaybackState.errorMessage == null && !isLocked) {
            hideControlsSafely()
        } else {
            handleExit()
        }
    }

    // Focus management for Android TV remotes and keyboards
    LaunchedEffect(
        controlsVisible,
        focusSeekBarOnReveal,
        isLocked,
        effectivePlaybackState.errorMessage,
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
            !showBrightnessPanel && !showResizePanel && !showSubtitlePositionPanel && effectivePlaybackState.errorMessage == null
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
            hideControlsSafely()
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
        effectivePlaybackState.isPlaying,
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
        val canAutoHide = controlsVisible && effectivePlaybackState.isPlaying && !isScrubbing &&
            !showSubtitleSheet && !showAudioQualitySheet && !showTracksSheet && !showM3uSheet && !showJsonSheet &&
            !showSeriesSheet && !showSpeedMenu && !showVolumeBoostDialog && !showBrightnessPanel &&
            !showResizePanel && !showSubtitlePositionPanel
        if (canAutoHide) {
            delay(if (isTv) 5000L else 4000L)
            hideControlsSafely()
        }
    }

    // Keep screen on, extend phone fullscreen into display cutout, manage immersive bars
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
    DisposableEffect(lifecycleOwner, isYouTubeSession) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!latestIsInPip.value && !latestBgAudio.value) {
                        if (isYouTubeSession) {
                            youtubeController.pause()
                        }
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
    val activeSubtitle = playbackState.subtitleTracks.firstOrNull { !playbackState.subtitlesDisabled && it.isSelected }
    val hasActiveSubtitles = activeSubtitle != null || secondarySubtitleState.activeTrack != null
    // A longer B can be clipped in the middle of a cue. Its clearing sample will
    // never arrive. Hide the final text at End, keeping the selection for replay.
    val atMovieEnd = effectivePlaybackState.playbackState == Player.STATE_ENDED

    val isSoftwareDecoder = DecoderFallbackHelper.isSoftwareCodecName(playbackState.activeVideoDecoderName) ||
        playbackState.effectiveDecoderMode == VideoDecoderMode.SOFTWARE
    val preferStationarySurfaceView = isTv || Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q
    val desiredSurfaceBackend = VideoResizeEngine.resolveSurfaceBackend(
        mode = aspectRatioMode,
        customZoomScale = zoomScale,
        isSoftwareDecoder = isSoftwareDecoder,
        isInPipMode = isInPipMode,
        preferStationarySurfaceView = preferStationarySurfaceView
    )
    val rawDesiredUseTextureView = desiredSurfaceBackend == VideoSurfaceBackend.TEXTURE_VIEW ||
        (!preferStationarySurfaceView && playbackState.forceTextureView)

    var settledUseTextureView by remember { mutableStateOf(rawDesiredUseTextureView) }
    val desiredUseTextureView = when {
        isInPipMode -> false
        rawDesiredUseTextureView -> true
        isTv && showResizePanel && settledUseTextureView -> true
        else -> false
    }
    val useTextureView = settledUseTextureView
    val surfaceBackend = if (useTextureView) {
        VideoSurfaceBackend.TEXTURE_VIEW
    } else {
        VideoSurfaceBackend.SURFACE_VIEW
    }

    LaunchedEffect(desiredUseTextureView, preferStationarySurfaceView) {
        if (settledUseTextureView != desiredUseTextureView) {
            if (preferStationarySurfaceView) {
                onSafeSwitchSurfaceBackend {
                    settledUseTextureView = desiredUseTextureView
                }
            } else {
                onVideoSurfaceTransition()
                settledUseTextureView = desiredUseTextureView
            }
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

    DisposableEffect(player) {
        liveRawCues = runCatching { player.currentCues.cues }.getOrDefault(emptyList())
        val reapplyActiveTransform: (Int, Int, Float, Int) -> Unit = { w, h, par, rot ->
            val pv = activePlayerViewHolder[0]
            if (pv != null) {
                pv.post {
                    val cfg = pv.tag as? AppliedPlayerViewConfig ?: return@post
                    VideoResizeEngine.applyToPlayerView(
                        playerView = pv,
                        player = pv.player,
                        mode = cfg.aspectRatioMode,
                        pinchZoomScale = cfg.zoomScale,
                        isInPipMode = cfg.isInPipMode,
                        videoWidthHint = w.takeIf { it > 0 } ?: cfg.videoWidth,
                        videoHeightHint = h.takeIf { it > 0 } ?: cfg.videoHeight,
                        pixelWidthHeightRatioHint = par,
                        unappliedRotationDegreesHint = rot
                    )
                }
            }
        }
        val playerUiListener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                reapplyActiveTransform(
                    videoSize.width,
                    videoSize.height,
                    videoSize.pixelWidthHeightRatio,
                    videoSize.unappliedRotationDegrees
                )
            }

            override fun onRenderedFirstFrame() {
                val vs = runCatching { player.videoSize }.getOrNull()
                reapplyActiveTransform(
                    vs?.width ?: 0,
                    vs?.height ?: 0,
                    vs?.pixelWidthHeightRatio ?: 1.0f,
                    vs?.unappliedRotationDegrees ?: 0
                )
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
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (effectivePlaybackState.errorMessage != null || showSubtitleSheet ||
                    showAudioQualitySheet || showTracksSheet || showM3uSheet || showJsonSheet ||
                    showSeriesSheet || showSpeedMenu || showVolumeBoostDialog || showBrightnessPanel ||
                    showResizePanel || showSubtitlePositionPanel
                ) {
                    return@onPreviewKeyEvent false
                }
                lastInputWasKey = true
                interactionNonce++

                when (keyEvent.key) {
                    Key.MediaPlayPause, Key.Spacebar -> {
                        effectiveTogglePlayPause()
                        controlsVisible = true
                        true
                    }
                    Key.MediaPlay -> {
                        if (!effectivePlaybackState.isPlaying) effectiveTogglePlayPause()
                        controlsVisible = true
                        true
                    }
                    Key.MediaPause -> {
                        if (effectivePlaybackState.isPlaying) effectiveTogglePlayPause()
                        controlsVisible = true
                        true
                    }
                    Key.MediaRewind, Key.MediaSkipBackward -> {
                        val sec = latestSeekIntervalSec.value
                        effectiveSeekBy(-sec * 1_000L)
                        triggerSeekFeedback(-sec)
                        true
                    }
                    Key.MediaFastForward, Key.MediaSkipForward -> {
                        val sec = latestSeekIntervalSec.value
                        effectiveSeekBy(sec * 1_000L)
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
                            effectiveSeekBy(-sec * 1_000L)
                            triggerSeekFeedback(-sec)
                            true
                        } else false
                    }
                    Key.DirectionRight -> {
                        if (!controlsVisible && !isLocked) {
                            val sec = latestSeekIntervalSec.value
                            effectiveSeekBy(sec * 1_000L)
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
        // Always-mounted focus sink: never toggled with focusable(enabled = !controlsVisible),
        // eliminating Compose `ActiveParent must have a focusedChild` crashes on Android TV D-pad.
        Box(
            modifier = Modifier
                .size(1.dp)
                .focusRequester(rootFocusRequester)
                .focusable()
                .testTag("player_root_focus_sink")
        )

        if (isYouTubeSession && session != null && !session.youtubeVideoId.isNullOrBlank()) {
            // A failed iframe can keep showing a sign-in prompt and consuming D-pad events.
            // Dispose it so only the recovery card remains and Retry creates a new player.
            if (effectivePlaybackState.errorMessage == null) {
                YouTubePlayerSurfaceHost(
                    videoId = session.youtubeVideoId,
                    title = session.title,
                    channelOrArtist = session.channelOrArtist,
                    posterUrl = session.posterUrl,
                    isYouTubeMusic = session.isYouTubeMusic,
                    startPositionMs = session.startPositionMs,
                    sessionGeneration = session.sessionGeneration,
                    controller = youtubeController,
                    onPlaybackUpdate = onYouTubePlaybackUpdate,
                    onPlaybackEnded = onYouTubePlaybackEnded,
                    onPlaybackError = onYouTubePlaybackError,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (showYouTubeLink) {
                YouTubeLinkDialog(session.youtubeVideoId) { showYouTubeLink = false }
            }
        } else {
            PlayerVideoSurfaceHost(
                player = player,
                activePlayerViewHolder = activePlayerViewHolder,
                surfaceResetToken = playbackState.surfaceResetToken,
                useTextureView = useTextureView,
                aspectRatioMode = aspectRatioMode,
                zoomScale = zoomScale,
                isInPipMode = isInPipMode,
                isTv = isTv,
                isLocked = isLocked,
                videoWidth = playbackState.videoWidth,
                videoHeight = playbackState.videoHeight,
                subtitlesDisabled = playbackState.subtitlesDisabled,
                liveRawCues = if (atMovieEnd || activeSubtitle == null) emptyList() else liveRawCues,
                effectiveSubtitleAppearance = effectiveSubtitleAppearance,
                showSubtitlePositionPanel = showSubtitlePositionPanel,
                safeInsets = safeInsets,
                brightnessPercent = brightnessPercent,
                activity = activity,
                coroutineScope = coroutineScope,
                currentVolumeState = currentVolumeState,
                latestOnSetVolumePercent = latestOnSetVolumePercent,
                latestSeekIntervalSec = latestSeekIntervalSec,
                latestOnTempFf = latestOnTempFf,
                onContainerSizeChanged = { videoContainerSize = it },
                onUpdateZoomScale = { zoomChange ->
                    zoomScale = PlayerGestureMath.clampZoomScale(zoomScale * zoomChange)
                    zoomHudNonce++
                    interactionNonce++
                },
                onTapToggleControls = {
                    lastInputWasKey = false
                    if (controlsVisible) {
                        hideControlsSafely()
                    } else {
                        controlsVisible = true
                    }
                    interactionNonce++
                },
                onSeekBy = onSeekBy,
                onTriggerSeekFeedback = triggerSeekFeedback,
                onTogglePlayPause = onTogglePlayPause,
                onUpdateBrightnessPercent = { pct ->
                    brightnessPercent = pct
                    brightnessHudNonce++
                },
                onVolumeHudPulse = { volumeHudNonce++ },
                onInteraction = { interactionNonce++ }
            )
        }

        PlayerHudOverlays(
            player = player,
            session = session,
            playbackState = effectivePlaybackState,
            networkStatsFlow = networkStatsFlow,
            autoSyncStateFlow = autoSyncStateFlow,
            autoSyncEnabled = autoSyncEnabled,
            statsForNerdsEnabled = statsForNerdsEnabled,
            controlsVisible = controlsVisible,
            isLocked = isLocked,
            isTv = isTv,
            isInPipMode = isInPipMode,
            showBrightnessPanel = showBrightnessPanel,
            showSubtitlePositionPanel = showSubtitlePositionPanel,
            showTracksSheet = showTracksSheet,
            showSubtitleSheet = showSubtitleSheet,
            safeInsets = safeInsets,
            tvOverscanHorizontal = tvOverscanHorizontal,
            tvOverscanVertical = tvOverscanVertical,
            seekAccumulation = seekAccumulation,
            isZoomHudVisible = isZoomHudVisible,
            zoomScale = zoomScale,
            isAspectHudVisible = isAspectHudVisible,
            aspectRatioMode = aspectRatioMode,
            videoContainerSize = videoContainerSize,
            isVolumeHudVisible = isVolumeHudVisible,
            isBrightnessHudVisible = isBrightnessHudVisible,
            brightnessPercent = brightnessPercent,
            secondarySubtitleState = if (atMovieEnd) SecondarySubtitleUiState() else secondarySubtitleState,
            effectiveSubtitleAppearance = effectiveSubtitleAppearance,
            channelZapBanner = channelZapBanner,
            upNextCountdown = upNextCountdown,
            snackbarHostState = snackbarHostState,
            onToggleStatsForNerds = onToggleStatsForNerds,
            onUnfreezeVideo = onUnfreezeVideo,
            onPlayUpNextNow = onPlayUpNextNow,
            onDismissUpNext = onDismissUpNext,
            onRetryFormat = onRetryFormat,
            onPlayOfflineDemo = onPlayOfflineDemo,
            onOpenYouTube = {
                val videoId = session?.youtubeVideoId.orEmpty()
                if (com.example.player.YouTubeUrlParser.isValidVideoId(videoId)) {
                    showYouTubeLink = !openYouTube(context, videoId)
                }
            },
            onRetryWithDecoderMode = onRetryWithDecoderMode,
            onSkipBadSegment = onSkipBadSegment,
            onHandleExit = handleExit,
            onOpenTracksSheet = { showTracksSheet = true },
            onToggleAutoSyncEnabled = onToggleAutoSyncEnabled,
            onInteraction = { interactionNonce++ }
        )

        // Controls Overlay
        AnimatedVisibility(
            visible = controlsVisible && !showResizePanel && !showSubtitlePositionPanel && !isInPipMode && effectivePlaybackState.errorMessage == null,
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
                        canDownload = !isTv && session != null && !session.isLocalFile && !isYouTubeSession,
                        activeDownload = if (isYouTubeSession) null else activeDownload,
                        onDownloadStream = if (isYouTubeSession) null else onDownloadStream,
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
                        hasActiveSubtitles,
                        activeSubtitle?.edition
                    ) {
                        AudioQualityBadgeFormatter.format(
                            audioTracks = playbackState.audioTracks,
                            videoTracks = playbackState.videoTracks,
                            videoHeight = playbackState.videoHeight,
                            isExternalAudioActive = playbackState.isExternalAudioActive,
                            audioDelayMs = playbackState.audioDelayMs,
                            nightModeAudioEnabled = nightModeAudioEnabled,
                            hasActiveSubtitles = hasActiveSubtitles,
                            subtitleEdition = activeSubtitle?.edition
                        )
                    }

                    NetflixCenterTransport(
                        isPlaying = effectivePlaybackState.isPlaying,
                        isBuffering = effectivePlaybackState.isBuffering,
                        isTv = isTv,
                        seekIntervalSeconds = latestSeekIntervalSec.value,
                        playlistNav = playlistNav,
                        playPauseFocusRequester = playPauseFocusRequester,
                        onRewind = {
                            val sec = latestSeekIntervalSec.value
                            effectiveSeekBy(-sec * 1_000L)
                            triggerSeekFeedback(-sec)
                            interactionNonce++
                        },
                        onTogglePlayPause = {
                            effectiveTogglePlayPause()
                            interactionNonce++
                        },
                        onForward = {
                            val sec = latestSeekIntervalSec.value
                            effectiveSeekBy(sec * 1_000L)
                            triggerSeekFeedback(sec)
                            interactionNonce++
                        },
                        onPreviousItem = {
                            if (playlistNav.isM3uQueue) onZapChannel(-1) else onPlayPreviousEpisode()
                            interactionNonce++
                        },
                        onNextItem = {
                            if (playlistNav.isM3uQueue) onZapChannel(1) else onPlayNextEpisode()
                            interactionNonce++
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )

                    PlayerBottomBar(
                        progressStateFlow = effectiveProgressFlow,
                        volumePercent = effectivePlaybackState.volumePercent,
                        playbackSpeed = effectivePlaybackState.playbackSpeed,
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
                            effectiveSetSpeed(speed)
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
                        onSeekCommit = effectiveSeekTo,
                        onScrubbingStateChanged = { scrubbing -> isScrubbing = scrubbing },
                        onInteraction = { interactionNonce++ },
                        chapters = chapters,
                        abLoop = abLoopState,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }

        PlayerFloatingPanelsHost(
            player = player,
            playbackState = playbackState,
            isTv = isTv,
            isInPipMode = isInPipMode,
            tvOverscanHorizontal = tvOverscanHorizontal,
            tvOverscanVertical = tvOverscanVertical,
            showBrightnessPanel = showBrightnessPanel,
            showResizePanel = showResizePanel,
            showSubtitlePositionPanel = showSubtitlePositionPanel,
            brightnessPercent = brightnessPercent,
            activity = activity,
            aspectRatioMode = aspectRatioMode,
            zoomScale = zoomScale,
            surfaceBackend = surfaceBackend,
            effectiveSubtitleAppearance = effectiveSubtitleAppearance,
            dragPreviewXY = dragPreviewXY,
            onSetBrightnessPercent = { brightnessPercent = it },
            onDismissBrightnessPanel = {
                runCatching { focusManager.clearFocus(force = true) }
                showBrightnessPanel = false
                returnFocusTarget = brightnessButtonFocusRequester
                interactionNonce++
            },
            onSelectAspectRatioMode = onSelectAspectRatioMode,
            onSetZoomScale = { zoomScale = it },
            onResetResize = {
                zoomScale = PlayerGestureMath.MIN_ZOOM_SCALE
                onSelectAspectRatioMode(AspectRatioMode.FIT)
            },
            onDismissResizePanel = {
                runCatching { focusManager.clearFocus(force = true) }
                showResizePanel = false
                returnFocusTarget = aspectButtonFocusRequester
                interactionNonce++
            },
            onUpdateDragPreviewXY = { dragPreviewXY = it },
            onUpdateSubtitlePositionPreset = onUpdateSubtitlePositionPreset,
            onUpdateSubtitlePositionXY = onUpdateSubtitlePositionXY,
            onUpdateSubtitleHorizontalAlign = onUpdateSubtitleHorizontalAlign,
            onUpdateSubtitleTextOpacity = onUpdateSubtitleTextOpacity,
            onUpdateSubtitleBgOpacity = onUpdateSubtitleBgOpacity,
            onResetSubtitlePlacementAndOpacity = onResetSubtitlePlacementAndOpacity,
            onDismissSubtitlePositionPanel = {
                runCatching { focusManager.clearFocus(force = true) }
                showSubtitlePositionPanel = false
                dragPreviewXY = null
                returnFocusTarget = audioQualityButtonFocusRequester
                interactionNonce++
            },
            onInteraction = { interactionNonce++ }
        )
    }

    PlayerModalSheetsHost(
        session = session,
        playbackState = playbackState,
        networkStatsFlow = networkStatsFlow,
        autoSyncStateFlow = autoSyncStateFlow,
        autoSyncEnabled = autoSyncEnabled,
        statsForNerdsEnabled = statsForNerdsEnabled,
        subtitleAppearance = subtitleAppearance,
        secondarySubtitleState = secondarySubtitleState,
        isTv = isTv,
        backgroundAudioEnabled = backgroundAudioEnabled,
        nightModeAudioEnabled = nightModeAudioEnabled,
        isLoadingExternalAudio = isLoadingExternalAudio,
        externalAudioError = externalAudioError,
        diskCacheUsedBytes = diskCacheUsedBytes,
        diskCacheMaxBytes = diskCacheMaxBytes,
        networkPrivacyBadge = networkPrivacyBadge,
        isPrivacyActive = isPrivacyActive,
        sleepTimerState = sleepTimerState,
        seekIntervalSeconds = seekIntervalSeconds,
        preferredAudioLanguage = preferredAudioLanguage,
        preferredSubtitleLanguage = preferredSubtitleLanguage,
        abLoopState = abLoopState,
        chapters = chapters,
        activeDownload = activeDownload,
        activeDownloadSpeedBps = activeDownloadSpeedBps,
        m3uEntries = m3uEntries,
        activeM3uEntryId = activeM3uEntryId,
        epgState = epgState,
        favoriteMediaKeys = favoriteMediaKeys,
        jsonPlaylistLabel = jsonPlaylistLabel,
        jsonPlaylistItems = jsonPlaylistItems,
        jsonPlaylists = jsonPlaylists,
        selectedJsonPlaylistId = selectedJsonPlaylistId,
        activeJsonItemId = activeJsonItemId,
        isEnrichingImdb = isEnrichingImdb,
        canRefreshJson = canRefreshJson,
        activeSeries = activeSeries,
        activeEpisodeId = activeEpisodeId,
        episodeProgressMap = episodeProgressMap,
        showSubtitleSheet = showSubtitleSheet,
        showAudioQualitySheet = showAudioQualitySheet,
        showTracksSheet = showTracksSheet,
        showVolumeBoostDialog = showVolumeBoostDialog,
        showM3uSheet = showM3uSheet,
        showJsonSheet = showJsonSheet,
        showSeriesSheet = showSeriesSheet,
        onDismissSubtitleSheet = { showSubtitleSheet = false },
        onDismissAudioQualitySheet = { showAudioQualitySheet = false },
        onDismissTracksSheet = { showTracksSheet = false },
        onDismissVolumeBoostDialog = { showVolumeBoostDialog = false },
        onDismissM3uSheet = { showM3uSheet = false },
        onDismissJsonSheet = { showJsonSheet = false },
        onDismissSeriesSheet = { showSeriesSheet = false },
        onOpenSubtitleSettingsFromAudio = {
            showAudioQualitySheet = false
            returnFocusTarget = audioQualityButtonFocusRequester
            showSubtitleSheet = true
            interactionNonce++
        },
        onOpenMoreSettingsFromAudio = {
            showAudioQualitySheet = false
            returnFocusTarget = audioQualityButtonFocusRequester
            showTracksSheet = true
            interactionNonce++
        },
        onOpenLiveSubtitlePositionBar = {
            showSubtitleSheet = false
            showAudioQualitySheet = false
            showResizePanel = false
            showBrightnessPanel = false
            returnFocusTarget = audioQualityButtonFocusRequester
            showSubtitlePositionPanel = true
            interactionNonce++
        },
        onPickPrimarySubtitleFile = {
            pickingSecondarySub = false
            subtitleFilePicker.pickSubtitle()
        },
        onPickSecondarySubtitleFile = {
            pickingSecondarySub = true
            subtitleFilePicker.pickSubtitle()
        },
        onLoadSubtitleUrl = onLoadSubtitleUrl,
        onSelectSubtitleTrack = onSelectSubtitleTrack,
        onDisableSubtitles = onDisableSubtitles,
        onAdjustSubtitleOffset = onAdjustSubtitleOffset,
        onSetSubtitleOffset = onSetSubtitleOffset,
        onResetSubtitleOffset = onResetSubtitleOffset,
        onUpdateSubtitleSize = onUpdateSubtitleSize,
        onUpdateSubtitleColor = onUpdateSubtitleColor,
        onUpdateSubtitleBg = onUpdateSubtitleBg,
        onUpdateSubtitlePositionPreset = onUpdateSubtitlePositionPreset,
        onUpdateSubtitlePositionXY = onUpdateSubtitlePositionXY,
        onUpdateSubtitleHorizontalAlign = onUpdateSubtitleHorizontalAlign,
        onUpdateSubtitleTextOpacity = onUpdateSubtitleTextOpacity,
        onUpdateSubtitleBgOpacity = onUpdateSubtitleBgOpacity,
        onResetSubtitlePlacementAndOpacity = onResetSubtitlePlacementAndOpacity,
        onLoadSecondarySubtitleUrl = onLoadSecondarySubtitleUrl,
        onClearSecondarySubtitle = onClearSecondarySubtitle,
        onToggleAutoSyncEnabled = onToggleAutoSyncEnabled,
        onTriggerAutoSyncScan = onTriggerAutoSyncScan,
        onApplyAutoSyncToAudio = onApplyAutoSyncToAudio,
        onApplyAutoSyncToSubtitles = onApplyAutoSyncToSubtitles,
        onSelectVideoTrack = onSelectVideoTrack,
        onSelectAudioTrack = onSelectAudioTrack,
        editionActions = if (isYouTubeSession) null else editionActions,
        onSetVolumePercent = effectiveSetVolumePercent,
        onVolumeHudPulse = { volumeHudNonce++ },
        onLoadExternalAudioUrl = onLoadExternalAudioUrl,
        onRemoveExternalAudio = onRemoveExternalAudio,
        onDismissExternalAudioError = onDismissExternalAudioError,
        onAdjustAudioDelay = onAdjustAudioDelay,
        onSetAudioDelay = onSetAudioDelay,
        onResetAudioDelay = onResetAudioDelay,
        onToggleProgressiveFpsDriftFix = onToggleProgressiveFpsDriftFix,
        onApplyBluetoothLipSyncPreset = onApplyBluetoothLipSyncPreset,
        onToggleBackgroundAudio = onToggleBackgroundAudio,
        onToggleStatsForNerds = onToggleStatsForNerds,
        onUnfreezeVideo = onUnfreezeVideo,
        onSwitchCdnMirror = onSwitchCdnMirror,
        onClearEdgeCache = onClearEdgeCache,
        onSelectDecoderMode = onSelectDecoderMode,
        onSelectHdrToneMappingMode = onSelectHdrToneMappingMode,
        onSelectTransportMode = onSelectTransportMode,
        onOpenNetworkPrivacy = onOpenNetworkPrivacy,
        onToggleNightModeAudio = onToggleNightModeAudio,
        onSelectSleepTimer = onSelectSleepTimer,
        onSelectSeekInterval = onSelectSeekInterval,
        onSelectPreferredAudioLanguage = onSelectPreferredAudioLanguage,
        onSelectPreferredSubtitleLanguage = onSelectPreferredSubtitleLanguage,
        onSetAbLoopPointA = onSetAbLoopPointA,
        onSetAbLoopPointB = onSetAbLoopPointB,
        onClearAbLoop = onClearAbLoop,
        onJumpToChapter = onJumpToChapter,
        onDownloadStream = onDownloadStream,
        onPauseDownload = onPauseDownload,
        onResumeDownload = onResumeDownload,
        onCancelDownload = onCancelDownload,
        onOpenDownloads = onOpenDownloads,
        onSelectM3uEntry = onSelectM3uEntry,
        onLoadEpgUrl = onLoadEpgUrl,
        onToggleFavoriteM3uEntry = onToggleFavoriteM3uEntry,
        onRefreshJsonPlaylist = onRefreshJsonPlaylist,
        onSelectJsonItem = onSelectJsonItem,
        onSelectJsonPlaylist = onSelectJsonPlaylist,
        onRemoveJsonPlaylist = onRemoveJsonPlaylist,
        onAddJsonPlaylistUrl = onAddJsonPlaylistUrl,
        onSelectCollectionMovie = onSelectCollectionMovie,
        onDownloadCollectionMovie = onDownloadCollectionMovie,
        onSelectSeriesEpisode = onSelectSeriesEpisode,
        onSelectSeriesSortOrder = onSelectSeriesSortOrder,
        onRefreshYouTubePlaylist = onRefreshYouTubePlaylist,
        hasYouTubeApiKey = hasYouTubeApiKey,
        onSaveYouTubeApiKey = onSaveYouTubeApiKey,
        onInteraction = { interactionNonce++ }
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
